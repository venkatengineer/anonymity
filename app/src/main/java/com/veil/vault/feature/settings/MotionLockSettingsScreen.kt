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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.veil.vault.domain.model.MotionSensitivity
import com.veil.vault.domain.repository.MotionSensorStatus
import com.veil.vault.ui.components.SecurityNoticeCard
import com.veil.vault.ui.components.StatusPill
import com.veil.vault.ui.components.VeilTopBar
import java.util.Locale

@Composable
fun MotionLockSettingsScreen(
    viewModel: SecuritySettingsViewModel,
    onBack: () -> Unit,
    onOpenDiagnostics: () -> Unit = {}
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val motionState by viewModel.motionState.collectAsStateWithLifecycle()

    DisposableEffect(Unit) {
        onDispose {
            viewModel.setMotionTestMode(false)
        }
    }

    Scaffold(
        topBar = {
            VeilTopBar(
                title = "Motion-Triggered Lock",
                subtitle = "SensorManager Emergency Lock",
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
            SecurityNoticeCard(
                title = "Non-Destructive Emergency Lock",
                body = "When sudden violent motion or snatching is detected across consecutive sensor samples, " +
                    "VEIL immediately revokes Vault capabilities, hides sensitive UI, and returns to the decoy game. " +
                    "Motion Lock NEVER triggers Emergency Wipe. Note: Android does not allow normal apps to run " +
                    "continuous sensor listeners after the process is killed."
            )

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
                        Text("Sensor Status", style = MaterialTheme.typography.titleMedium)
                        StatusPill(
                            label = motionState.status.name,
                            isPositive = motionState.status == MotionSensorStatus.MONITORING,
                            isWarning = motionState.status == MotionSensorStatus.SENSOR_UNAVAILABLE
                        )
                    }
                    Text(
                        text = "Accelerometer: ${motionState.hasAccelerometer} • Gyroscope: ${motionState.hasGyroscope}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "Lock triggers this session: ${motionState.triggerCount}",
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Enable Motion Lock", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Monitors sensors while enabled and foregrounded",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = settings.motionLockEnabled,
                    onCheckedChange = { enabled ->
                        viewModel.setMotionLock(enabled, settings.motionSensitivity)
                    }
                )
            }

            Text("Trigger Sensitivity", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MotionSensitivity.entries.forEach { sensitivity ->
                    FilterChip(
                        selected = settings.motionSensitivity == sensitivity,
                        onClick = { viewModel.setMotionLock(settings.motionLockEnabled, sensitivity) },
                        label = { Text(sensitivity.name) }
                    )
                }
            }

            // Dedicated sensor responsiveness test card
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Test Sensor Responsiveness", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = String.format(
                            Locale.US,
                            "Live Excess G: %.2fg (threshold %.2fg) • Gyro: %.2f rad/s (threshold %.2f)",
                            motionState.liveExcessG,
                            settings.motionSensitivity.thresholdG,
                            motionState.liveAngularVelocity,
                            settings.motionSensitivity.gyroThresholdRadPerSec
                        ),
                        style = MaterialTheme.typography.labelMedium
                    )
                    if (motionState.lastTestTriggered) {
                        StatusPill(label = "SHAKE / SNATCH PATTERN DETECTED", isPositive = true)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!motionState.testModeActive) {
                            Button(onClick = { viewModel.setMotionTestMode(true) }) {
                                Text("Start Live Sensor Test")
                            }
                        } else {
                            OutlinedButton(onClick = { viewModel.setMotionTestMode(false) }) {
                                Text("Stop Sensor Test")
                            }
                        }
                        OutlinedButton(onClick = onOpenDiagnostics) {
                            Text("Diagnostics")
                        }
                    }
                }
            }
        }
    }
}
