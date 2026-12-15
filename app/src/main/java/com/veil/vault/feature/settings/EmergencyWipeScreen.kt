package com.veil.vault.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.veil.vault.domain.repository.WipeStatus
import com.veil.vault.ui.components.SecurityNoticeCard
import com.veil.vault.ui.components.VeilTopBar

@Composable
fun EmergencyWipeScreen(
    viewModel: SecuritySettingsViewModel,
    autoTriggeredByWipeCredential: Boolean,
    onBack: (() -> Unit)?,
    onResetToInitialSetup: () -> Unit
) {
    val status by viewModel.wipeStatus.collectAsStateWithLifecycle()

    LaunchedEffect(autoTriggeredByWipeCredential) {
        if (autoTriggeredByWipeCredential) {
            viewModel.executeEmergencyWipe()
        } else {
            viewModel.resumeWipeIfPending()
        }
    }

    Scaffold(
        topBar = {
            VeilTopBar(
                title = "Emergency Data Wipe",
                subtitle = "Cryptographic Erasure & Cleanup",
                onBack = if (status is WipeStatus.Idle) onBack else null
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            SecurityNoticeCard(
                title = "Destructive Wipe Scope & Limitations",
                body = "Emergency Wipe destroys VEIL's AndroidKeyStore root keys, Vault Master Key, " +
                    "SQLCipher database, encrypted notes/photos, browser cookies/caches, game data, " +
                    "VPN configs, approved devices, and preferences.\n\n" +
                    "Limitation: VEIL cannot erase the entire Android OS, physical flash wear-leveling blocks, " +
                    "or files you previously exported outside VEIL.",
                isAlert = true
            )

            when (val s = status) {
                WipeStatus.Idle -> {
                    Text(
                        text = "Confirm to permanently erase all VEIL-owned persistent data and reset to first-run setup.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Button(
                        onClick = { viewModel.executeEmergencyWipe() },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Execute Permanent Emergency Wipe")
                    }
                    if (onBack != null) {
                        OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
                            Text("Cancel")
                        }
                    }
                }
                is WipeStatus.InProgress -> {
                    CircularProgressIndicator()
                    Text(
                        text = "Wiping VEIL data (durable stage: ${s.stage.name})...",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                is WipeStatus.CompletedReset -> {
                    Text(
                        text = "All VEIL cryptographic keys and persistent data have been erased and verified clean.",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Button(
                        onClick = { viewModel.acknowledgeWipeReset(onResetToInitialSetup) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Continue to Fresh Setup")
                    }
                }
                is WipeStatus.FailedVerification -> {
                    Text(
                        text = "Cleanup incomplete (${s.remainingArtifacts.joinToString()}). Retry wipe immediately.",
                        color = MaterialTheme.colorScheme.error
                    )
                    Button(
                        onClick = { viewModel.executeEmergencyWipe() },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Retry Wipe Verification")
                    }
                }
            }
        }
    }
}
