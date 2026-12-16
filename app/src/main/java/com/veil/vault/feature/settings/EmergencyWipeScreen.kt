package com.veil.vault.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.veil.vault.domain.repository.WipeStatus
import com.veil.vault.ui.components.SecurityNoticeCard
import com.veil.vault.ui.components.VeilContextualProgress
import com.veil.vault.ui.components.VeilTopBar

@Composable
fun EmergencyWipeScreen(
    viewModel: SecuritySettingsViewModel,
    autoTriggeredByWipeCredential: Boolean,
    onBack: (() -> Unit)?
) {
    val status by viewModel.wipeStatus.collectAsStateWithLifecycle()

    LaunchedEffect(autoTriggeredByWipeCredential) {
        if (autoTriggeredByWipeCredential) {
            viewModel.executeEmergencyWipe()
        } else {
            viewModel.resumeWipeIfPending()
        }
    }

    // When invoked automatically via WIPE credential, show only a neutral spinner
    // while cleanup executes (never a "deleting secret vault" message) and wait
    // until WipeStatus.CompletedReset(verifiedClean=true) advances VeilAppStateController
    // to POST_WIPE_GALLERY.
    if (autoTriggeredByWipeCredential && status !is WipeStatus.FailedVerification) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator()
        }
        return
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
                        text = "Confirm to permanently erase all VEIL-owned persistent data.",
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
                    VeilContextualProgress(label = "Performing cryptographic erasure (${s.stage.name})...")
                }
                is WipeStatus.CompletedReset -> {
                    // VeilAppStateController immediately routes to PostWipeGalleryScreen
                    CircularProgressIndicator()
                }
                is WipeStatus.FailedVerification -> {
                    Text(
                        text = "Cleanup incomplete (${s.remainingArtifacts.joinToString()}). Retry immediately.",
                        color = MaterialTheme.colorScheme.error
                    )
                    Button(
                        onClick = { viewModel.executeEmergencyWipe() },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Retry Cleanup")
                    }
                }
            }
        }
    }
}
