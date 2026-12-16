package com.veil.vault.feature.authentication

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.veil.vault.ui.components.SecurityNoticeCard
import com.veil.vault.ui.components.VeilContextualProgress
import com.veil.vault.ui.components.VeilPinField
import com.veil.vault.ui.components.VeilTopBar

@Composable
fun CredentialSetupScreen(
    viewModel: AuthViewModel,
    onBack: (() -> Unit)?,
    onSetupComplete: () -> Unit,
    onEmergencyWipe: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var browserPin by remember { mutableStateOf("") }
    var gamePin by remember { mutableStateOf("") }
    var wipePin by remember { mutableStateOf("") }
    var vaultPin by remember { mutableStateOf("") }
    var vaultConfirm by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        viewModel.navigationEvents.collect { event ->
            when (event) {
                AuthNavigationEvent.ToDecoyGame,
                AuthNavigationEvent.ToMainAuth -> {
                    browserPin = ""
                    gamePin = ""
                    wipePin = ""
                    vaultPin = ""
                    vaultConfirm = ""
                    onSetupComplete()
                }
                AuthNavigationEvent.ToEmergencyWipe -> onEmergencyWipe()
                else -> Unit
            }
        }
    }

    Scaffold(
        topBar = {
            VeilTopBar(
                title = "Create 4-Digit PINs",
                subtitle = "Four distinct numeric PINs (0-9)",
                onBack = onBack
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SecurityNoticeCard(
                title = "Decoy Launch & Numpad Routing",
                body = "After setup, opening the app launches the Decoy Game directly with no password prompt. " +
                    "Tap the puzzle icon in the game's top bar 3 times to open the numeric PIN pad for Vault, Browser, or Full Delete (Wipe)."
            )

            VeilPinField(
                value = browserPin,
                onValueChange = { browserPin = it; localError = null; viewModel.clearError() },
                label = "Browser 4-Digit PIN",
                enabled = !uiState.isBusy,
                imeAction = ImeAction.Next
            )

            VeilPinField(
                value = gamePin,
                onValueChange = { gamePin = it; localError = null; viewModel.clearError() },
                label = "Decoy Game 4-Digit PIN",
                enabled = !uiState.isBusy,
                imeAction = ImeAction.Next
            )

            VeilPinField(
                value = wipePin,
                onValueChange = { wipePin = it; localError = null; viewModel.clearError() },
                label = "Emergency Wipe (Full Delete) 4-Digit PIN",
                enabled = !uiState.isBusy,
                imeAction = ImeAction.Next
            )

            VeilPinField(
                value = vaultPin,
                onValueChange = { vaultPin = it; localError = null; viewModel.clearError() },
                label = "Private Vault 4-Digit PIN",
                enabled = !uiState.isBusy,
                imeAction = ImeAction.Next
            )

            VeilPinField(
                value = vaultConfirm,
                onValueChange = { vaultConfirm = it; localError = null; viewModel.clearError() },
                label = "Confirm Private Vault 4-Digit PIN",
                enabled = !uiState.isBusy,
                imeAction = ImeAction.Done
            )

            val displayedError = localError ?: uiState.errorMessage
            if (!displayedError.isNullOrBlank()) {
                Text(
                    text = displayedError,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            if (uiState.isBusy) {
                VeilContextualProgress(label = "Deriving Argon2id verifiers & wrapping root keys...")
            }

            Button(
                onClick = {
                    if (vaultPin != vaultConfirm) {
                        localError = "Vault PIN confirmation does not match."
                        return@Button
                    }
                    val bArr = browserPin.toCharArray()
                    val gArr = gamePin.toCharArray()
                    val wArr = wipePin.toCharArray()
                    val vArr = vaultPin.toCharArray()
                    viewModel.registerAllCredentials(bArr, gArr, wArr, vArr)
                },
                enabled = !uiState.isBusy,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (uiState.isBusy) "Securing Credentials..." else "Derive Keys & Complete Setup")
            }
        }
    }
}
