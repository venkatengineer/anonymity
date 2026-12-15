package com.veil.vault.feature.settings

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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.veil.vault.domain.repository.MotionSensorStatus
import com.veil.vault.ui.components.StatusPill
import com.veil.vault.ui.components.VeilTopBar
import java.util.Locale

/**
 * Developer Motion Diagnostics screen displaying live SensorManager availability,
 * registration status, raw accelerometer/gyroscope/linear-acceleration callbacks,
 * filtered values, sensitivity, last detected event, and EmergencyLockManager link.
 */
@Composable
fun MotionDiagnosticsScreen(
    viewModel: SecuritySettingsViewModel,
    onBack: () -> Unit
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val motionState by viewModel.motionState.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.refreshMotionDiagnostics()
    }

    DisposableEffect(Unit) {
        onDispose {
            viewModel.setMotionTestMode(false)
        }
    }

    Scaffold(
        topBar = {
            VeilTopBar(
                title = "Motion Sensor Diagnostics",
                subtitle = "Live Android SensorManager Readout",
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
                        Text("Hardware & Registration", style = MaterialTheme.typography.titleMedium)
                        StatusPill(
                            label = if (motionState.isRegistered) "REGISTERED" else motionState.status.name,
                            isPositive = motionState.isRegistered,
                            isWarning = motionState.status == MotionSensorStatus.SENSOR_UNAVAILABLE
                        )
                    }
                    Text("TYPE_ACCELEROMETER: ${motionState.hasAccelerometer}", style = MaterialTheme.typography.bodySmall)
                    Text("TYPE_GYROSCOPE: ${motionState.hasGyroscope}", style = MaterialTheme.typography.bodySmall)
                    Text("TYPE_LINEAR_ACCELERATION: ${motionState.hasLinearAcceleration}", style = MaterialTheme.typography.bodySmall)
                    Text("Callbacks received: ${motionState.callbacksReceivedCount}", style = MaterialTheme.typography.labelMedium)
                    Text("Sensitivity: ${settings.motionSensitivity.name}", style = MaterialTheme.typography.labelMedium)
                    Text(
                        text = "EmergencyLockManager: ${if (motionState.emergencyLockConnected) "CONNECTED / READY" else "DISCONNECTED"}",
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("Live Sensor Readings", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = String.format(
                            Locale.US,
                            "Accel (m/s^2): X=%.2f  Y=%.2f  Z=%.2f",
                            motionState.rawAccelX,
                            motionState.rawAccelY,
                            motionState.rawAccelZ
                        ),
                        style = MaterialTheme.typography.labelMedium
                    )
                    Text(
                        text = String.format(
                            Locale.US,
                            "Linear (m/s^2): X=%.2f  Y=%.2f  Z=%.2f",
                            motionState.linearAccelX,
                            motionState.linearAccelY,
                            motionState.linearAccelZ
                        ),
                        style = MaterialTheme.typography.labelMedium
                    )
                    Text(
                        text = String.format(
                            Locale.US,
                            "Gyro (rad/s): X=%.2f  Y=%.2f  Z=%.2f",
                            motionState.rawGyroX,
                            motionState.rawGyroY,
                            motionState.rawGyroZ
                        ),
                        style = MaterialTheme.typography.labelMedium
                    )
                    Text(
                        text = String.format(
                            Locale.US,
                            "Filtered Excess G: %.2fg (threshold %.2fg) | Filtered Gyro: %.2f rad/s (threshold %.2f)",
                            motionState.liveExcessG,
                            settings.motionSensitivity.thresholdG,
                            motionState.liveAngularVelocity,
                            settings.motionSensitivity.gyroThresholdRadPerSec
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("Detection Status", style = MaterialTheme.typography.titleMedium)
                    Text("Last detected event: ${motionState.lastDetectedEventSummary}", style = MaterialTheme.typography.bodySmall)
                    Text("Total triggers this session: ${motionState.triggerCount}", style = MaterialTheme.typography.labelMedium)
                    if (motionState.lastTestTriggered) {
                        StatusPill(label = "TEST MOTION DETECTED", isPositive = true)
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                if (!motionState.testModeActive) {
                    Button(
                        onClick = { viewModel.setMotionTestMode(true) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Test Motion Detection")
                    }
                } else {
                    OutlinedButton(
                        onClick = { viewModel.setMotionTestMode(false) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Stop Motion Test")
                    }
                }
                OutlinedButton(
                    onClick = { viewModel.refreshMotionDiagnostics() },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Refresh")
                }
            }
        }
    }
}
