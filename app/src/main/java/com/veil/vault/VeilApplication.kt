package com.veil.vault

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.veil.vault.core.security.SecurityAuditLogger
import com.veil.vault.core.session.SessionManager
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
    @Inject lateinit var settingsRepository: SecuritySettingsRepository
    @Inject lateinit var motionDetectionManager: MotionDetectionManager
    @Inject lateinit var wipeManager: WipeManager

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super<Application>.onCreate()
        ProcessLifecycleOwner.get().lifecycle.addObserver(this)

        // Resume any interrupted emergency wipe before allowing normal operations
        appScope.launch {
            if (wipeManager.isWipePending()) {
                wipeManager.resumeWipeIfPending()
            }
        }

        // Periodic inactivity watchdog so idle Vaults lock on schedule
        appScope.launch {
            while (isActive) {
                delay(5_000L)
                sessionManager.enforceInactivityTimeout()
            }
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        sessionManager.onAppForegrounded()
        appScope.launch {
            if (wipeManager.isWipePending()) {
                wipeManager.resumeWipeIfPending()
                return@launch
            }
            val settings = settingsRepository.getSettings()
            if (settings.motionLockEnabled) {
                motionDetectionManager.startMonitoring()
            }
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        motionDetectionManager.stopMonitoring()
        appScope.launch {
            val lockOnBackground = try {
                if (wipeManager.isWipePending()) true else settingsRepository.getSettings().vaultLockOnBackground
            } catch (_: Exception) {
                true
            }
            sessionManager.onAppBackgrounded(lockOnBackground)
            SecurityAuditLogger.event("Lifecycle", "App moved to background (lockVault=$lockOnBackground)")
        }
    }
}
