package com.veil.vault.feature.vault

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
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import com.veil.vault.ui.components.SecurityNoticeCard
import com.veil.vault.ui.components.VeilContextualProgress
import com.veil.vault.ui.components.VeilPinPad
import com.veil.vault.ui.components.VeilTopBar

@Composable
fun VaultUnlockScreen(
    viewModel: VaultViewModel,
    onBack: () -> Unit,
    onVaultUnlocked: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var pinDigits by remember { mutableStateOf("") }
    var errorShakeCount by remember { mutableIntStateOf(0) }

    LaunchedEffect(uiState.isUnlocked) {
        if (uiState.isUnlocked) {
            pinDigits = ""
            onVaultUnlocked()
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
            VeilTopBar(
                title = "Private Vault",
                subtitle = "Enter 4-digit Vault PIN",
                onBack = onBack
            )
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
                imageVector = Icons.Default.EnhancedEncryption,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Unlock Encrypted Vault",
                style = MaterialTheme.typography.titleLarge
            )
            Spacer(modifier = Modifier.height(12.dp))
            SecurityNoticeCard(
                title = "Isolated Key Hierarchy",
                body = "Your Vault Master Key is separately wrapped with your Vault PIN. " +
                    "Browser or Game PINs never grant Vault access."
            )
            Spacer(modifier = Modifier.height(20.dp))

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
                            viewModel.unlockVault(updated.toCharArray())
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

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
                contentAlignment = Alignment.Center
            ) {
                when {
                    uiState.isBusy -> VeilContextualProgress(
                        label = "Unlocking Vault key hierarchy...",
                        modifier = Modifier.padding(horizontal = 24.dp)
                    )
                    !uiState.errorMessage.isNullOrBlank() -> Text(
                        text = uiState.errorMessage.orEmpty(),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
    }
}
