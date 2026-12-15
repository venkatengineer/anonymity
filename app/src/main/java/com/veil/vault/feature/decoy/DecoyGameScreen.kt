package com.veil.vault.feature.decoy

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.veil.vault.core.decoy.MoveDirection
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DecoyGameScreen(
    viewModel: DecoyGameViewModel,
    onOpenSecretAuth: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val haptics = LocalHapticFeedback.current

    var iconTapCount by remember { mutableIntStateOf(0) }
    var lastIconTapMs by remember { mutableLongStateOf(0L) }

    fun triggerMove(dir: MoveDirection) {
        val moved = viewModel.move(dir)
        if (moved && state.hapticsEnabled) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    // Subtle puzzle icon above the game: tapping 3 times opens the numeric PIN pad
                    IconButton(onClick = {
                        val now = System.currentTimeMillis()
                        val nextCount = if (now - lastIconTapMs <= SECRET_TAP_WINDOW_MS) {
                            iconTapCount + 1
                        } else {
                            1
                        }
                        lastIconTapMs = now
                        if (nextCount >= 3) {
                            iconTapCount = 0
                            onOpenSecretAuth()
                        } else {
                            iconTapCount = nextCount
                        }
                    }) {
                        Icon(
                            imageVector = Icons.Default.Extension,
                            contentDescription = "Puzzle mode",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                },
                title = { Text("Prism Merge 2048") },
                actions = {
                    IconButton(onClick = { viewModel.toggleHaptics() }) {
                        Icon(
                            imageVector = Icons.Default.Vibration,
                            contentDescription = "Toggle haptics",
                            tint = if (state.hapticsEnabled) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    IconButton(onClick = { viewModel.newGame() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Restart")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ScoreCard("SCORE", state.score, Modifier.weight(1f))
                ScoreCard("BEST", state.bestScore, Modifier.weight(1f))
                ScoreCard("MOVES", state.moves, Modifier.weight(1f))
            }

            var dragX by remember { mutableFloatStateOf(0f) }
            var dragY by remember { mutableFloatStateOf(0f) }

            Box(
                modifier = Modifier
                    .widthIn(max = 360.dp)
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF1E293B))
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = {
                                dragX = 0f
                                dragY = 0f
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                dragX += dragAmount.x
                                dragY += dragAmount.y
                            },
                            onDragEnd = {
                                if (abs(dragX) > abs(dragY) && abs(dragX) > 40f) {
                                    triggerMove(if (dragX > 0) MoveDirection.RIGHT else MoveDirection.LEFT)
                                } else if (abs(dragY) > 40f) {
                                    triggerMove(if (dragY > 0) MoveDirection.DOWN else MoveDirection.UP)
                                }
                            }
                        )
                    }
                    .padding(10.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    for (r in 0 until 4) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            for (c in 0 until 4) {
                                val value = state.grid[r * 4 + c]
                                GameTile(value = value, modifier = Modifier.weight(1f).fillMaxSize())
                            }
                        }
                    }
                }
            }

            if (state.isGameOver) {
                Text(
                    text = "No moves remaining! Tap Restart to play again.",
                    color = MaterialTheme.colorScheme.tertiary,
                    style = MaterialTheme.typography.titleMedium
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(onClick = { triggerMove(MoveDirection.UP) }) { Text("Up") }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = { triggerMove(MoveDirection.LEFT) }) { Text("Left") }
                    OutlinedButton(onClick = { triggerMove(MoveDirection.DOWN) }) { Text("Down") }
                    OutlinedButton(onClick = { triggerMove(MoveDirection.RIGHT) }) { Text("Right") }
                }
            }

            Button(onClick = { viewModel.newGame() }, modifier = Modifier.fillMaxWidth()) {
                Text("New Puzzle")
            }
        }
    }
}

private const val SECRET_TAP_WINDOW_MS = 2_500L

@Composable
private fun ScoreCard(label: String, value: Int, modifier: Modifier = Modifier) {
    Card(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text(
                text = value.toString(),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun GameTile(value: Int, modifier: Modifier = Modifier) {
    val bgColor by animateColorAsState(
        targetValue = when (value) {
            0 -> Color(0xFF334155)
            2 -> Color(0xFF0F766E)
            4 -> Color(0xFF0D9488)
            8 -> Color(0xFF0284C7)
            16 -> Color(0xFF2563EB)
            32 -> Color(0xFF4F46E5)
            64 -> Color(0xFF7C3AED)
            128 -> Color(0xFF9333EA)
            256 -> Color(0xFFC026D3)
            512 -> Color(0xFFDB2777)
            1024 -> Color(0xFFE11D48)
            else -> Color(0xFFF59E0B)
        },
        label = "tileColor"
    )
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bgColor),
        contentAlignment = Alignment.Center
    ) {
        if (value > 0) {
            Text(
                text = value.toString(),
                color = Color.White,
                fontSize = if (value >= 1000) 18.sp else 22.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}
