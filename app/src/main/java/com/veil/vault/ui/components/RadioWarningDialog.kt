package com.veil.vault.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.veil.vault.core.network.monitoring.RadioExposureState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RadioWarningDialog(
    radioState: RadioExposureState,
    onOpenWifiSettings: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onOpenLocationSettings: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val message = radioState.buildWarningMessage() ?: return
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
        },
        title = {
            Text("Connectivity Warning")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(message, style = MaterialTheme.typography.bodyMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (radioState.wifiEnabled) {
                        OutlinedButton(onClick = onOpenWifiSettings) {
                            Text("Wi-Fi Settings")
                        }
                    }
                    if (radioState.bluetoothEnabled) {
                        OutlinedButton(onClick = onOpenBluetoothSettings) {
                            Text("Bluetooth Settings")
                        }
                    }
                    if (radioState.locationEnabled) {
                        OutlinedButton(onClick = onOpenLocationSettings) {
                            Text("Location Settings")
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Dismiss")
            }
        }
    )
}
