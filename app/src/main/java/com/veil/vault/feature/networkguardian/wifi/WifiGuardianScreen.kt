package com.veil.vault.feature.networkguardian.wifi

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.veil.vault.domain.model.NetworkDevice
import com.veil.vault.feature.networkguardian.NetworkGuardianViewModel
import com.veil.vault.ui.components.SecurityNoticeCard
import com.veil.vault.ui.components.StatusPill
import com.veil.vault.ui.components.VeilContextualProgress
import com.veil.vault.ui.components.VeilTopBar

@Composable
fun WifiGuardianScreen(
    viewModel: NetworkGuardianViewModel,
    onBack: () -> Unit,
    onOpenDeviceSelection: () -> Unit
) {
    val context = LocalContext.current
    val perms by viewModel.permissionStatus.collectAsStateWithLifecycle()
    val deniedOnce by viewModel.wifiPermissionDeniedOnce.collectAsStateWithLifecycle()
    val wifi by viewModel.wifiConnection.collectAsStateWithLifecycle()
    val nearbyAps by viewModel.nearbyAps.collectAsStateWithLifecycle()
    val devices by viewModel.wifiDevices.collectAsStateWithLifecycle()
    val discoveryStatus by viewModel.wifiDiscoveryStatus.collectAsStateWithLifecycle()
    val trustedNetworks by viewModel.trustedNetworks.collectAsStateWithLifecycle()
    val routerStatus by viewModel.routerStatus.collectAsStateWithLifecycle()
    val wifiApScanning by viewModel.wifiApScanning.collectAsStateWithLifecycle()
    val statusMsg by viewModel.statusMessage.collectAsStateWithLifecycle()

    var showRationaleDialog by remember { mutableStateOf(false) }
    var inspectedDevice by remember { mutableStateOf<NetworkDevice?>(null) }
    var confirmTrustDevice by remember { mutableStateOf<NetworkDevice?>(null) }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        viewModel.onWifiPermissionResult(results)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshAll()
            } else if (event == Lifecycle.Event.ON_STOP) {
                viewModel.stopLocalWifiDiscovery()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        viewModel.refreshAll()
    }

    val trustedDevices = devices.filter { it.trustState == DeviceTrustState.TRUSTED }
    val unknownDevices = devices.filter { it.trustState != DeviceTrustState.TRUSTED }

    Scaffold(
        topBar = {
            VeilTopBar(
                title = "Wi-Fi Guardian",
                subtitle = "Network, Gateway & LAN Discovery",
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
                SecurityNoticeCard(
                    title = "Status",
                    body = statusMsg.orEmpty()
                )
                TextButton(onClick = { viewModel.clearStatusMessage() }) {
                    Text("Dismiss")
                }
            }

            // Permission Banner & Rationale
            if (!perms.wifiPermissionsGranted) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Wi-Fi Permission Required", style = MaterialTheme.typography.titleMedium)
                        Text(perms.wifiRationaleSummary, style = MaterialTheme.typography.bodySmall)
                        Text(
                            "Missing: ${perms.wifiMissingPermissions.joinToString(", ")}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { showRationaleDialog = true },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Request Access")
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

            if (wifi.isConnected && !wifi.locationServicesEnabled) {
                SecurityNoticeCard(
                    title = "System Location Services Disabled",
                    body = "Android withholds Wi-Fi SSID/BSSID and scan results while system Location is off.",
                    isAlert = true
                )
                OutlinedButton(
                    onClick = {
                        viewModel.markSystemDialogLaunched()
                        context.startActivity(
                            Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Open Android Location Settings")
                }
            }

            // Current Network Details
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Current Wi-Fi", style = MaterialTheme.typography.titleMedium)
                        StatusPill(
                            label = if (wifi.isTrustedNetwork) "TRUSTED" else wifi.securityLabel,
                            isPositive = wifi.isTrustedNetwork,
                            isWarning = wifi.securityLabel.contains("OPEN", ignoreCase = true)
                        )
                    }
                    Text("SSID: ${wifi.ssidStatusLabel}", style = MaterialTheme.typography.bodyMedium)
                    Text("BSSID: ${wifi.bssid ?: "Unavailable"}", style = MaterialTheme.typography.bodySmall)
                    Text(
                        "Local IP: ${wifi.localIpAddress ?: "—"} /${wifi.subnetPrefixLength ?: "-"}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text("Gateway IP: ${wifi.gatewayIp ?: "—"}", style = MaterialTheme.typography.bodySmall)
                    Text(
                        "DNS: ${if (wifi.dnsServers.isEmpty()) "—" else wifi.dnsServers.joinToString(", ")}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (wifi.frequencyMhz != null || wifi.linkSpeedMbps != null) {
                        Text(
                            "Band: ${wifi.frequencyMhz ?: "—"} MHz • Link: ${wifi.linkSpeedMbps ?: "—"} Mbps",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { viewModel.trustCurrentWifiNetwork() },
                            enabled = !wifi.ssid.isNullOrBlank() && !wifi.isTrustedNetwork,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (wifi.isTrustedNetwork) "Network Trusted" else "Trust Current Network")
                        }
                        OutlinedButton(
                            onClick = { viewModel.scanNearbyWifi() },
                            enabled = !wifiApScanning,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (wifiApScanning) "Scanning APs..." else "Scan Nearby APs")
                        }
                    }
                }
            }

            // Local LAN Device Discovery Controls
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Local Network Device Discovery", style = MaterialTheme.typography.titleMedium)
                    if (!discoveryStatus.errorMessage.isNullOrBlank()) {
                        SecurityNoticeCard(
                            title = "Discovery Error",
                            body = discoveryStatus.errorMessage.orEmpty(),
                            isAlert = true
                        )
                    }
                    Text(
                        discoveryStatus.notes ?: "Combines Gateway check, mDNS (NSD), ARP table (where OS permits), and bounded /24 probes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (discoveryStatus.inProgress) {
                        VeilContextualProgress(
                            label = "Scanning LAN subnet & mDNS • ${devices.size} host(s) detected"
                        )
                    } else if (wifiApScanning) {
                        VeilContextualProgress(
                            label = "Scanning nearby Wi-Fi access points..."
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { viewModel.startLocalWifiDiscovery() },
                            enabled = !discoveryStatus.inProgress,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (discoveryStatus.inProgress) "Scanning..." else "Discover LAN Devices")
                        }
                        OutlinedButton(
                            onClick = {
                                if (discoveryStatus.inProgress) viewModel.stopLocalWifiDiscovery()
                                else onOpenDeviceSelection()
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (discoveryStatus.inProgress) "Stop Scan" else "Multi-Select")
                        }
                    }
                }
            }

            // Unknown Devices Section
            Text("Unknown LAN Devices (${unknownDevices.size})", style = MaterialTheme.typography.titleMedium)
            if (unknownDevices.isEmpty()) {
                Text(
                    "No unknown local devices detected in the current scan.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                unknownDevices.forEach { dev ->
                    WifiDeviceRow(
                        device = dev,
                        onInspect = { inspectedDevice = dev },
                        onAction = { confirmTrustDevice = dev }
                    )
                }
            }

            // Trusted Devices Section
            Text("Trusted LAN Devices (${trustedDevices.size})", style = MaterialTheme.typography.titleMedium)
            if (trustedDevices.isEmpty()) {
                Text(
                    "No trusted LAN devices yet. Tap any unknown device to inspect and explicitly approve it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                trustedDevices.forEach { dev ->
                    WifiDeviceRow(
                        device = dev,
                        onInspect = { inspectedDevice = dev },
                        onAction = { confirmTrustDevice = dev }
                    )
                }
            }

            // Nearby Wi-Fi Networks
            if (nearbyAps.isNotEmpty()) {
                Text("Nearby Wi-Fi Access Points (${nearbyAps.size})", style = MaterialTheme.typography.titleMedium)
                nearbyAps.take(15).forEach { ap ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(ap.ssid, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "${ap.bssid} • ${ap.frequencyMhz} MHz • ${ap.levelDbm} dBm",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            StatusPill(
                                label = ap.securityLabel,
                                isPositive = "WPA3" in ap.securityLabel || "WPA2" in ap.securityLabel,
                                isWarning = ap.securityLabel == "OPEN" || "WEP" in ap.securityLabel
                            )
                        }
                    }
                }
            }

            // Trusted Networks History
            if (trustedNetworks.isNotEmpty()) {
                Text("Trusted Networks (${trustedNetworks.size})", style = MaterialTheme.typography.titleMedium)
                trustedNetworks.forEach { net ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(net.ssid, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "GW: ${net.gatewayIp ?: "—"} • ${net.securityLabel} • Seen ${net.connectionCount}x",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                            IconButton(onClick = { viewModel.removeTrustedNetwork(net.networkKey) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Remove trusted network")
                            }
                        }
                    }
                }
            }

            // Honest Router Integration Card
            SecurityNoticeCard(
                title = "Router Management Capability",
                body = "${routerStatus.summary} ${routerStatus.fallbackGuidance}"
            )
        }
    }

    if (showRationaleDialog) {
        AlertDialog(
            onDismissRequest = { showRationaleDialog = false },
            title = { Text("Why Wi-Fi Permissions Are Needed") },
            text = { Text(perms.wifiRationaleSummary) },
            confirmButton = {
                TextButton(onClick = {
                    showRationaleDialog = false
                    viewModel.markSystemDialogLaunched()
                    permLauncher.launch(viewModel.requiredWifiPermissions())
                }) {
                    Text("Continue")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRationaleDialog = false }) { Text("Cancel") }
            }
        )
    }

    inspectedDevice?.let { dev ->
        AlertDialog(
            onDismissRequest = { inspectedDevice = null },
            title = { Text(dev.displayName) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("IP: ${dev.ipAddress}")
                    Text("Hostname: ${dev.hostname ?: "Unavailable"}")
                    Text("MAC: ${dev.macAddress ?: "Restricted by Android SELinux"}")
                    Text("Vendor: ${dev.vendorName ?: "Unidentified"}")
                    Text("Category: ${dev.category.name}")
                    Text("Discovery: ${dev.discoveryMethod.name}")
                    Text("Reachable: ${dev.isReachable}")
                    Text("Trust: ${dev.trustState.name}")
                    if (dev.advertisedServices.isNotEmpty()) {
                        Text("Services: ${dev.advertisedServices.joinToString(", ")}")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    inspectedDevice = null
                    confirmTrustDevice = dev
                }) {
                    Text(if (dev.trustState == DeviceTrustState.TRUSTED) "Remove Trust" else "Mark Trusted")
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        viewModel.requestRouterBlock(dev)
                        inspectedDevice = null
                    }) {
                        Text("Router Block")
                    }
                    TextButton(onClick = { inspectedDevice = null }) { Text("Close") }
                }
            }
        )
    }

    confirmTrustDevice?.let { dev ->
        val currentlyTrusted = dev.trustState == DeviceTrustState.TRUSTED
        AlertDialog(
            onDismissRequest = { confirmTrustDevice = null },
            title = { Text(if (currentlyTrusted) "Remove Device Trust?" else "Trust This Device?") },
            text = {
                Text(
                    if (currentlyTrusted) {
                        "Removing trust returns '${dev.displayName}' (${dev.ipAddress}) to UNKNOWN state."
                    } else {
                        "Confirm you recognize '${dev.displayName}' (${dev.ipAddress}). IP/MAC alone cannot prove hardware identity."
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (currentlyTrusted) viewModel.untrustDevice(dev.deviceId)
                    else viewModel.trustSingleWifiDevice(dev)
                    confirmTrustDevice = null
                }) {
                    Text(if (currentlyTrusted) "Untrust" else "Confirm Trust")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmTrustDevice = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun WifiDeviceRow(
    device: NetworkDevice,
    onInspect: () -> Unit,
    onAction: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onInspect)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(device.displayName, style = MaterialTheme.typography.titleSmall)
                Text(
                    "${device.ipAddress} • ${device.vendorName ?: device.category.name} • ${device.discoveryMethod.name}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(onClick = onAction) {
                Text(if (device.trustState == DeviceTrustState.TRUSTED) "Untrust" else "Trust")
            }
        }
    }
}
