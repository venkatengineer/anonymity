package com.veil.vault.feature.decoy

import androidx.lifecycle.ViewModel
import com.veil.vault.core.decoy.DecoyGameEngine
import com.veil.vault.core.decoy.DecoyGameState
import com.veil.vault.core.decoy.MoveDirection
import com.veil.vault.core.session.SessionManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/**
 * Isolated ViewModel for the Decoy Mini-Game.
 * Deliberately has zero dependencies on VaultRepository, AuthManager, Browser, or VPN.
 */
@HiltViewModel
class DecoyGameViewModel @Inject constructor(
    private val gameEngine: DecoyGameEngine,
    private val sessionManager: SessionManager
) : ViewModel() {

    val state: StateFlow<DecoyGameState> = gameEngine.state

    fun move(direction: MoveDirection): Boolean = gameEngine.move(direction)
    fun newGame() = gameEngine.startNewGame()
    fun toggleHaptics() = gameEngine.toggleHaptics()

    fun exitGame(onExit: () -> Unit) {
        sessionManager.lockAllSessions("decoy_game_exit")
        onExit()
    }
}
