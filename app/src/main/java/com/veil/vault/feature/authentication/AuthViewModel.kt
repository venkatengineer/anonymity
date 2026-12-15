package com.veil.vault.feature.authentication

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.veil.vault.core.authentication.AuthManager
import com.veil.vault.core.authentication.AuthResult
import com.veil.vault.core.authentication.CredentialRegistrationResult
import com.veil.vault.core.authentication.CredentialSetupStatus
import com.veil.vault.core.database.entities.CredentialType
import com.veil.vault.core.session.LaunchRoute
import com.veil.vault.domain.repository.BrowserSessionManager
import com.veil.vault.domain.repository.WipeManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AuthUiState(
    val isBusy: Boolean = false,
    val errorMessage: String? = null,
    val throttleSecondsRemaining: Long = 0L,
    val isWipePending: Boolean = false
)

sealed class AuthNavigationEvent {
    data object ToBrowser : AuthNavigationEvent()
    data object ToDecoyGame : AuthNavigationEvent()
    data object ToVaultHome : AuthNavigationEvent()
    data object ToEmergencyWipe : AuthNavigationEvent()
    data object ToMainAuth : AuthNavigationEvent()
}

@HiltViewModel
class AuthViewModel @Inject constructor(
    private val authManager: AuthManager,
    private val wipeManager: WipeManager,
    private val browserSessionManager: BrowserSessionManager
) : ViewModel() {

    val setupStatus: StateFlow<CredentialSetupStatus> = authManager.observeSetupStatus()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = CredentialSetupStatus(isSetupComplete = false, registeredTypes = emptySet())
        )

    private val _uiState = MutableStateFlow(AuthUiState(isWipePending = wipeManager.isWipePending()))
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    private val _navigationEvents = MutableSharedFlow<AuthNavigationEvent>(extraBufferCapacity = 4)
    val navigationEvents: SharedFlow<AuthNavigationEvent> = _navigationEvents.asSharedFlow()

    fun refreshWipePending() {
        _uiState.value = _uiState.value.copy(isWipePending = wipeManager.isWipePending())
    }

    fun registerAllCredentials(
        browserPassword: CharArray,
        gamePassword: CharArray,
        wipePassword: CharArray,
        vaultPassword: CharArray
    ) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isBusy = true, errorMessage = null)
            val entries = listOf(
                CredentialType.BROWSER to browserPassword,
                CredentialType.GAME to gamePassword,
                CredentialType.WIPE to wipePassword,
                CredentialType.VAULT to vaultPassword
            )

            // Validate distinct 4-digit numeric PINs before writing
            for ((_, pwd) in entries) {
                if (pwd.size != AuthManager.PIN_LENGTH || !pwd.all { it in '0'..'9' }) {
                    entries.forEach { it.second.fill('\u0000') }
                    _uiState.value = _uiState.value.copy(
                        isBusy = false,
                        errorMessage = "All four PINs must be exactly ${AuthManager.PIN_LENGTH} digits (0-9)."
                    )
                    return@launch
                }
            }
            for (i in entries.indices) {
                for (j in i + 1 until entries.size) {
                    if (entries[i].second.contentEquals(entries[j].second)) {
                        entries.forEach { it.second.fill('\u0000') }
                        _uiState.value = _uiState.value.copy(
                            isBusy = false,
                            errorMessage = "All four PINs must be distinct."
                        )
                        return@launch
                    }
                }
            }

            for ((type, pwd) in entries) {
                when (val result = authManager.registerCredential(type, pwd)) {
                    CredentialRegistrationResult.Success -> Unit
                    is CredentialRegistrationResult.InvalidPinFormat -> {
                        _uiState.value = _uiState.value.copy(
                            isBusy = false,
                            errorMessage = "PIN must be exactly ${result.requiredDigits} digits (0-9)."
                        )
                        return@launch
                    }
                    is CredentialRegistrationResult.PasswordTooShort -> {
                        _uiState.value = _uiState.value.copy(
                            isBusy = false,
                            errorMessage = "PIN too short (minimum ${result.minLength} digits)."
                        )
                        return@launch
                    }
                    CredentialRegistrationResult.DuplicatePasswordNotAllowed -> {
                        _uiState.value = _uiState.value.copy(
                            isBusy = false,
                            errorMessage = "PINs must not be reused across roles."
                        )
                        return@launch
                    }
                    CredentialRegistrationResult.WipeInProgress -> {
                        _uiState.value = _uiState.value.copy(isBusy = false, isWipePending = true)
                        _navigationEvents.tryEmit(AuthNavigationEvent.ToEmergencyWipe)
                        return@launch
                    }
                    CredentialRegistrationResult.CurrentPasswordMismatch -> Unit
                }
            }

            _uiState.value = _uiState.value.copy(isBusy = false, errorMessage = null)
            _navigationEvents.tryEmit(AuthNavigationEvent.ToDecoyGame)
        }
    }

    fun submitNumpadPin(pin: CharArray) {
        if (pin.size != AuthManager.PIN_LENGTH) {
            _uiState.value = _uiState.value.copy(errorMessage = "Enter a 4-digit PIN.")
            return
        }
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isBusy = true, errorMessage = null)
            when (val result = authManager.authenticatePinEntry(pin)) {
                is AuthResult.LaunchAuthenticated -> {
                    _uiState.value = _uiState.value.copy(isBusy = false, throttleSecondsRemaining = 0L)
                    when (result.route) {
                        LaunchRoute.BROWSER -> {
                            browserSessionManager.startPrivateSession()
                            _navigationEvents.tryEmit(AuthNavigationEvent.ToBrowser)
                        }
                        LaunchRoute.GAME -> {
                            _navigationEvents.tryEmit(AuthNavigationEvent.ToDecoyGame)
                        }
                        LaunchRoute.WIPE_REQUESTED -> {
                            _navigationEvents.tryEmit(AuthNavigationEvent.ToEmergencyWipe)
                        }
                    }
                }
                is AuthResult.VaultUnlocked -> {
                    _uiState.value = _uiState.value.copy(isBusy = false, throttleSecondsRemaining = 0L)
                    _navigationEvents.tryEmit(AuthNavigationEvent.ToVaultHome)
                }
                AuthResult.InvalidCredentials -> {
                    _uiState.value = _uiState.value.copy(
                        isBusy = false,
                        errorMessage = "Incorrect PIN."
                    )
                }
                is AuthResult.Throttled -> {
                    _uiState.value = _uiState.value.copy(
                        isBusy = false,
                        throttleSecondsRemaining = result.remainingSeconds,
                        errorMessage = "Too many attempts. Try again in ${result.remainingSeconds}s."
                    )
                    startThrottleCountdown(result.remainingSeconds)
                }
                AuthResult.WipeInProgress -> {
                    _uiState.value = _uiState.value.copy(isBusy = false, isWipePending = true)
                    _navigationEvents.tryEmit(AuthNavigationEvent.ToEmergencyWipe)
                }
            }
        }
    }

    fun submitLaunchPassword(password: CharArray) {
        if (password.isEmpty()) {
            _uiState.value = _uiState.value.copy(errorMessage = "Enter a password.")
            return
        }
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isBusy = true, errorMessage = null)
            when (val result = authManager.authenticateLaunch(password)) {
                is AuthResult.LaunchAuthenticated -> {
                    _uiState.value = _uiState.value.copy(isBusy = false, throttleSecondsRemaining = 0L)
                    when (result.route) {
                        LaunchRoute.BROWSER -> {
                            browserSessionManager.startPrivateSession()
                            _navigationEvents.tryEmit(AuthNavigationEvent.ToBrowser)
                        }
                        LaunchRoute.GAME -> {
                            _navigationEvents.tryEmit(AuthNavigationEvent.ToDecoyGame)
                        }
                        LaunchRoute.WIPE_REQUESTED -> {
                            _navigationEvents.tryEmit(AuthNavigationEvent.ToEmergencyWipe)
                        }
                    }
                }
                AuthResult.InvalidCredentials -> {
                    // Generic message: never hints which credential exists
                    _uiState.value = _uiState.value.copy(
                        isBusy = false,
                        errorMessage = "Authentication failed."
                    )
                }
                is AuthResult.Throttled -> {
                    _uiState.value = _uiState.value.copy(
                        isBusy = false,
                        throttleSecondsRemaining = result.remainingSeconds,
                        errorMessage = "Too many attempts. Try again in ${result.remainingSeconds}s."
                    )
                    startThrottleCountdown(result.remainingSeconds)
                }
                AuthResult.WipeInProgress -> {
                    _uiState.value = _uiState.value.copy(isBusy = false, isWipePending = true)
                    _navigationEvents.tryEmit(AuthNavigationEvent.ToEmergencyWipe)
                }
                is AuthResult.VaultUnlocked -> Unit
            }
        }
    }

    fun clearError() {
        _uiState.value = _uiState.value.copy(errorMessage = null)
    }

    private fun startThrottleCountdown(initialSeconds: Long) {
        viewModelScope.launch {
            var remaining = initialSeconds
            while (remaining > 0L) {
                delay(1000L)
                remaining -= 1L
                _uiState.value = _uiState.value.copy(
                    throttleSecondsRemaining = remaining,
                    errorMessage = if (remaining > 0L) {
                        "Too many attempts. Try again in ${remaining}s."
                    } else null
                )
            }
        }
    }
}
