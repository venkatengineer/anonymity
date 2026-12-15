package com.veil.vault.feature.networkguardian.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.veil.vault.domain.model.DeviceTrustState
import com.veil.vault.domain.model.SecurityEventSeverity
import com.veil.vault.feature.networkguardian.NetworkGuardianViewModel
import com.veil.vault.ui.components.SecurityNoticeCard
import com.veil.vault.ui.components.StatusPill
import com.veil.vault.ui.components.VeilTopBar

@Composable
fun NetworkGuardianDashboardScreen(
    viewModel: NetworkGuardianViewModel,
    onBack: () -> Unit,
    onOpenWifi: () -> Unit,
    onOpenBluetooth: () -> Unit,
    onOpenDeviceSelection: () -> Unit,
    onOpenSecurityEvents: () -> Unit,
    onOpenApprovedCryptoPeers: () -> Unit
) {
    val wifi by viewModel.wifiConnection.collectAsStateWithLifecycle()
    val wifiDevices by viewModel.wifiDevices.collectAsStateWithLifecycle()
    val btEnabled by viewModel.bluetoothEnabled.collectAsStateWithLifecycle()
    val btDevices by viewModel.bluetoothDevices.collectAsStateWithLifecycle()
    val trustedDevices by viewModel.trustedDevices.collectAsStateWithLifecycle()
    val events by viewModel.securityEvents.collectAsStateWithLifecycle()
    val perms by viewModel.permissionStatus.collectAsStateWithLifecycle()

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshAll()
            } else if (event == Lifecycle.Event.ON_STOP) {
                viewModel.stopBluetoothScan()
                viewModel.stopLocalWifiDiscovery()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        viewModel.refreshAll()
    }

    val discoveredCount = wifiDevices.size + btDevices.size
    val unknownCount = wifiDevices.count { it.trustState != DeviceTrustState.TRUSTED } +
        btDevices.count { it.trustState != DeviceTrustState.TRUSTED }
    val unreadEvents = events.count { !it.acknowledged }

    Scaffold(
        topBar = {
            VeilTopBar(
                title = "VEIL Network Guardian",
                subtitle = "Wi-Fi & Bluetooth Security Intelligence",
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
            SecurityNoticeCard(
                title = "Explicit User Trust Policy",
                body = "Newly discovered Wi-Fi peers and Bluetooth radios remain UNKNOWN until you explicitly select " +
                    "and trust them. Broadcast names and MAC addresses alone are never treated as cryptographic identity."
            )

            // Wi-Fi Summary Card
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Wi-Fi Intelligence", style = MaterialTheme.typography.titleMedium)
                        StatusPill(
                            label = if (wifi.isConnected) wifi.securityLabel else "DISCONNECTED",
                            isPositive = wifi.isConnected && wifi.isTrustedNetwork,
                            isWarning = wifi.isConnected && wifi.securityLabel.contains("OPEN", ignoreCase = true)
                        )
                    }
                    Text("Network: ${wifi.ssidStatusLabel}", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Local IP: ${wifi.localIpAddress ?: "—"} • Gateway: ${wifi.gatewayIp ?: "—"}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "Permissions: ${if (perms.wifiPermissionsGranted) "Granted" else "Action needed (${perms.wifiMissingPermissions.size})"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(onClick = onOpenWifi, modifier = Modifier.fillMaxWidth()) {
                        Text("Open Wi-Fi Guardian")
                    }
                }
            }

            // Bluetooth Summary Card
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Bluetooth Intelligence", style = MaterialTheme.typography.titleMedium)
                        StatusPill(
                            label = if (btEnabled) "RADIO ON" else "RADIO OFF",
                            isPositive = btEnabled
                        )
                    }
                    Text(
                        "Permissions: ${if (perms.bluetoothScanGranted && perms.bluetoothConnectGranted) "Granted" else "Permission needed"}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "Visible / Paired Radios: ${btDevices.size} • Paired: ${btDevices.count { it.isPairedWithAndroid }}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Button(onClick = onOpenBluetooth, modifier = Modifier.fillMaxWidth()) {
                        Text("Open Bluetooth Guardian")
                    }
                }
            }

            // Combined Counts Card
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Unified Device Inventory", style = MaterialTheme.typography.titleMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Discovered: $discoveredCount", style = MaterialTheme.typography.bodyMedium)
                        Text("Trusted: ${trustedDevices.size}", style = MaterialTheme.typography.bodyMedium)
                        Text("Unknown: $unknownCount", style = MaterialTheme.typography.bodyMedium)
                    }
                    OutlinedButton(onClick = onOpenDeviceSelection, modifier = Modifier.fillMaxWidth()) {
                        Text("Explicit Device Selection & Trust Manager")
                    }
                    OutlinedButton(onClick = onOpenApprovedCryptoPeers, modifier = Modifier.fillMaxWidth()) {
                        Text("Ed25519 Cryptographic Peer Registry")
                    }
                }
            }

            // Recent Security Events Card
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Security Events ($unreadEvents unread)", style = MaterialTheme.typography.titleMedium)
                        OutlinedButton(onClick = onOpenSecurityEvents) {
                            Text("View All (${events.size})")
                        }
                    }
                    if (events.isEmpty()) {
                        Text(
                            "No events recorded yet. Run a Wi-Fi or Bluetooth discovery scan to inspect local activity.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        events.take(4).forEach { ev ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(ev.referenceLabel, style = MaterialTheme.typography.bodyMedium)
                                    Text(ev.supportingEvidence, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                StatusPill(
                                    label = ev.severity.name,
                                    isWarning = ev.severity == SecurityEventSeverity.HIGH || ev.severity == SecurityEventSeverity.MEDIUM,
                                    isPositive = ev.acknowledged
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
