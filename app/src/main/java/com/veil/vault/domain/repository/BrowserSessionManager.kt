package com.veil.vault.domain.repository

import kotlinx.coroutines.flow.StateFlow

data class BrowserTabSummary(
    val tabId: String,
    val title: String,
    val currentUrl: String,
    val progress: Int,
    val isLoading: Boolean,
    val canGoBack: Boolean,
    val canGoForward: Boolean,
    val isSecureHttps: Boolean
)

data class BrowserDownloadAlert(
    val url: String,
    val contentType: String,
    val contentLength: Long
)

data class BrowserPolicy(
    val httpsOnly: Boolean = true,
    val strictTrackingProtection: Boolean = true,
    val javaScriptEnabled: Boolean = true,
    val clearDataOnExit: Boolean = true
)

data class BrowserSessionSnapshot(
    val isActive: Boolean = false,
    val hasSuspendedResumableSession: Boolean = false,
    val tabs: List<BrowserTabSummary> = emptyList(),
    val activeTabId: String? = null,
    val policy: BrowserPolicy = BrowserPolicy(),
    val pendingDownloadAlert: BrowserDownloadAlert? = null,
    val blockedNavigationMessage: String? = null
)

interface BrowserSessionManager {
    val state: StateFlow<BrowserSessionSnapshot>

    fun startPrivateSession()
    fun resumeOrStartPrivateSession(allowResume: Boolean)
    suspend fun suspendSessionOnBackground(autoClearOnExit: Boolean)
    fun createNewTab(initialUrl: String = DEFAULT_HOME_URL): String
    fun selectTab(tabId: String)
    fun closeTab(tabId: String)
    fun navigate(input: String)
    fun goBack()
    fun goForward()
    fun reload()
    fun updatePolicy(policy: BrowserPolicy)
    fun dismissDownloadAlert()
    fun clearBlockedMessage()
    suspend fun terminateSessionAndClearData()

    companion object {
        const val DEFAULT_HOME_URL = "https://duckduckgo.com/"
    }
}
