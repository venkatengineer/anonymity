package com.veil.vault.feature.networkguardian.bluetooth

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.veil.vault.domain.model.DeviceTrustState
import com.veil.vault.domain.model.GuardianBluetoothDevice
import com.veil.vault.feature.networkguardian.NetworkGuardianViewModel
import com.veil.vault.ui.components.SecurityNoticeCard
import com.veil.vault.ui.components.StatusPill
import com.veil.vault.ui.components.VeilContextualProgress
import com.veil.vault.ui.components.VeilTopBar

@Composable
fun BluetoothGuardianScreen(
    viewModel: NetworkGuardianViewModel,
    onBack: () -> Unit,
    onOpenDeviceSelection: () -> Unit
) {
    val context = LocalContext.current
    val perms by viewModel.permissionStatus.collectAsStateWithLifecycle()
    val deniedOnce by viewModel.bluetoothPermissionDeniedOnce.collectAsStateWithLifecycle()
    val btEnabled by viewModel.bluetoothEnabled.collectAsStateWithLifecycle()
    val isScanning by viewModel.bluetoothScanning.collectAsStateWithLifecycle()
    val devices by viewModel.bluetoothDevices.collectAsStateWithLifecycle()
    val btDiscoveryStatus by viewModel.bluetoothDiscoveryStatus.collectAsStateWithLifecycle()
    val statusMsg by viewModel.statusMessage.collectAsStateWithLifecycle()

    var showRationaleDialog by remember { mutableStateOf(false) }
    var inspectedDevice by remember { mutableStateOf<GuardianBluetoothDevice?>(null) }
    var confirmPairDevice by remember { mutableStateOf<GuardianBluetoothDevice?>(null) }
    var confirmTrustDevice by remember { mutableStateOf<GuardianBluetoothDevice?>(null) }
    var pendingCompanionTarget by remember { mutableStateOf<GuardianBluetoothDevice?>(null) }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        viewModel.onBluetoothPermissionResult(results)
    }

    val companionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            viewModel.onCompanionAssociationResult(
                pendingCompanionTarget?.address,
                pendingCompanionTarget?.name
            )
        } else {
            viewModel.clearSystemDialogGuard()
        }
        pendingCompanionTarget = null
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshAll()
            } else if (event == Lifecycle.Event.ON_STOP) {
                viewModel.stopBluetoothScan()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        viewModel.refreshAll()
    }

    val trustedDevices = devices.filter { it.trustState == DeviceTrustState.TRUSTED }
    val pairedUntrusted = devices.filter { it.isPairedWithAndroid && it.trustState != DeviceTrustState.TRUSTED }
    val discoveredNearby = devices.filter { !it.isPairedWithAndroid && it.trustState != DeviceTrustState.TRUSTED }

    Scaffold(
        topBar = {
            VeilTopBar(
                title = "Bluetooth Guardian",
                subtitle = "Classic & BLE Discovery + Explicit Approval",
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!statusMsg.isNullOrBlank()) {
                SecurityNoticeCard(title = "Bluetooth Status", body = statusMsg.orEmpty())
                TextButton(onClick = { viewModel.clearStatusMessage() }) { Text("Dismiss") }
            }

            if (!perms.bluetoothScanGranted || !perms.bluetoothConnectGranted) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Bluetooth Permission Required", style = MaterialTheme.typography.titleMedium)
                        Text(perms.bluetoothRationaleSummary, style = MaterialTheme.typography.bodySmall)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { showRationaleDialog = true },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Grant Bluetooth Access")
                            }
                            if (deniedOnce) {
                                OutlinedButton(
                                    onClick = {
                                        viewModel.markSystemDialogLaunched()
                                        context.startActivity(viewModel.openAppSettingsIntent())
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("App Settings")
                                }
                            }
                        }
                    }
                }
            }

            // Adapter & Scan Controls
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!btDiscoveryStatus.errorMessage.isNullOrBlank()) {
                        SecurityNoticeCard(
                            title = "Bluetooth Scan Error",
                            body = btDiscoveryStatus.errorMessage.orEmpty(),
                            isAlert = true
                        )
                    }
                    if (!btDiscoveryStatus.notes.isNullOrBlank()) {
                        Text(
                            btDiscoveryStatus.notes.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (isScanning) {
                        VeilContextualProgress(
                            label = "Scanning BLE & Classic radios • ${devices.size} device(s) visible"
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Bluetooth Radio", style = MaterialTheme.typography.titleMedium)
                        StatusPill(
                            label = if (btEnabled) (if (isScanning) "SCANNING" else "READY") else "OFF",
                            isPositive = btEnabled && !isScanning,
                            isWarning = !btEnabled
                        )
                    }

                    if (!btEnabled) {
                        OutlinedButton(
                            onClick = {
                                viewModel.markSystemDialogLaunched()
                                context.startActivity(viewModel.openBluetoothSettingsIntent())
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Enable Bluetooth in Android Settings")
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    if (isScanning) viewModel.stopBluetoothScan()
                                    else viewModel.startBluetoothScan()
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(if (isScanning) "Stop BT Scan" else "Scan Nearby BT")
                            }
                            OutlinedButton(
                                onClick = onOpenDeviceSelection,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Multi-Select")
                            }
                        }
                    }
                }
            }

            Text("Trusted Bluetooth Devices (${trustedDevices.size})", style = MaterialTheme.typography.titleMedium)
            if (trustedDevices.isEmpty()) {
                Text(
                    "No VEIL-trusted Bluetooth devices. Paired devices stay UNKNOWN until approved.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                trustedDevices.forEach { dev ->
                    BluetoothDeviceRow(dev) { inspectedDevice = dev }
                }
            }

            Text("Paired / Connected on Android (${pairedUntrusted.size})", style = MaterialTheme.typography.titleMedium)
            pairedUntrusted.forEach { dev ->
                BluetoothDeviceRow(dev) { inspectedDevice = dev }
            }

            Text("Discovered Nearby (UNKNOWN) (${discoveredNearby.size})", style = MaterialTheme.typography.titleMedium)
            if (discoveredNearby.isEmpty()) {
                Text(
                    "No unpaired nearby devices discovered yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                discoveredNearby.forEach { dev ->
                    BluetoothDeviceRow(dev) { inspectedDevice = dev }
                }
            }
        }
    }

    if (showRationaleDialog) {
        AlertDialog(
            onDismissRequest = { showRationaleDialog = false },
            title = { Text("Why Bluetooth Permissions Are Needed") },
            text = { Text(perms.bluetoothRationaleSummary) },
            confirmButton = {
                TextButton(onClick = {
                    showRationaleDialog = false
                    viewModel.markSystemDialogLaunched()
                    permLauncher.launch(viewModel.requiredBluetoothPermissions())
                }) { Text("Continue") }
            },
            dismissButton = {
                TextButton(onClick = { showRationaleDialog = false }) { Text("Cancel") }
            }
        )
    }

    inspectedDevice?.let { dev ->
        AlertDialog(
            onDismissRequest = { inspectedDevice = null },
            title = { Text(dev.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Address: ${dev.address ?: "Hidden"}")
                    Text("Radio Type: ${dev.deviceType.name}")
                    Text("RSSI: ${dev.rssiDbm?.let { "$it dBm" } ?: "N/A"}")
                    Text("Paired w/ Android: ${dev.isPairedWithAndroid}")
                    Text("Connected to Android: ${dev.isConnectedToAndroid}")
                    Text("Associated w/ VEIL: ${dev.isAssociatedWithVeil}")
                    Text("Crypto Auth: ${dev.isCryptographicallyAuthenticated}")
                    if (dev.advertisedServices.isNotEmpty()) {
                        Text("Services: ${dev.advertisedServices.joinToString(", ")}")
                    }
                    Text(
                        dev.securityNote,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    inspectedDevice = null
                    confirmTrustDevice = dev
                }) {
                    Text(if (dev.trustState == DeviceTrustState.TRUSTED) "Untrust" else "Trust Device")
                }
            },
            dismissButton = {
                Row {
                    if (!dev.isPairedWithAndroid && !dev.address.isNullOrBlank()) {
                        TextButton(onClick = {
                            inspectedDevice = null
                            confirmPairDevice = dev
                        }) { Text("Pair") }
                    }
                    if (!dev.address.isNullOrBlank()) {
                        TextButton(onClick = {
                            pendingCompanionTarget = dev
                            viewModel.launchCompanionAssociation(dev.address, dev.name) { sender ->
                                companionLauncher.launch(IntentSenderRequest.Builder(sender).build())
                            }
                            inspectedDevice = null
                        }) { Text("Associate") }
                    }
                    TextButton(onClick = { inspectedDevice = null }) { Text("Close") }
                }
            }
        )
    }

    confirmPairDevice?.let { dev ->
        AlertDialog(
            onDismissRequest = { confirmPairDevice = null },
            title = { Text("Confirm Bluetooth Pairing") },
            text = {
                Text(
                    "Initiate Android Bluetooth bonding with '${dev.name}' (${dev.address})? " +
                        "OS pairing still keeps the device UNKNOWN in VEIL until explicitly approved."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    dev.address?.let { viewModel.requestBluetoothPairing(it) }
                    confirmPairDevice = null
                }) { Text("Pair") }
            },
            dismissButton = {
                TextButton(onClick = { confirmPairDevice = null }) { Text("Cancel") }
            }
        )
    }

    confirmTrustDevice?.let { dev ->
        val trusted = dev.trustState == DeviceTrustState.TRUSTED
        AlertDialog(
            onDismissRequest = { confirmTrustDevice = null },
            title = { Text(if (trusted) "Remove Bluetooth Trust?" else "Trust Bluetooth Device?") },
            text = {
                Text(
                    if (trusted) {
                        "Remove trust from '${dev.name}'? It will revert to UNKNOWN."
                    } else {
                        "Mark '${dev.name}' (${dev.address ?: "no address"}) as TRUSTED in VEIL? " +
                            "Remember that Bluetooth names and MAC addresses can be spoofed."
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (trusted) viewModel.untrustDevice(dev.deviceId)
                    else viewModel.trustSingleBluetoothDevice(dev)
                    confirmTrustDevice = null
                }) { Text(if (trusted) "Remove Trust" else "Confirm Trust") }
            },
            dismissButton = {
                TextButton(onClick = { confirmTrustDevice = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun BluetoothDeviceRow(
    device: GuardianBluetoothDevice,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(device.name, style = MaterialTheme.typography.titleSmall)
                Text(
                    "${device.address ?: "Hidden"} • ${device.deviceType.name} • RSSI: ${device.rssiDbm ?: "—"} dBm",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            StatusPill(
                label = when {
                    device.trustState == DeviceTrustState.TRUSTED -> "TRUSTED"
                    device.isConnectedToAndroid -> "CONNECTED"
                    device.isPairedWithAndroid -> "PAIRED"
                    else -> "UNKNOWN"
                },
                isPositive = device.trustState == DeviceTrustState.TRUSTED
            )
        }
    }
}
