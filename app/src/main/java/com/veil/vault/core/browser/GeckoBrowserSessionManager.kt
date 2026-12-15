package com.veil.vault.core.browser

import android.content.Context
import android.net.Uri
import com.veil.vault.core.security.SecurityAuditLogger
import com.veil.vault.domain.repository.BrowserDownloadAlert
import com.veil.vault.domain.repository.BrowserPolicy
import com.veil.vault.domain.repository.BrowserSessionManager
import com.veil.vault.domain.repository.BrowserSessionSnapshot
import com.veil.vault.domain.repository.BrowserTabSummary
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.StorageController
import org.mozilla.geckoview.WebResponse
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Isolated private browsing engine powered by Mozilla GeckoView.
 *
 * Security & privacy design:
 * - Every tab uses `usePrivateMode(true)` and an ephemeral per-session `contextId`.
 * - Strict Enhanced Tracking Protection, Global Privacy Control, HTTPS-only enforcement,
 *   and query-parameter stripping are enabled.
 * - `file://`, `content://`, and `javascript:` top-level navigations are blocked so
 *   web content can never probe VEIL's local vault storage.
 * - Never shares data or capabilities with Vault storage.
 * - Terminating the session closes all GeckoSessions and wipes cookies, caches, DOM storage,
 *   and Gecko temporary files.
 */
@Singleton
class GeckoBrowserSessionManager @Inject constructor(
    @ApplicationContext private val context: Context
) : BrowserSessionManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(BrowserSessionSnapshot())
    override val state: StateFlow<BrowserSessionSnapshot> = _state.asStateFlow()

    private var runtime: GeckoRuntime? = null
    private var ephemeralContextId: String = newEphemeralContextId()
    private val sessions = linkedMapOf<String, GeckoSession>()
    private var suspendedTabUrls: List<String> = emptyList()
    private var suspendedActiveIndex: Int = 0

    override fun startPrivateSession() {
        resumeOrStartPrivateSession(allowResume = !_state.value.policy.clearDataOnExit)
    }

    override fun resumeOrStartPrivateSession(allowResume: Boolean) {
        if (_state.value.isActive && sessions.isNotEmpty()) return
        ephemeralContextId = newEphemeralContextId()
        ensureRuntime()

        val canResume = allowResume && !_state.value.policy.clearDataOnExit && suspendedTabUrls.isNotEmpty()
        if (canResume) {
            val urlsToRestore = suspendedTabUrls
            val activeIdx = suspendedActiveIndex.coerceIn(0, urlsToRestore.lastIndex)
            suspendedTabUrls = emptyList()
            suspendedActiveIndex = 0
            val createdIds = urlsToRestore.map { url -> createNewTab(url) }
            val targetId = createdIds.getOrNull(activeIdx) ?: createdIds.lastOrNull()
            _state.value = _state.value.copy(
                isActive = true,
                hasSuspendedResumableSession = false,
                activeTabId = targetId
            )
            SecurityAuditLogger.event("Browser", "Resumed permitted browser navigation state after reauth")
        } else {
            suspendedTabUrls = emptyList()
            suspendedActiveIndex = 0
            if (sessions.isEmpty()) {
                createNewTab(BrowserSessionManager.DEFAULT_HOME_URL)
            } else {
                _state.value = _state.value.copy(isActive = true, hasSuspendedResumableSession = false)
            }
            SecurityAuditLogger.event("Browser", "Private GeckoView session started")
        }
    }

    override suspend fun suspendSessionOnBackground(autoClearOnExit: Boolean) {
        if (autoClearOnExit || _state.value.policy.clearDataOnExit) {
            suspendedTabUrls = emptyList()
            suspendedActiveIndex = 0
            terminateSessionAndClearData()
            return
        }

        // Preserve ONLY permitted navigation URLs (never cookies, cache, or plaintext content)
        val policy = _state.value.policy
        val currentTabs = _state.value.tabs
        val permittedUrls = currentTabs.mapNotNull { tab ->
            val u = tab.currentUrl
            if (BrowserUrlSanitizer.isNavigationAllowed(u, policy.httpsOnly)) u else null
        }
        val activeIdx = currentTabs.indexOfFirst { it.tabId == _state.value.activeTabId }.coerceAtLeast(0)

        closeLiveSessionsOnly()
        clearBrowserDiskArtifacts()
        suspendedTabUrls = permittedUrls
        suspendedActiveIndex = activeIdx
        ephemeralContextId = newEphemeralContextId()
        _state.value = BrowserSessionSnapshot(
            isActive = false,
            hasSuspendedResumableSession = permittedUrls.isNotEmpty(),
            policy = policy
        )
        SecurityAuditLogger.event("Browser", "Suspended browser session on background (urls=${permittedUrls.size})")
    }

    fun getActiveGeckoSession(): GeckoSession? {
        val activeId = _state.value.activeTabId ?: return null
        return sessions[activeId]
    }

    override fun createNewTab(initialUrl: String): String {
        val rt = ensureRuntime()
        val tabId = "tab_${UUID.randomUUID().toString().take(8)}"
        val policy = _state.value.policy
        val sessionSettings = GeckoSessionSettings.Builder()
            .usePrivateMode(true)
            .useTrackingProtection(policy.strictTrackingProtection)
            .allowJavascript(policy.javaScriptEnabled)
            .suspendMediaWhenInactive(true)
            .contextId(ephemeralContextId)
            .build()

        val session = GeckoSession(sessionSettings)
        attachDelegates(tabId, session)
        session.open(rt)

        sessions[tabId] = session
        val normalized = BrowserUrlSanitizer.normalizeInputToUrl(initialUrl, policy.httpsOnly)
        val summary = BrowserTabSummary(
            tabId = tabId,
            title = "Private Tab",
            currentUrl = normalized ?: BrowserSessionManager.DEFAULT_HOME_URL,
            progress = 0,
            isLoading = true,
            canGoBack = false,
            canGoForward = false,
            isSecureHttps = (normalized ?: "").startsWith("https://")
        )
        _state.value = _state.value.copy(
            isActive = true,
            tabs = _state.value.tabs + summary,
            activeTabId = tabId
        )
        if (normalized != null) {
            session.loadUri(normalized)
        }
        return tabId
    }

    override fun selectTab(tabId: String) {
        if (sessions.containsKey(tabId)) {
            _state.value = _state.value.copy(activeTabId = tabId)
        }
    }

    override fun closeTab(tabId: String) {
        val removed = sessions.remove(tabId)
        removed?.close()
        val remaining = _state.value.tabs.filterNot { it.tabId == tabId }
        if (remaining.isEmpty()) {
            val replacementId = createNewTab(BrowserSessionManager.DEFAULT_HOME_URL)
            _state.value = _state.value.copy(activeTabId = replacementId)
        } else {
            val nextActive = if (_state.value.activeTabId == tabId) {
                remaining.last().tabId
            } else {
                _state.value.activeTabId
            }
            _state.value = _state.value.copy(tabs = remaining, activeTabId = nextActive)
        }
    }

    override fun navigate(input: String) {
        val activeId = _state.value.activeTabId ?: return
        val session = sessions[activeId] ?: return
        val policy = _state.value.policy
        val resolved = BrowserUrlSanitizer.normalizeInputToUrl(input, policy.httpsOnly)
        if (resolved == null) {
            _state.value = _state.value.copy(
                blockedNavigationMessage = "Blocked unsafe or unsupported URL scheme."
            )
            return
        }
        updateTab(activeId) { it.copy(currentUrl = resolved, isLoading = true, blocked = false) }
        session.loadUri(resolved)
    }

    override fun goBack() {
        getActiveGeckoSession()?.goBack()
    }

    override fun goForward() {
        getActiveGeckoSession()?.goForward()
    }

    override fun reload() {
        getActiveGeckoSession()?.reload()
    }

    override fun updatePolicy(policy: BrowserPolicy) {
        _state.value = _state.value.copy(policy = policy)
        runtime?.settings?.apply {
            javaScriptEnabled = policy.javaScriptEnabled
            allowInsecureConnections = if (policy.httpsOnly) {
                GeckoRuntimeSettings.HTTPS_ONLY
            } else {
                GeckoRuntimeSettings.ALLOW_ALL
            }
        }
        sessions.values.forEach { session ->
            session.settings.useTrackingProtection = policy.strictTrackingProtection
            session.settings.allowJavascript = policy.javaScriptEnabled
        }
    }

    override fun dismissDownloadAlert() {
        _state.value = _state.value.copy(pendingDownloadAlert = null)
    }

    override fun clearBlockedMessage() {
        _state.value = _state.value.copy(blockedNavigationMessage = null)
    }

    override suspend fun terminateSessionAndClearData() {
        suspendedTabUrls = emptyList()
        suspendedActiveIndex = 0
        closeLiveSessionsOnly()
        clearBrowserDiskArtifacts()
        ephemeralContextId = newEphemeralContextId()
        _state.value = BrowserSessionSnapshot(
            isActive = false,
            hasSuspendedResumableSession = false,
            policy = _state.value.policy
        )
        SecurityAuditLogger.event("Browser", "Private browser session terminated and data cleared")
    }

    private suspend fun closeLiveSessionsOnly() {
        val activeSessions = sessions.values.toList()
        sessions.clear()
        if (activeSessions.isNotEmpty() || runtime != null) {
            scope.launch {
                activeSessions.forEach { session ->
                    try {
                        session.stop()
                        session.close()
                    } catch (_: Exception) {
                    }
                }
                try {
                    runtime?.storageController?.clearDataForSessionContext(ephemeralContextId)
                    runtime?.storageController?.clearData(StorageController.ClearFlags.ALL)
                } catch (_: Exception) {
                }
            }.join()
        }
    }

    fun clearBrowserDiskArtifacts() {
        listOf(
            File(context.cacheDir, "gecko"),
            File(context.cacheDir, "mozilla"),
            File(context.filesDir, "mozilla"),
            File(context.filesDir, "browser_temp")
        ).forEach { dir ->
            if (dir.exists()) {
                dir.deleteRecursively()
            }
        }
    }

    private fun ensureRuntime(): GeckoRuntime {
        runtime?.let { return it }
        val policy = _state.value.policy
        val contentBlocking = ContentBlocking.Settings.Builder()
            .antiTracking(
                if (policy.strictTrackingProtection) ContentBlocking.AntiTracking.STRICT
                else ContentBlocking.AntiTracking.DEFAULT
            )
            .enhancedTrackingProtectionLevel(
                if (policy.strictTrackingProtection) ContentBlocking.EtpLevel.STRICT
                else ContentBlocking.EtpLevel.DEFAULT
            )
            .cookieBehaviorPrivateMode(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
            .strictSocialTrackingProtection(true)
            .emailTrackerBlockingPrivateMode(true)
            .queryParameterStrippingPrivateBrowsingEnabled(true)
            .cookiePurging(true)
            .build()

        val settings = GeckoRuntimeSettings.Builder()
            .globalPrivacyControlEnabled(true)
            .javaScriptEnabled(policy.javaScriptEnabled)
            .remoteDebuggingEnabled(false)
            .aboutConfigEnabled(false)
            .loginAutofillEnabled(false)
            .consoleOutput(false)
            .debugLogging(false)
            .allowInsecureConnections(
                if (policy.httpsOnly) GeckoRuntimeSettings.HTTPS_ONLY
                else GeckoRuntimeSettings.ALLOW_ALL
            )
            .contentBlocking(contentBlocking)
            .build()

        val created = GeckoRuntime.create(context.applicationContext, settings)
        runtime = created
        return created
    }

    private fun attachDelegates(tabId: String, session: GeckoSession) {
        session.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession,
                url: String?,
                perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>,
                hasUserGesture: Boolean
            ) {
                val safeUrl = url.orEmpty()
                updateTab(tabId) {
                    it.copy(
                        currentUrl = safeUrl,
                        isSecureHttps = safeUrl.startsWith("https://", ignoreCase = true)
                    )
                }
            }

            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                updateTab(tabId) { it.copy(canGoBack = canGoBack) }
            }

            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
                updateTab(tabId) { it.copy(canGoForward = canGoForward) }
            }

            override fun onLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest
            ): GeckoResult<AllowOrDeny> {
                val allowed = BrowserUrlSanitizer.isNavigationAllowed(
                    uriString = request.uri,
                    httpsOnly = _state.value.policy.httpsOnly
                )
                return if (allowed) {
                    GeckoResult.fromValue(AllowOrDeny.ALLOW)
                } else {
                    _state.value = _state.value.copy(
                        blockedNavigationMessage = "Blocked non-HTTPS or restricted scheme navigation."
                    )
                    GeckoResult.fromValue(AllowOrDeny.DENY)
                }
            }
        }

        session.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onProgressChange(session: GeckoSession, progress: Int) {
                updateTab(tabId) {
                    it.copy(progress = progress, isLoading = progress < 100)
                }
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                updateTab(tabId) { it.copy(isLoading = false, progress = 100) }
            }
        }

        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                updateTab(tabId) { it.copy(title = title?.take(48).orEmpty().ifBlank { "Private Tab" }) }
            }

            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                // Do not auto-write downloads into public storage; warn user clearly.
                _state.value = _state.value.copy(
                    pendingDownloadAlert = BrowserDownloadAlert(
                        url = response.uri,
                        contentType = response.headers["content-type"] ?: "application/octet-stream",
                        contentLength = response.headers["content-length"]?.toLongOrNull() ?: -1L
                    )
                )
            }
        }

        session.permissionDelegate = object : GeckoSession.PermissionDelegate {
            override fun onContentPermissionRequest(
                session: GeckoSession,
                perm: GeckoSession.PermissionDelegate.ContentPermission
            ): GeckoResult<Int> {
                // Deny invasive site permissions (geolocation, camera, mic, persistent storage) by default
                return GeckoResult.fromValue(GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY)
            }
        }
    }

    private inline fun updateTab(
        tabId: String,
        transform: (TabEditScope) -> TabEditScope
    ) {
        val currentList = _state.value.tabs
        val updated = currentList.map { tab ->
            if (tab.tabId == tabId) {
                val edited = transform(
                    TabEditScope(
                        title = tab.title,
                        currentUrl = tab.currentUrl,
                        progress = tab.progress,
                        isLoading = tab.isLoading,
                        canGoBack = tab.canGoBack,
                        canGoForward = tab.canGoForward,
                        isSecureHttps = tab.isSecureHttps,
                        blocked = false
                    )
                )
                tab.copy(
                    title = edited.title,
                    currentUrl = edited.currentUrl,
                    progress = edited.progress,
                    isLoading = edited.isLoading,
                    canGoBack = edited.canGoBack,
                    canGoForward = edited.canGoForward,
                    isSecureHttps = edited.isSecureHttps
                )
            } else tab
        }
        _state.value = _state.value.copy(tabs = updated)
    }

    private data class TabEditScope(
        val title: String,
        val currentUrl: String,
        val progress: Int,
        val isLoading: Boolean,
        val canGoBack: Boolean,
        val canGoForward: Boolean,
        val isSecureHttps: Boolean,
        val blocked: Boolean
    )

    private fun newEphemeralContextId(): String = "veil_pbm_${UUID.randomUUID()}"
}

/**
 * Pure Kotlin URL & scheme validator for Browser navigation security.
 */
object BrowserUrlSanitizer {
    private val ALLOWED_SCHEMES = setOf("https", "http", "about")
    private val BLOCKED_SCHEMES = setOf("file", "content", "javascript", "data", "intent", "market")

    fun normalizeInputToUrl(rawInput: String, httpsOnly: Boolean): String? {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) return null

        val lower = trimmed.lowercase()
        val explicitScheme = trimmed.substringBefore(":", missingDelimiterValue = "").lowercase()
        if (trimmed.contains(":") && explicitScheme in BLOCKED_SCHEMES) {
            return null
        }

        if (lower.startsWith("https://") || lower == "about:blank") {
            return trimmed
        }
        if (lower.startsWith("http://")) {
            return if (httpsOnly) {
                "https://" + trimmed.removePrefix("http://").removePrefix("HTTP://")
            } else {
                trimmed
            }
        }

        // If input has spaces or no dot, treat as private DuckDuckGo search query
        val looksLikeDomain = !trimmed.contains(" ") && trimmed.contains(".")
        return if (looksLikeDomain) {
            "https://$trimmed"
        } else {
            "https://duckduckgo.com/?q=${Uri.encode(trimmed)}"
        }
    }

    fun isNavigationAllowed(uriString: String, httpsOnly: Boolean): Boolean {
        val lower = uriString.trim().lowercase()
        val scheme = lower.substringBefore(":", "")
        if (scheme in BLOCKED_SCHEMES || scheme !in ALLOWED_SCHEMES) {
            return false
        }
        if (scheme == "about") {
            return lower == "about:blank"
        }
        if (httpsOnly && scheme == "http") {
            return false
        }
        return true
    }
}
