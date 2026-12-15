package com.veil.vault.core.decoy

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

data class DecoyGameState(
    val grid: List<Int> = List(16) { 0 },
    val score: Int = 0,
    val bestScore: Int = 0,
    val moves: Int = 0,
    val hapticsEnabled: Boolean = true,
    val isGameOver: Boolean = false
)

enum class MoveDirection {
    UP, DOWN, LEFT, RIGHT
}

/**
 * Standalone, isolated 4x4 geometric number-merge mini-game for the GAME launch path.
 * Has zero access to Vault keys, encrypted storage, Browser sessions, or VPN state.
 */
@Singleton
class DecoyGameEngine @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val prefs by lazy {
        context.getSharedPreferences(GAME_PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val _state = MutableStateFlow(DecoyGameState())
    val state: StateFlow<DecoyGameState> = _state.asStateFlow()

    init {
        startNewGame()
    }

    fun startNewGame() {
        val best = prefs.getInt(KEY_BEST_SCORE, 0)
        val grid = MutableList(16) { 0 }
        spawnTile(grid)
        spawnTile(grid)
        _state.value = DecoyGameState(
            grid = grid,
            score = 0,
            bestScore = best,
            moves = 0,
            hapticsEnabled = _state.value.hapticsEnabled,
            isGameOver = false
        )
    }

    fun toggleHaptics() {
        _state.value = _state.value.copy(hapticsEnabled = !_state.value.hapticsEnabled)
    }

    fun move(direction: MoveDirection): Boolean {
        val current = _state.value
        if (current.isGameOver) return false

        val working = current.grid.toMutableList()
        var gained = 0
        var moved = false

        for (i in 0 until 4) {
            val indices = when (direction) {
                MoveDirection.LEFT -> listOf(i * 4, i * 4 + 1, i * 4 + 2, i * 4 + 3)
                MoveDirection.RIGHT -> listOf(i * 4 + 3, i * 4 + 2, i * 4 + 1, i * 4)
                MoveDirection.UP -> listOf(i, i + 4, i + 8, i + 12)
                MoveDirection.DOWN -> listOf(i + 12, i + 8, i + 4, i)
            }
            val originalLine = indices.map { working[it] }
            val (mergedLine, lineScore) = mergeLine(originalLine)
            if (mergedLine != originalLine) {
                moved = true
            }
            gained += lineScore
            indices.forEachIndexed { pos, idx -> working[idx] = mergedLine[pos] }
        }

        if (!moved) return false

        spawnTile(working)
        val newScore = current.score + gained
        val newBest = maxOf(current.bestScore, newScore)
        if (newBest > current.bestScore) {
            prefs.edit().putInt(KEY_BEST_SCORE, newBest).apply()
        }
        val gameOver = !canMove(working)
        _state.value = current.copy(
            grid = working,
            score = newScore,
            bestScore = newBest,
            moves = current.moves + 1,
            isGameOver = gameOver
        )
        return true
    }

    fun wipeGameData() {
        prefs.edit().clear().commit()
        startNewGame()
    }

    private fun mergeLine(line: List<Int>): Pair<List<Int>, Int> {
        val nonZero = line.filter { it != 0 }.toMutableList()
        val result = mutableListOf<Int>()
        var scoreGain = 0
        var i = 0
        while (i < nonZero.size) {
            if (i + 1 < nonZero.size && nonZero[i] == nonZero[i + 1]) {
                val merged = nonZero[i] * 2
                result.add(merged)
                scoreGain += merged
                i += 2
            } else {
                result.add(nonZero[i])
                i += 1
            }
        }
        while (result.size < 4) result.add(0)
        return result to scoreGain
    }

    private fun spawnTile(grid: MutableList<Int>) {
        val emptyIndices = grid.indices.filter { grid[it] == 0 }
        if (emptyIndices.isEmpty()) return
        val pick = emptyIndices[Random.nextInt(emptyIndices.size)]
        grid[pick] = if (Random.nextFloat() < 0.9f) 2 else 4
    }

    private fun canMove(grid: List<Int>): Boolean {
        if (grid.any { it == 0 }) return true
        for (r in 0 until 4) {
            for (c in 0 until 4) {
                val v = grid[r * 4 + c]
                if (c + 1 < 4 && grid[r * 4 + c + 1] == v) return true
                if (r + 1 < 4 && grid[(r + 1) * 4 + c] == v) return true
            }
        }
        return false
    }

    companion object {
        private const val GAME_PREFS_NAME = "veil_decoy_game_prefs"
        private const val KEY_BEST_SCORE = "best_score"
    }
}
