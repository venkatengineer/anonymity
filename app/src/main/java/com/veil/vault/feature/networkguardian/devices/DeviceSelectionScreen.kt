package com.veil.vault.feature.networkguardian.devices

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
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import com.veil.vault.domain.model.DeviceTrustState
import com.veil.vault.feature.networkguardian.NetworkGuardianViewModel
import com.veil.vault.ui.components.SecurityNoticeCard
import com.veil.vault.ui.components.StatusPill
import com.veil.vault.ui.components.VeilTopBar

private enum class BulkActionKind { TRUST, UNTRUST }

@Composable
fun DeviceSelectionScreen(
    viewModel: NetworkGuardianViewModel,
    onBack: () -> Unit
) {
    val wifiDevices by viewModel.wifiDevices.collectAsStateWithLifecycle()
    val btDevices by viewModel.bluetoothDevices.collectAsStateWithLifecycle()
    val selectedIds by viewModel.selectedDeviceIds.collectAsStateWithLifecycle()
    val statusMsg by viewModel.statusMessage.collectAsStateWithLifecycle()

    var pendingBulkAction by remember { mutableStateOf<BulkActionKind?>(null) }

    Scaffold(
        topBar = {
            VeilTopBar(
                title = "Explicit Device Selection",
                subtitle = "${selectedIds.size} selected",
                onBack = {
                    viewModel.clearSelection()
                    onBack()
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (!statusMsg.isNullOrBlank()) {
                SecurityNoticeCard(title = "Selection Action", body = statusMsg.orEmpty())
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { viewModel.selectAllUnknownDevices() },
                    modifier = Modifier.weight(1f)
                ) { Text("Select Unknown") }
                OutlinedButton(
                    onClick = { viewModel.clearSelection() },
                    modifier = Modifier.weight(1f)
                ) { Text("Select None") }
                OutlinedButton(
                    onClick = {
                        viewModel.clearSelection()
                        onBack()
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("Cancel") }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { pendingBulkAction = BulkActionKind.TRUST },
                    enabled = selectedIds.isNotEmpty(),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Trust Selected (${selectedIds.size})")
                }
                OutlinedButton(
                    onClick = { pendingBulkAction = BulkActionKind.UNTRUST },
                    enabled = selectedIds.isNotEmpty(),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Untrust (${selectedIds.size})")
                }
            }

            Text("Wi-Fi LAN Devices (${wifiDevices.size})", style = MaterialTheme.typography.titleMedium)
            if (wifiDevices.isEmpty()) {
                Text(
                    "No Wi-Fi LAN devices discovered yet. Run local network discovery from Wi-Fi Guardian.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            wifiDevices.forEach { dev ->
                SelectableDeviceCard(
                    label = dev.displayName,
                    subtitle = "${dev.ipAddress} • ${dev.vendorName ?: dev.category.name}",
                    badges = listOf(dev.trustState.name),
                    isTrusted = dev.trustState == DeviceTrustState.TRUSTED,
                    checked = dev.deviceId in selectedIds,
                    onCheckedChange = { viewModel.toggleDeviceSelection(dev.deviceId) }
                )
            }

            Text("Bluetooth Devices (${btDevices.size})", style = MaterialTheme.typography.titleMedium)
            if (btDevices.isEmpty()) {
                Text(
                    "No Bluetooth devices discovered yet. Run a scan from Bluetooth Guardian.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            btDevices.forEach { dev ->
                val badges = buildList {
                    add(dev.trustState.name)
                    if (dev.isPairedWithAndroid) add("PAIRED")
                    if (dev.isConnectedToAndroid) add("CONNECTED")
                    if (dev.isAssociatedWithVeil) add("VEIL")
                }
                SelectableDeviceCard(
                    label = dev.name,
                    subtitle = "${dev.address ?: "Hidden"} • ${dev.deviceType.name}",
                    badges = badges,
                    isTrusted = dev.trustState == DeviceTrustState.TRUSTED,
                    checked = dev.deviceId in selectedIds,
                    onCheckedChange = { viewModel.toggleDeviceSelection(dev.deviceId) }
                )
            }
        }
    }

    pendingBulkAction?.let { action ->
        AlertDialog(
            onDismissRequest = { pendingBulkAction = null },
            title = {
                Text(if (action == BulkActionKind.TRUST) "Confirm Explicit Trust" else "Confirm Remove Trust")
            },
            text = {
                Text(
                    if (action == BulkActionKind.TRUST) {
                        "Explicitly trust ${selectedIds.size} selected device(s) and persist them in VEIL's encrypted registry?"
                    } else {
                        "Remove trust from ${selectedIds.size} selected device(s)?"
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (action == BulkActionKind.TRUST) viewModel.trustSelectedDevices()
                    else viewModel.untrustSelectedDevices()
                    pendingBulkAction = null
                }) {
                    Text("Confirm")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingBulkAction = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SelectableDeviceCard(
    label: String,
    subtitle: String,
    badges: List<String>,
    isTrusted: Boolean,
    checked: Boolean,
    onCheckedChange: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(checked = checked, onCheckedChange = { onCheckedChange() })
            Column(modifier = Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.titleSmall)
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            StatusPill(
                label = badges.joinToString("/"),
                isPositive = isTrusted
            )
        }
    }
}
