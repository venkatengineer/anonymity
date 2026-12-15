package com.veil.vault.feature.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.veil.vault.ui.components.SecurityNoticeCard
import com.veil.vault.ui.components.VeilTopBar

@Composable
fun BrowserSettingsScreen(
    viewModel: BrowserViewModel,
    onBack: () -> Unit,
    onSessionEnded: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val policy = state.policy

    Scaffold(
        topBar = {
            VeilTopBar(
                title = "Browser Privacy Settings",
                subtitle = "Mozilla GeckoView Ephemeral Mode",
                onBack = onBack
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            SecurityNoticeCard(
                title = "Local Privacy vs. Network Anonymity",
                body = "Private GeckoView mode isolates cookies, DOM storage, and caches in memory/ephemeral " +
                    "contexts and blocks known trackers locally. It does NOT hide your IP address or traffic " +
                    "from websites, your ISP, or network administrators without a trusted VPN."
            )

            SettingSwitchRow(
                title = "HTTPS-Only Enforcement",
                subtitle = "Upgrade or block unencrypted HTTP connections",
                checked = policy.httpsOnly,
                onCheckedChange = { viewModel.updatePolicy(policy.copy(httpsOnly = it)) }
            )

            SettingSwitchRow(
                title = "Strict Tracking Protection",
                subtitle = "Block trackers, cryptominers, fingerprinters, and strip tracking parameters",
                checked = policy.strictTrackingProtection,
                onCheckedChange = { viewModel.updatePolicy(policy.copy(strictTrackingProtection = it)) }
            )

            SettingSwitchRow(
                title = "Enable JavaScript",
                subtitle = "Disabling JavaScript hardens against web exploits at the cost of site compatibility",
                checked = policy.javaScriptEnabled,
                onCheckedChange = { viewModel.updatePolicy(policy.copy(javaScriptEnabled = it)) }
            )

            SettingSwitchRow(
                title = "Auto-Clear Session on Exit",
                subtitle = "Wipe cookies, cache, and Gecko storage when terminating session",
                checked = policy.clearDataOnExit,
                onCheckedChange = { viewModel.updatePolicy(policy.copy(clearDataOnExit = it)) }
            )

            Button(
                onClick = { viewModel.terminateAndLock(); onSessionEnded() },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("End Browser Session & Wipe Data Now")
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
