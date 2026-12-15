package com.veil.vault.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.veil.vault.core.authentication.AuthManager
import com.veil.vault.core.authentication.CredentialRegistrationResult
import com.veil.vault.core.crypto.KeyHardwareBacking
import com.veil.vault.core.crypto.KeyHierarchyManager
import com.veil.vault.core.session.VeilAppStateController
import com.veil.vault.domain.model.MotionSensitivity
import com.veil.vault.domain.model.SecuritySettings
import com.veil.vault.domain.repository.MotionDetectionManager
import com.veil.vault.domain.repository.MotionMonitorSnapshot
import com.veil.vault.domain.repository.SecuritySettingsRepository
import com.veil.vault.domain.repository.WipeManager
import com.veil.vault.domain.repository.WipeStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SecuritySettingsViewModel @Inject constructor(
    private val settingsRepository: SecuritySettingsRepository,
    private val keyHierarchyManager: KeyHierarchyManager,
    private val authManager: AuthManager,
    private val motionDetectionManager: MotionDetectionManager,
    private val wipeManager: WipeManager,
    private val appStateController: VeilAppStateController
) : ViewModel() {

    val settings: StateFlow<SecuritySettings> = settingsRepository.observeSettings()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SecuritySettings())

    val motionState: StateFlow<MotionMonitorSnapshot> = motionDetectionManager.state

    val wipeStatus: StateFlow<WipeStatus> = wipeManager.status

    private val _hardwareBacking = MutableStateFlow(KeyHardwareBacking.SOFTWARE_OR_UNKNOWN)
    val hardwareBacking: StateFlow<KeyHardwareBacking> = _hardwareBacking.asStateFlow()

    private val _feedbackMessage = MutableStateFlow<String?>(null)
    val feedbackMessage: StateFlow<String?> = _feedbackMessage.asStateFlow()

    init {
        refreshHardwareStatus()
        motionDetectionManager.refreshSensorAvailability()
    }

    fun refreshHardwareStatus() {
        _hardwareBacking.value = keyHierarchyManager.getRootHardwareBacking()
    }

    fun setAutoLockTimeout(seconds: Long) {
        viewModelScope.launch {
            settingsRepository.updateAutoLockTimeout(seconds)
            _feedbackMessage.value = "Auto-lock timeout updated to ${seconds}s."
        }
    }

    fun setLockOnBackground(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateVaultLockOnBackground(enabled)
        }
    }

    fun setThrottlingPolicy(maxAttempts: Int, baseDelaySec: Long) {
        viewModelScope.launch {
            settingsRepository.updateThrottlingPolicy(maxAttempts, baseDelaySec)
            _feedbackMessage.value = "Authentication throttling updated ($maxAttempts attempts, ${baseDelaySec}s base)."
        }
    }

    fun setMotionLock(enabled: Boolean, sensitivity: MotionSensitivity) {
        viewModelScope.launch {
            settingsRepository.updateMotionLock(enabled, sensitivity)
            if (enabled) {
                motionDetectionManager.startMonitoring(forceEnable = true)
            } else {
                motionDetectionManager.stopMonitoring()
            }
        }
    }

    fun setMotionTestMode(enabled: Boolean) {
        motionDetectionManager.setTestMode(enabled)
    }

    fun refreshMotionDiagnostics() {
        motionDetectionManager.refreshSensorAvailability()
    }

    fun rotateVaultPassword(currentPwd: CharArray, newPwd: CharArray) {
        viewModelScope.launch {
            val res = authManager.rotateVaultPassword(currentPwd, newPwd)
            _feedbackMessage.value = when (res) {
                CredentialRegistrationResult.Success -> "Vault PIN rotated and VMK re-wrapped."
                CredentialRegistrationResult.CurrentPasswordMismatch -> "Current vault PIN is incorrect."
                CredentialRegistrationResult.DuplicatePasswordNotAllowed -> "New PIN cannot match another credential."
                is CredentialRegistrationResult.InvalidPinFormat -> "PIN must be ${res.requiredDigits} numeric digits (0-9)."
                is CredentialRegistrationResult.PasswordTooShort -> "Minimum ${res.minLength} digits required."
                CredentialRegistrationResult.WipeInProgress -> "Emergency wipe in progress."
            }
        }
    }

    fun executeEmergencyWipe() {
        viewModelScope.launch {
            appStateController.onWipeTriggered()
            val result = wipeManager.executeEmergencyWipe()
            if (result is WipeStatus.CompletedReset && result.verifiedClean) {
                appStateController.onWipeVerifiedClean()
            }
        }
    }

    fun resumeWipeIfPending() {
        viewModelScope.launch {
            if (wipeManager.isWipePending()) {
                appStateController.onWipeTriggered()
            }
            val result = wipeManager.resumeWipeIfPending()
            if (result is WipeStatus.CompletedReset && result.verifiedClean) {
                appStateController.onWipeVerifiedClean()
            } else if (wipeManager.isPostWipeGalleryActive()) {
                appStateController.onWipeVerifiedClean()
            }
        }
    }

    fun acknowledgeWipeReset(onDone: () -> Unit) {
        wipeManager.acknowledgeWipeCompletion()
        onDone()
    }

    fun clearFeedback() {
        _feedbackMessage.value = null
    }
}
