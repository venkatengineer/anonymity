package com.veil.vault.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.veil.vault.ui.components.SecurityNoticeCard
import com.veil.vault.ui.components.VeilPasswordField
import com.veil.vault.ui.components.VeilTopBar

@Composable
fun SecuritySettingsScreen(
    viewModel: SecuritySettingsViewModel,
    onBack: () -> Unit,
    onOpenVpn: () -> Unit,
    onOpenNetworkSecurity: () -> Unit,
    onOpenApprovedDevices: () -> Unit,
    onOpenMotionLock: () -> Unit,
    onOpenEmergencyWipe: () -> Unit
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val backing by viewModel.hardwareBacking.collectAsStateWithLifecycle()
    val feedback by viewModel.feedbackMessage.collectAsStateWithLifecycle()
    var showRotateDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            VeilTopBar(
                title = "Privacy & Security Settings",
                subtitle = "Keystore: ${backing.name}",
                onBack = onBack
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("Vault Auto-Lock Timeout", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(30L, 120L, 300L, 600L).forEach { sec ->
                    FilterChip(
                        selected = settings.autoLockTimeoutSeconds == sec,
                        onClick = { viewModel.setAutoLockTimeout(sec) },
                        label = { Text("${sec}s") }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Lock Vault on Background", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Immediately zeroizes Vault Master Key when app enters background",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = settings.vaultLockOnBackground,
                    onCheckedChange = { viewModel.setLockOnBackground(it) }
                )
            }

            Text("Authentication Throttling", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(3 to 15L, 5 to 15L, 5 to 30L).forEach { (attempts, delaySec) ->
                    FilterChip(
                        selected = settings.maxFailedAttempts == attempts && settings.baseLockoutSeconds == delaySec,
                        onClick = { viewModel.setThrottlingPolicy(attempts, delaySec) },
                        label = { Text("${attempts}x / ${delaySec}s") }
                    )
                }
            }

            SecurityNoticeCard(
                title = "Biometric Unlock Disabled by Default",
                body = "Biometric unlock (${if (settings.biometricUnlockEnabled) "Enabled" else "Disabled"}) " +
                    "remains disabled to ensure Vault Master Key decryption always depends on your independent Vault password."
            )

            OutlinedButton(onClick = { showRotateDialog = true }, modifier = Modifier.fillMaxWidth()) {
                Text("Rotate Vault Password (Re-wrap VMK)")
            }

            if (!feedback.isNullOrBlank()) {
                Text(
                    text = feedback.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Text("Protection Modules", style = MaterialTheme.typography.titleMedium)
            OutlinedButton(onClick = onOpenMotionLock, modifier = Modifier.fillMaxWidth()) {
                Text("Motion-Triggered Emergency Lock")
            }
            OutlinedButton(onClick = onOpenVpn, modifier = Modifier.fillMaxWidth()) {
                Text("WireGuard VPN & DNS Protection")
            }
            OutlinedButton(onClick = onOpenNetworkSecurity, modifier = Modifier.fillMaxWidth()) {
                Text("Wi-Fi & Bluetooth Security")
            }
            OutlinedButton(onClick = onOpenApprovedDevices, modifier = Modifier.fillMaxWidth()) {
                Text("Approved Device Registry")
            }

            Button(
                onClick = onOpenEmergencyWipe,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Emergency Application-Data Wipe")
            }
        }
    }

    if (showRotateDialog) {
        var curPwd by remember { mutableStateOf("") }
        var newPwd by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showRotateDialog = false },
            title = { Text("Rotate Vault Password") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    VeilPasswordField(
                        value = curPwd,
                        onValueChange = { curPwd = it },
                        label = "Current Vault Password"
                    )
                    VeilPasswordField(
                        value = newPwd,
                        onValueChange = { newPwd = it },
                        label = "New Vault Password"
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val c = curPwd.toCharArray()
                    val n = newPwd.toCharArray()
                    curPwd = ""
                    newPwd = ""
                    showRotateDialog = false
                    viewModel.rotateVaultPassword(c, n)
                }) {
                    Text("Rotate")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRotateDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}
