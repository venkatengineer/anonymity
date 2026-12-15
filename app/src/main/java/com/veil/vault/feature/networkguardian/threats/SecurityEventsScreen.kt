package com.veil.vault.feature.networkguardian.threats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.veil.vault.domain.model.SecurityEventSeverity
import com.veil.vault.feature.networkguardian.NetworkGuardianViewModel
import com.veil.vault.ui.components.StatusPill
import com.veil.vault.ui.components.VeilTopBar
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SecurityEventsScreen(
    viewModel: NetworkGuardianViewModel,
    onBack: () -> Unit
) {
    val events by viewModel.securityEvents.collectAsStateWithLifecycle()
    var filterSeverity by remember { mutableStateOf<SecurityEventSeverity?>(null) }

    val visibleEvents = events.filter { filterSeverity == null || it.severity == filterSeverity }

    Scaffold(
        topBar = {
            VeilTopBar(
                title = "Security Event Log",
                subtitle = "Real Discovery, Network & Permission Events",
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
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = filterSeverity == null,
                    onClick = { filterSeverity = null },
                    label = { Text("All") }
                )
                listOf(
                    SecurityEventSeverity.HIGH,
                    SecurityEventSeverity.MEDIUM,
                    SecurityEventSeverity.LOW,
                    SecurityEventSeverity.INFORMATIONAL
                ).forEach { sev ->
                    FilterChip(
                        selected = filterSeverity == sev,
                        onClick = { filterSeverity = sev },
                        label = { Text(sev.name.take(4)) }
                    )
                }
            }

            if (events.any { !it.acknowledged }) {
                OutlinedButton(
                    onClick = { viewModel.acknowledgeAllEvents() },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Acknowledge All Events")
                }
            }

            if (visibleEvents.isEmpty()) {
                Text(
                    "No matching security events recorded.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                visibleEvents.forEach { ev ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(ev.eventType.name, style = MaterialTheme.typography.labelLarge)
                                StatusPill(
                                    label = ev.severity.name,
                                    isWarning = ev.severity == SecurityEventSeverity.HIGH || ev.severity == SecurityEventSeverity.MEDIUM,
                                    isPositive = ev.acknowledged
                                )
                            }
                            Text(ev.referenceLabel, style = MaterialTheme.typography.titleSmall)
                            Text(ev.supportingEvidence, style = MaterialTheme.typography.bodySmall)
                            Text(
                                "Source: ${ev.source.name} • ${formatTime(ev.timestampEpochMs)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (!ev.acknowledged) {
                                OutlinedButton(onClick = { viewModel.acknowledgeEvent(ev.eventId) }) {
                                    Text("Acknowledge")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatTime(epochMs: Long): String {
    return SimpleDateFormat("HH:mm:ss yyyy-MM-dd", Locale.US).format(Date(epochMs))
}
