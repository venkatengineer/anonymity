package com.veil.vault.core.session

import com.veil.vault.core.security.SecurityAuditLogger
import com.veil.vault.core.wipe.WipeStateStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Authoritative application lifecycle & security state machine.
 * Navigation UI must project this state rather than relying on scattered Booleans.
 */
enum class VeilAppState {
    FIRST_RUN_SETUP,
    DECOY_GAME,
    AUTHENTICATION,
    PRIVATE_BROWSER,
    VAULT_LOCKED,
    VAULT_UNLOCKED,
    WIPE_PENDING,
    POST_WIPE_GALLERY
}

@Singleton
class VeilAppStateController @Inject constructor(
    private val sessionManager: SessionManager,
    private val wipeStateStore: WipeStateStore
) {
    private val lock = Any()

    private val _appState = MutableStateFlow(computeInitialState(isSetupComplete = false))
    val appState: StateFlow<VeilAppState> = _appState.asStateFlow()

    fun resolveInitialState(isSetupComplete: Boolean): VeilAppState {
        val initial = computeInitialState(isSetupComplete)
        synchronized(lock) {
            _appState.value = initial
        }
        return initial
    }

    private fun computeInitialState(isSetupComplete: Boolean): VeilAppState {
        return when {
            wipeStateStore.isWipePending() -> VeilAppState.WIPE_PENDING
            wipeStateStore.isPostWipeGalleryActive() -> VeilAppState.POST_WIPE_GALLERY
            !isSetupComplete -> VeilAppState.FIRST_RUN_SETUP
            else -> VeilAppState.DECOY_GAME
        }
    }

    fun onSetupCompleted(): Boolean = synchronized(lock) {
        val current = _appState.value
        if (current != VeilAppState.FIRST_RUN_SETUP && current != VeilAppState.POST_WIPE_GALLERY) {
            return@synchronized false
        }
        _appState.value = VeilAppState.DECOY_GAME
        true
    }

    fun onDecoyTripleTap(): Boolean = synchronized(lock) {
        if (_appState.value != VeilAppState.DECOY_GAME) return@synchronized false
        _appState.value = VeilAppState.AUTHENTICATION
        true
    }

    fun onCancelAuthentication(): Boolean = synchronized(lock) {
        if (_appState.value != VeilAppState.AUTHENTICATION) return@synchronized false
        _appState.value = VeilAppState.DECOY_GAME
        true
    }

    fun onGameAuthenticated(token: AppSessionToken): Boolean = synchronized(lock) {
        if (!token.isValid || token.route != LaunchRoute.GAME) return@synchronized false
        if (_appState.value == VeilAppState.WIPE_PENDING || _appState.value == VeilAppState.POST_WIPE_GALLERY) {
            return@synchronized false
        }
        // Game credential NEVER unlocks Vault
        sessionManager.lockVault("game_route_entered")
        _appState.value = VeilAppState.DECOY_GAME
        true
    }

    fun onBrowserAuthenticated(token: AppSessionToken): Boolean = synchronized(lock) {
        if (!token.isValid || token.route != LaunchRoute.BROWSER) return@synchronized false
        if (_appState.value == VeilAppState.WIPE_PENDING || _appState.value == VeilAppState.POST_WIPE_GALLERY) {
            return@synchronized false
        }
        // Browser credential NEVER unlocks Vault
        sessionManager.lockVault("browser_route_entered")
        _appState.value = VeilAppState.PRIVATE_BROWSER
        true
    }

    fun onRequestVaultUnlockFromBrowser(): Boolean = synchronized(lock) {
        if (_appState.value != VeilAppState.PRIVATE_BROWSER) return@synchronized false
        if (!sessionManager.isAppSessionValid(LaunchRoute.BROWSER)) return@synchronized false
        _appState.value = VeilAppState.VAULT_LOCKED
        true
    }

    fun onReturnToBrowserFromVaultLocked(): Boolean = synchronized(lock) {
        if (_appState.value != VeilAppState.VAULT_LOCKED) return@synchronized false
        if (!sessionManager.isAppSessionValid(LaunchRoute.BROWSER)) {
            _appState.value = VeilAppState.DECOY_GAME
            return@synchronized false
        }
        _appState.value = VeilAppState.PRIVATE_BROWSER
        true
    }

    fun onVaultUnlocked(capability: VaultAccessCapability): Boolean = synchronized(lock) {
        if (capability.isRevoked || sessionManager.currentVaultCapabilityOrNull()?.capabilityId != capability.capabilityId) {
            return@synchronized false
        }
        if (_appState.value == VeilAppState.WIPE_PENDING || _appState.value == VeilAppState.POST_WIPE_GALLERY) {
            sessionManager.lockVault("blocked_by_wipe_state")
            return@synchronized false
        }
        _appState.value = VeilAppState.VAULT_UNLOCKED
        true
    }

    fun onVaultLocked(reason: String = "vault_locked"): Boolean = synchronized(lock) {
        sessionManager.lockVault(reason)
        if (_appState.value == VeilAppState.VAULT_UNLOCKED || _appState.value == VeilAppState.VAULT_LOCKED) {
            _appState.value = VeilAppState.DECOY_GAME
            return@synchronized true
        }
        false
    }

    /**
     * Handles pressing Android Back on Vault Home: immediately locks Vault keys/capability
     * and returns to Private Browser if an active Browser session exists, otherwise Decoy Game.
     */
    fun onBackFromVaultUnlocked(): VeilAppState = synchronized(lock) {
        sessionManager.lockVault("vault_back_navigation")
        if (_appState.value == VeilAppState.VAULT_UNLOCKED) {
            val next = if (sessionManager.isAppSessionValid(LaunchRoute.BROWSER)) {
                VeilAppState.PRIVATE_BROWSER
            } else {
                VeilAppState.DECOY_GAME
            }
            _appState.value = next
            return@synchronized next
        }
        _appState.value
    }

    fun onReturnToDecoyFromBrowser(): Boolean = synchronized(lock) {
        sessionManager.lockAllSessions("browser_back_to_decoy")
        if (_appState.value == VeilAppState.PRIVATE_BROWSER || _appState.value == VeilAppState.VAULT_LOCKED) {
            _appState.value = VeilAppState.DECOY_GAME
            return@synchronized true
        }
        false
    }

    fun onBrowserSessionEnded(): Boolean = synchronized(lock) {
        sessionManager.lockAllSessions("browser_session_ended")
        if (_appState.value == VeilAppState.PRIVATE_BROWSER || _appState.value == VeilAppState.VAULT_LOCKED) {
            _appState.value = VeilAppState.DECOY_GAME
            return@synchronized true
        }
        false
    }

    /**
     * Enforces return to the Decoy Game cover whenever the user leaves VEIL,
     * locking Vault keys and invalidating active private UI sessions.
     */
    fun onAppBackgrounded(): VeilAppState = synchronized(lock) {
        sessionManager.lockAllSessions("app_backgrounded")
        val current = _appState.value
        val next = when (current) {
            VeilAppState.FIRST_RUN_SETUP,
            VeilAppState.WIPE_PENDING,
            VeilAppState.POST_WIPE_GALLERY -> current
            VeilAppState.DECOY_GAME,
            VeilAppState.AUTHENTICATION,
            VeilAppState.PRIVATE_BROWSER,
            VeilAppState.VAULT_LOCKED,
            VeilAppState.VAULT_UNLOCKED -> VeilAppState.DECOY_GAME
        }
        _appState.value = next
        SecurityAuditLogger.event("StateController", "Background transition $current -> $next")
        next
    }

    fun onEmergencyMotionLock(): VeilAppState = synchronized(lock) {
        sessionManager.lockAllSessions("emergency_motion_lock")
        val current = _appState.value
        val next = when (current) {
            VeilAppState.FIRST_RUN_SETUP,
            VeilAppState.WIPE_PENDING,
            VeilAppState.POST_WIPE_GALLERY -> current
            else -> VeilAppState.DECOY_GAME
        }
        _appState.value = next
        SecurityAuditLogger.warn("StateController", "Emergency motion lock $current -> $next")
        next
    }

    fun onWipeTriggered(): Boolean = synchronized(lock) {
        sessionManager.lockAllSessions("wipe_triggered")
        _appState.value = VeilAppState.WIPE_PENDING
        true
    }

    fun onWipeVerifiedClean(): Boolean = synchronized(lock) {
        if (!wipeStateStore.isPostWipeGalleryActive()) {
            return@synchronized false
        }
        sessionManager.lockAllSessions("wipe_verified_clean")
        _appState.value = VeilAppState.POST_WIPE_GALLERY
        true
    }

    fun onResetFromPostWipeToFirstRun(): Boolean = synchronized(lock) {
        if (_appState.value != VeilAppState.POST_WIPE_GALLERY) return@synchronized false
        wipeStateStore.clearMarker()
        sessionManager.lockAllSessions("post_wipe_reset")
        _appState.value = VeilAppState.FIRST_RUN_SETUP
        true
    }
}
