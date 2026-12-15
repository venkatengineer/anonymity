package com.veil.vault.core.authentication

import com.veil.vault.core.database.entities.CredentialType
import com.veil.vault.core.session.AppSessionToken
import com.veil.vault.core.session.LaunchRoute
import com.veil.vault.core.session.VaultAccessCapability

sealed class AuthResult {
    data class LaunchAuthenticated(
        val route: LaunchRoute,
        val token: AppSessionToken
    ) : AuthResult()

    data class VaultUnlocked(
        val capability: VaultAccessCapability
    ) : AuthResult()

    data object InvalidCredentials : AuthResult()
    data class Throttled(val remainingSeconds: Long) : AuthResult()
    data object WipeInProgress : AuthResult()
}

sealed class CredentialRegistrationResult {
    data object Success : CredentialRegistrationResult()
    data class PasswordTooShort(val minLength: Int) : CredentialRegistrationResult()
    data class InvalidPinFormat(val requiredDigits: Int = 4) : CredentialRegistrationResult()
    data object DuplicatePasswordNotAllowed : CredentialRegistrationResult()
    data object CurrentPasswordMismatch : CredentialRegistrationResult()
    data object WipeInProgress : CredentialRegistrationResult()
}

data class CredentialSetupStatus(
    val isSetupComplete: Boolean,
    val registeredTypes: Set<CredentialType>
)
