package com.veil.vault.feature.network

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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.veil.vault.domain.repository.DeviceApprovalStatus
import com.veil.vault.domain.repository.DeviceConnectionType
import com.veil.vault.ui.components.SecurityNoticeCard
import com.veil.vault.ui.components.StatusPill
import com.veil.vault.ui.components.VeilTopBar

@Composable
fun ApprovedDevicesScreen(
    viewModel: NetworkAndDevicesViewModel,
    onBack: () -> Unit
) {
    val devices by viewModel.approvedDevices.collectAsStateWithLifecycle()
    val statusMsg by viewModel.deviceStatusMessage.collectAsStateWithLifecycle()

    var deviceName by remember { mutableStateOf("") }
    var publicKey by remember { mutableStateOf("") }
    var connectionType by remember { mutableStateOf(DeviceConnectionType.LOCAL_PEER) }

    Scaffold(
        topBar = {
            VeilTopBar(
                title = "Approved Devices",
                subtitle = "Ed25519 / ECDSA Peer Registry",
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
                title = "Cryptographic Identity Verification",
                body = "VEIL never trusts Bluetooth device names, MAC addresses, or network presence as proof of identity. " +
                    "Peers must authenticate using their registered Ed25519 or ECDSA public key."
            )

            OutlinedTextField(
                value = deviceName,
                onValueChange = { deviceName = it; viewModel.clearDeviceMessage() },
                label = { Text("User-defined Device Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = publicKey,
                onValueChange = { publicKey = it; viewModel.clearDeviceMessage() },
                label = { Text("Peer Public Key (Base64 X.509 Ed25519/EC)") },
                modifier = Modifier.fillMaxWidth()
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DeviceConnectionType.entries.forEach { type ->
                    FilterChip(
                        selected = connectionType == type,
                        onClick = { connectionType = type },
                        label = { Text(type.name) }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { publicKey = viewModel.generateSamplePeerPublicKey() },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Generate Ed25519 Key")
                }
                Button(
                    onClick = {
                        viewModel.registerDevice(
                            displayName = deviceName,
                            publicKeyBase64 = publicKey,
                            type = connectionType,
                            approveImmediately = true
                        )
                        deviceName = ""
                        publicKey = ""
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Register & Approve")
                }
            }

            if (!statusMsg.isNullOrBlank()) {
                Text(
                    text = statusMsg.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Text("Registered Devices (${devices.size})", style = MaterialTheme.typography.titleMedium)

            devices.forEach { device ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(device.displayName, style = MaterialTheme.typography.titleMedium)
                            StatusPill(
                                label = device.approvalStatus.name,
                                isPositive = device.approvalStatus == DeviceApprovalStatus.APPROVED,
                                isWarning = device.approvalStatus == DeviceApprovalStatus.REVOKED
                            )
                        }
                        Text(
                            text = "ID: ${device.deviceId} • ${device.connectionType.name}",
                            style = MaterialTheme.typography.labelMedium
                        )
                        Text(
                            text = "Key: ${device.publicKeyIdentity.take(28)}...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "History: ${device.connectionHistorySummary}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (device.approvalStatus != DeviceApprovalStatus.APPROVED) {
                                Button(onClick = { viewModel.approveDevice(device.deviceId) }) {
                                    Text("Approve")
                                }
                            }
                            if (device.approvalStatus == DeviceApprovalStatus.APPROVED) {
                                OutlinedButton(onClick = { viewModel.revokeDevice(device.deviceId) }) {
                                    Text("Revoke")
                                }
                            }
                            OutlinedButton(onClick = { viewModel.removeDevice(device.deviceId) }) {
                                Text("Remove")
                            }
                        }
                    }
                }
            }
        }
    }
}
