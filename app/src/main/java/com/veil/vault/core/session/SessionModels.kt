package com.veil.vault.core.session

import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

enum class LaunchRoute {
    BROWSER,
    GAME,
    WIPE_REQUESTED
}

/**
 * Short-lived capability representing an authenticated launch-level session
 * (Browser, Decoy Game, or Wipe Request). Never grants Vault access.
 */
class AppSessionToken(
    val tokenId: String = UUID.randomUUID().toString(),
    val route: LaunchRoute,
    val issuedAtEpochMs: Long
) {
    private val revoked = AtomicBoolean(false)

    val isValid: Boolean
        get() = !revoked.get()

    fun revoke() {
        revoked.set(true)
    }
}

sealed class AppSessionState {
    data object Unauthenticated : AppSessionState()
    data class Authenticated(val token: AppSessionToken) : AppSessionState()
}

/**
 * Authorization capability required by every Vault data operation.
 * A boolean flag alone is never treated as the authorization boundary.
 */
class VaultAccessCapability(
    val capabilityId: String = UUID.randomUUID().toString(),
    val issuedAtElapsedMs: Long
) {
    private val revoked = AtomicBoolean(false)

    val isRevoked: Boolean
        get() = revoked.get()

    internal fun revoke() {
        revoked.set(true)
    }
}

sealed class VaultSessionState {
    data object Locked : VaultSessionState()
    data class Unlocked(
        val capability: VaultAccessCapability,
        val lastActivityElapsedMs: Long,
        val timeoutMs: Long
    ) : VaultSessionState()
}

class VaultLockedException(message: String = "Vault session is locked or expired.") :
    SecurityException(message)
