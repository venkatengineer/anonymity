package com.veil.vault.core.motion

import com.veil.vault.core.security.SecurityAuditLogger
import com.veil.vault.core.session.SessionManager
import com.veil.vault.domain.repository.BrowserSessionManager
import com.veil.vault.domain.repository.EmergencyLockManager
import com.veil.vault.domain.repository.SecuritySettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Coordinates immediate non-destructive emergency locking.
 *
 * Invalidates active Vault capabilities and App sessions, clears sensitive UI state,
 * terminates ephemeral browser data when configured, and returns the user to the
 * locked authentication gate. Never triggers data wipe.
 */
@Singleton
class VeilEmergencyLockManager @Inject constructor(
    private val sessionManager: SessionManager,
    private val browserSessionManager: BrowserSessionManager,
    private val settingsRepository: SecuritySettingsRepository
) : EmergencyLockManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _lockEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    override val lockEvents: SharedFlow<String> = _lockEvents.asSharedFlow()

    override fun triggerEmergencyLock(reason: String) {
        sessionManager.lockAllSessions(reason)
        _lockEvents.tryEmit(reason)
        scope.launch {
            try {
                val settings = settingsRepository.getSettings()
                if (settings.browserAutoClearOnExit && browserSessionManager.state.value.isActive) {
                    browserSessionManager.terminateSessionAndClearData()
                }
            } catch (_: Exception) {
            }
        }
        SecurityAuditLogger.warn("EmergencyLock", "Emergency lock activated: $reason")
    }
}
