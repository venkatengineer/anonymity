package com.veil.vault

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.veil.vault.core.network.monitoring.RadioExposureMonitor
import com.veil.vault.core.security.SecurityAuditLogger
import com.veil.vault.core.security.SystemDialogInFlightGuard
import com.veil.vault.core.session.SessionManager
import com.veil.vault.core.session.VeilAppStateController
import com.veil.vault.domain.repository.BrowserSessionManager
import com.veil.vault.domain.repository.MotionDetectionManager
import com.veil.vault.domain.repository.SecuritySettingsRepository
import com.veil.vault.domain.repository.WipeManager
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class VeilApplication : Application(), DefaultLifecycleObserver {

    @Inject lateinit var sessionManager: SessionManager
    @Inject lateinit var appStateController: VeilAppStateController
    @Inject lateinit var browserSessionManager: BrowserSessionManager
    @Inject lateinit var settingsRepository: SecuritySettingsRepository
    @Inject lateinit var motionDetectionManager: MotionDetectionManager
    @Inject lateinit var wipeManager: WipeManager
    @Inject lateinit var systemDialogGuard: SystemDialogInFlightGuard
    @Inject lateinit var radioExposureMonitor: RadioExposureMonitor

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super<Application>.onCreate()
        ProcessLifecycleOwner.get().lifecycle.addObserver(this)

        // Resume any interrupted emergency wipe before allowing normal operations
        appScope.launch {
            if (wipeManager.isWipePending()) {
                appStateController.onWipeTriggered()
                val res = wipeManager.resumeWipeIfPending()
                if (res is com.veil.vault.domain.repository.WipeStatus.CompletedReset && res.verifiedClean) {
                    appStateController.onWipeVerifiedClean()
                }
            }
        }

        // Periodic inactivity watchdog so idle Vaults lock on schedule
        appScope.launch {
            while (isActive) {
                delay(5_000L)
                if (sessionManager.enforceInactivityTimeout()) {
                    appStateController.onVaultLocked("inactivity_timeout")
                }
            }
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        systemDialogGuard.clear()
        sessionManager.onAppForegrounded()
        appScope.launch {
            if (wipeManager.isWipePending()) {
                appStateController.onWipeTriggered()
                val res = wipeManager.resumeWipeIfPending()
                if (res is com.veil.vault.domain.repository.WipeStatus.CompletedReset && res.verifiedClean) {
                    appStateController.onWipeVerifiedClean()
                }
                return@launch
            }
            val settings = settingsRepository.getSettings()
            if (settings.motionLockEnabled) {
                motionDetectionManager.startMonitoring(forceEnable = true)
            }
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        motionDetectionManager.stopMonitoring()
        if (systemDialogGuard.shouldDeferBackgroundLock()) {
            SecurityAuditLogger.event("Lifecycle", "Deferred background lock during OS consent dialog")
            return
        }
        // Automatically drop granted Location permissions on process close (Android 13+)
        radioExposureMonitor.scheduleAutoRevokeLocationPermission()
        // Synchronously invalidate active private UI and return state to DECOY_GAME cover
        appStateController.onAppBackgrounded()
        appScope.launch {
            val autoClearBrowser = try {
                if (wipeManager.isWipePending()) true else settingsRepository.getSettings().browserAutoClearOnExit
            } catch (_: Exception) {
                true
            }
            try {
                if (browserSessionManager.state.value.isActive || browserSessionManager.state.value.tabs.isNotEmpty()) {
                    browserSessionManager.suspendSessionOnBackground(autoClearBrowser)
                }
            } catch (_: Exception) {
            }
            SecurityAuditLogger.event("Lifecycle", "App moved to background; private UI invalidated (autoClearBrowser=$autoClearBrowser)")
        }
    }
}
