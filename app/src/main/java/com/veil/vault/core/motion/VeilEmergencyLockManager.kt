package com.veil.vault.core.motion

import com.veil.vault.core.security.SecurityAuditLogger
import com.veil.vault.core.session.VeilAppStateController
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
 * clears/suspends active browser session according to policy, and transitions
 * authoritative state back to DECOY_GAME. Never triggers data wipe.
 */
@Singleton
class VeilEmergencyLockManager @Inject constructor(
    private val appStateController: VeilAppStateController,
    private val browserSessionManager: BrowserSessionManager,
    private val settingsRepository: SecuritySettingsRepository
) : EmergencyLockManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _lockEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    override val lockEvents: SharedFlow<String> = _lockEvents.asSharedFlow()
    override val isReady: Boolean = true

    override fun triggerEmergencyLock(reason: String) {
        appStateController.onEmergencyMotionLock()
        _lockEvents.tryEmit(reason)
        scope.launch {
            try {
                val settings = settingsRepository.getSettings()
                if (browserSessionManager.state.value.isActive || browserSessionManager.state.value.tabs.isNotEmpty()) {
                    browserSessionManager.suspendSessionOnBackground(settings.browserAutoClearOnExit)
                }
            } catch (_: Exception) {
            }
        }
        SecurityAuditLogger.warn("EmergencyLock", "Emergency lock activated: $reason")
    }
}
