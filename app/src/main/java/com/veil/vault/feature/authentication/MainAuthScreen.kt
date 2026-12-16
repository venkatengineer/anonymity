package com.veil.vault.feature.authentication

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.veil.vault.ui.components.VeilContextualProgress
import com.veil.vault.ui.components.VeilPinPad
import com.veil.vault.ui.components.VeilTopBar

@Composable
fun MainAuthScreen(
    viewModel: AuthViewModel,
    onAuthenticatedBrowser: () -> Unit = {},
    onAuthenticatedGame: () -> Unit = {},
    onAuthenticatedVault: () -> Unit = {},
    onAuthenticatedWipe: () -> Unit = {},
    onPostWipeGallery: () -> Unit = {},
    onBackToGame: (() -> Unit)? = null
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var pinDigits by remember { mutableStateOf("") }
    var errorShakeCount by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        viewModel.navigationEvents.collect { event ->
            pinDigits = ""
            when (event) {
                AuthNavigationEvent.ToBrowser -> onAuthenticatedBrowser()
                AuthNavigationEvent.ToDecoyGame -> onAuthenticatedGame()
                AuthNavigationEvent.ToVaultHome -> onAuthenticatedVault()
                AuthNavigationEvent.ToEmergencyWipe -> onAuthenticatedWipe()
                AuthNavigationEvent.ToPostWipeGallery -> onPostWipeGallery()
                AuthNavigationEvent.ToMainAuth -> Unit
            }
        }
    }

    LaunchedEffect(uiState.errorMessage, uiState.isBusy) {
        if (!uiState.isBusy && !uiState.errorMessage.isNullOrBlank()) {
            pinDigits = ""
            errorShakeCount++
        }
    }

    val inputEnabled = !uiState.isBusy && uiState.throttleSecondsRemaining == 0L

    Scaffold(
        topBar = {
            if (onBackToGame != null) {
                VeilTopBar(
                    title = "Enter PIN",
                    subtitle = "4-digit access code",
                    onBack = onBackToGame
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Default.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "PROJECT VEIL",
                style = MaterialTheme.typography.headlineMedium
            )
            Text(
                text = "Your privacy. Your control.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(24.dp))

            VeilPinPad(
                pinLength = 4,
                enteredCount = pinDigits.length,
                enabled = inputEnabled,
                errorShakeKey = errorShakeCount,
                onDigit = { digit ->
                    if (pinDigits.length < 4 && inputEnabled) {
                        viewModel.clearError()
                        val updated = pinDigits + digit
                        pinDigits = updated
                        if (updated.length == 4) {
                            viewModel.submitNumpadPin(updated.toCharArray())
                        }
                    }
                },
                onBackspace = {
                    if (pinDigits.isNotEmpty() && inputEnabled) {
                        pinDigits = pinDigits.dropLast(1)
                    }
                },
                onClear = {
                    if (inputEnabled) {
                        pinDigits = ""
                        viewModel.clearError()
                    }
                }
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Fixed-height verification / error slot prevents layout shift on keypad taps
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
                contentAlignment = Alignment.Center
            ) {
                when {
                    uiState.isBusy -> VeilContextualProgress(
                        label = "Verifying PIN...",
                        modifier = Modifier.padding(horizontal = 24.dp)
                    )
                    !uiState.errorMessage.isNullOrBlank() -> Text(
                        text = uiState.errorMessage.orEmpty(),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            if (onBackToGame != null) {
                Spacer(modifier = Modifier.height(12.dp))
                TextButton(onClick = {
                    pinDigits = ""
                    onBackToGame()
                }) {
                    Text("Return to Game")
                }
            }
        }
    }
}
