package com.veil.vault.feature.network

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.veil.vault.domain.repository.WifiSecurityLevel
import com.veil.vault.ui.components.SecurityNoticeCard
import com.veil.vault.ui.components.StatusPill
import com.veil.vault.ui.components.VeilTopBar

@Composable
fun NetworkSecurityScreen(
    viewModel: NetworkAndDevicesViewModel,
    onBack: () -> Unit,
    onOpenApprovedDevices: () -> Unit
) {
    val state by viewModel.networkState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val wifiPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshNetwork()
    }

    val btPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshNetwork()
    }

    LaunchedEffect(Unit) {
        viewModel.refreshNetwork()
    }

    Scaffold(
        topBar = {
            VeilTopBar(
                title = "Wi-Fi & Bluetooth Security",
                subtitle = "Visibility & OS Permission Controls",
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
                title = "Android Platform Capabilities",
                body = state.platformLimitationNote
            )

            // Wi-Fi section
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Wi-Fi Connection", style = MaterialTheme.typography.titleMedium)
                        StatusPill(
                            label = state.wifi.securityLevel.name,
                            isPositive = state.wifi.securityLevel == WifiSecurityLevel.WPA3_OR_SAE ||
                                state.wifi.securityLevel == WifiSecurityLevel.WPA2_OR_PSK,
                            isWarning = state.wifi.securityLevel == WifiSecurityLevel.OPEN_OR_UNENCRYPTED
                        )
                    }
                    Text("Network: ${state.wifi.ssidOrLabel}", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = "VPN Active: ${state.wifi.isVpnActive} • Approved Network: ${state.wifi.isApprovedNetwork}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (!state.wifi.unexpectedChangeWarning.isNullOrBlank()) {
                        SecurityNoticeCard(
                            title = "Network Change / Security Alert",
                            body = state.wifi.unexpectedChangeWarning.orEmpty(),
                            isAlert = true
                        )
                        OutlinedButton(onClick = { viewModel.clearWifiWarning() }) {
                            Text("Acknowledge Warning")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (!state.wifi.hasLocationPermission) {
                            OutlinedButton(
                                onClick = {
                                    val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        arrayOf(
                                            Manifest.permission.ACCESS_FINE_LOCATION,
                                            Manifest.permission.NEARBY_WIFI_DEVICES
                                        )
                                    } else {
                                        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
                                    }
                                    wifiPermLauncher.launch(perms)
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Grant Wi-Fi Inspect Permission")
                            }
                        } else if (state.wifi.isWifiConnected && !state.wifi.isApprovedNetwork) {
                            Button(
                                onClick = { viewModel.approveCurrentWifi(state.wifi.ssidOrLabel) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Trust Current SSID")
                            }
                        }
                        OutlinedButton(
                            onClick = { context.startActivity(viewModel.wifiSettingsIntent()) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Wi-Fi Settings")
                        }
                    }
                }
            }

            if (state.approvedWifiNames.isNotEmpty()) {
                Text("Approved Wi-Fi Networks (Advisory)", style = MaterialTheme.typography.titleSmall)
                state.approvedWifiNames.forEach { ssid ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(ssid, style = MaterialTheme.typography.bodyMedium)
                        IconButton(onClick = { viewModel.removeApprovedWifi(ssid) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Remove approved network")
                        }
                    }
                }
            }

            // Bluetooth section
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Bluetooth Status", style = MaterialTheme.typography.titleMedium)
                        StatusPill(
                            label = if (state.bluetoothEnabled) "ENABLED" else "OFF",
                            isPositive = !state.bluetoothEnabled
                        )
                    }
                    if (!state.hasBluetoothPermission) {
                        Text(
                            text = "Bluetooth permission is requested only when you choose to inspect paired devices.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                    btPermLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                                } else {
                                    viewModel.refreshNetwork()
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Inspect Bluetooth Devices")
                        }
                    } else {
                        if (state.bondedBluetoothDevices.isEmpty()) {
                            Text("No paired Bluetooth devices found.", style = MaterialTheme.typography.bodySmall)
                        } else {
                            state.bondedBluetoothDevices.forEach { dev ->
                                Text(
                                    text = "${dev.name} (${dev.addressMasked}) • Connected: ${dev.isConnected}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = { context.startActivity(viewModel.bluetoothSettingsIntent()) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Manage / Disable Bluetooth in Android Settings")
                    }
                }
            }

            Button(
                onClick = onOpenApprovedDevices,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Cryptographic Approved Device Registry")
            }
        }
    }
}
