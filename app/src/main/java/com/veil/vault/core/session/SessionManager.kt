package com.veil.vault.core.session

import com.veil.vault.core.security.SecurityAuditLogger
import com.veil.vault.core.security.TimeProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Centralized session manager enforcing strict isolation between application launch
 * sessions (Browser / Game / Wipe) and Vault authorization capabilities.
 */
@Singleton
class SessionManager @Inject constructor(
    private val timeProvider: TimeProvider
) {
    private data class ActiveVaultHolder(
        val capability: VaultAccessCapability,
        val keyMaterial: VaultKeyMaterial,
        var lastActivityElapsedMs: Long,
        var timeoutMs: Long
    )

    private val lock = Any()

    private val _appSessionState = MutableStateFlow<AppSessionState>(AppSessionState.Unauthenticated)
    val appSessionState: StateFlow<AppSessionState> = _appSessionState.asStateFlow()

    private val _vaultSessionState = MutableStateFlow<VaultSessionState>(VaultSessionState.Locked)
    val vaultSessionState: StateFlow<VaultSessionState> = _vaultSessionState.asStateFlow()

    private var activeAppToken: AppSessionToken? = null
    private var activeVaultHolder: ActiveVaultHolder? = null
    private var backgroundedAtElapsedMs: Long? = null

    fun startAppSession(route: LaunchRoute): AppSessionToken {
        synchronized(lock) {
            activeAppToken?.revoke()
            // Starting a launch session NEVER unlocks the vault; ensure any leftover vault session is locked.
            lockVaultInternal("launch_session_started")
            val token = AppSessionToken(
                route = route,
                issuedAtEpochMs = timeProvider.wallClockEpochMs()
            )
            activeAppToken = token
            _appSessionState.value = AppSessionState.Authenticated(token)
            SecurityAuditLogger.event("Session", "App session established for route=$route")
            return token
        }
    }

    fun isAppSessionValid(route: LaunchRoute? = null): Boolean {
        synchronized(lock) {
            val token = activeAppToken ?: return false
            if (!token.isValid) return false
            return route == null || token.route == route
        }
    }

    fun endAppSession() {
        synchronized(lock) {
            activeAppToken?.revoke()
            activeAppToken = null
            _appSessionState.value = AppSessionState.Unauthenticated
            SecurityAuditLogger.event("Session", "App session ended")
        }
    }

    fun unlockVault(rawVaultMasterKey: ByteArray, autoLockTimeoutSeconds: Long): VaultAccessCapability {
        synchronized(lock) {
            lockVaultInternal("re_unlock")
            val nowElapsed = timeProvider.elapsedRealtimeMs()
            val timeoutMs = if (autoLockTimeoutSeconds > 0L) autoLockTimeoutSeconds * 1000L else DEFAULT_TIMEOUT_MS
            val capability = VaultAccessCapability(issuedAtElapsedMs = nowElapsed)
            val material = VaultKeyMaterial(rawVaultMasterKey)
            activeVaultHolder = ActiveVaultHolder(
                capability = capability,
                keyMaterial = material,
                lastActivityElapsedMs = nowElapsed,
                timeoutMs = timeoutMs
            )
            _vaultSessionState.value = VaultSessionState.Unlocked(
                capability = capability,
                lastActivityElapsedMs = nowElapsed,
                timeoutMs = timeoutMs
            )
            SecurityAuditLogger.event("Session", "Vault capability issued")
            return capability
        }
    }

    fun currentVaultCapabilityOrNull(): VaultAccessCapability? {
        synchronized(lock) {
            val holder = activeVaultHolder ?: return null
            if (isExpired(holder)) {
                lockVaultInternal("inactivity_timeout")
                return null
            }
            return holder.capability
        }
    }

    fun requireActiveVaultCapability(): VaultAccessCapability {
        return currentVaultCapabilityOrNull() ?: throw VaultLockedException()
    }

    fun <R> withAuthorizedVaultKey(
        capability: VaultAccessCapability,
        block: (ByteArray) -> R
    ): R {
        val holder = synchronized(lock) {
            val current = activeVaultHolder ?: throw VaultLockedException("No active vault session.")
            if (capability.isRevoked || current.capability.capabilityId != capability.capabilityId) {
                throw VaultLockedException("Vault capability is revoked or stale.")
            }
            if (isExpired(current)) {
                lockVaultInternal("inactivity_timeout")
                throw VaultLockedException("Vault session expired due to inactivity.")
            }
            val now = timeProvider.elapsedRealtimeMs()
            current.lastActivityElapsedMs = now
            _vaultSessionState.value = VaultSessionState.Unlocked(
                capability = current.capability,
                lastActivityElapsedMs = now,
                timeoutMs = current.timeoutMs
            )
            current
        }
        return holder.keyMaterial.withKey(block)
    }

    fun recordUserActivity() {
        synchronized(lock) {
            val current = activeVaultHolder ?: return
            if (isExpired(current)) {
                lockVaultInternal("inactivity_timeout")
            } else {
                val now = timeProvider.elapsedRealtimeMs()
                current.lastActivityElapsedMs = now
                _vaultSessionState.value = VaultSessionState.Unlocked(
                    capability = current.capability,
                    lastActivityElapsedMs = now,
                    timeoutMs = current.timeoutMs
                )
            }
        }
    }

    fun updateTimeoutSeconds(autoLockTimeoutSeconds: Long) {
        synchronized(lock) {
            val current = activeVaultHolder ?: return
            current.timeoutMs = if (autoLockTimeoutSeconds > 0L) autoLockTimeoutSeconds * 1000L else DEFAULT_TIMEOUT_MS
            if (isExpired(current)) {
                lockVaultInternal("timeout_policy_updated")
            } else {
                _vaultSessionState.value = VaultSessionState.Unlocked(
                    capability = current.capability,
                    lastActivityElapsedMs = current.lastActivityElapsedMs,
                    timeoutMs = current.timeoutMs
                )
            }
        }
    }

    fun enforceInactivityTimeout(): Boolean {
        synchronized(lock) {
            val current = activeVaultHolder ?: return false
            if (isExpired(current)) {
                lockVaultInternal("inactivity_timeout")
                return true
            }
            return false
        }
    }

    fun onAppBackgrounded(vaultLockOnBackground: Boolean) {
        synchronized(lock) {
            backgroundedAtElapsedMs = timeProvider.elapsedRealtimeMs()
            if (vaultLockOnBackground && activeVaultHolder != null) {
                lockVaultInternal("app_backgrounded")
            }
        }
    }

    fun onAppForegrounded() {
        synchronized(lock) {
            backgroundedAtElapsedMs = null
            enforceInactivityTimeout()
        }
    }

    fun lockVault(reason: String = "explicit_lock") {
        synchronized(lock) {
            lockVaultInternal(reason)
        }
    }

    fun lockAllSessions(reason: String = "lock_all") {
        synchronized(lock) {
            lockVaultInternal(reason)
            activeAppToken?.revoke()
            activeAppToken = null
            _appSessionState.value = AppSessionState.Unauthenticated
            SecurityAuditLogger.event("Session", "All sessions locked ($reason)")
        }
    }

    private fun isExpired(holder: ActiveVaultHolder): Boolean {
        if (holder.capability.isRevoked || holder.keyMaterial.isDestroyed) return true
        val elapsed = timeProvider.elapsedRealtimeMs() - holder.lastActivityElapsedMs
        return elapsed >= holder.timeoutMs
    }

    private fun lockVaultInternal(reason: String) {
        val current = activeVaultHolder
        if (current != null) {
            current.capability.revoke()
            current.keyMaterial.destroy()
            activeVaultHolder = null
            SecurityAuditLogger.event("Session", "Vault locked ($reason)")
        }
        _vaultSessionState.value = VaultSessionState.Locked
    }

    companion object {
        private const val DEFAULT_TIMEOUT_MS = 120_000L
    }
}
