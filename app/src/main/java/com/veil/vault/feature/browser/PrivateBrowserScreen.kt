package com.veil.vault.feature.browser

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.Https
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.mozilla.geckoview.GeckoView

@Composable
fun PrivateBrowserScreen(
    viewModel: BrowserViewModel,
    onOpenBrowserSettings: () -> Unit,
    onOpenVaultUnlock: () -> Unit,
    onOpenVpn: () -> Unit,
    onOpenNetworkSecurity: () -> Unit,
    onOpenSecuritySettings: () -> Unit,
    onSessionEnded: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val activeTab = state.tabs.firstOrNull { it.tabId == state.activeTabId }
    var addressInput by remember(activeTab?.tabId, activeTab?.currentUrl) {
        mutableStateOf(activeTab?.currentUrl.orEmpty())
    }
    var menuExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.ensureStarted()
    }

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Address & navigation bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IconButton(
                    onClick = { viewModel.goBack() },
                    enabled = activeTab?.canGoBack == true
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                IconButton(
                    onClick = { viewModel.goForward() },
                    enabled = activeTab?.canGoForward == true
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Forward")
                }
                OutlinedTextField(
                    value = addressInput,
                    onValueChange = { addressInput = it },
                    singleLine = true,
                    placeholder = { Text("Search or enter URL") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Https,
                            contentDescription = null,
                            tint = if (activeTab?.isSecureHttps == true) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                        )
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Go
                    ),
                    keyboardActions = KeyboardActions(
                        onGo = { viewModel.navigate(addressInput) }
                    ),
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { viewModel.reload() }) {
                    Icon(Icons.Default.Refresh, contentDescription = "Reload")
                }
                IconButton(onClick = { viewModel.terminateAndLock(); onSessionEnded() }) {
                    Icon(
                        imageVector = Icons.Default.DeleteSweep,
                        contentDescription = "End private session and wipe browser data",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Menu")
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Unlock Private Vault") },
                            leadingIcon = { Icon(Icons.Default.EnhancedEncryption, null) },
                            onClick = { menuExpanded = false; onOpenVaultUnlock() }
                        )
                        DropdownMenuItem(
                            text = { Text("VPN & Network Protection") },
                            leadingIcon = { Icon(Icons.Default.VpnLock, null) },
                            onClick = { menuExpanded = false; onOpenVpn() }
                        )
                        DropdownMenuItem(
                            text = { Text("Wi-Fi & Bluetooth Security") },
                            leadingIcon = { Icon(Icons.Default.Security, null) },
                            onClick = { menuExpanded = false; onOpenNetworkSecurity() }
                        )
                        DropdownMenuItem(
                            text = { Text("Browser Settings") },
                            onClick = { menuExpanded = false; onOpenBrowserSettings() }
                        )
                        DropdownMenuItem(
                            text = { Text("Privacy & Security Settings") },
                            onClick = { menuExpanded = false; onOpenSecuritySettings() }
                        )
                    }
                }
            }

            // Tab strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                state.tabs.forEach { tab ->
                    FilterChip(
                        selected = tab.tabId == state.activeTabId,
                        onClick = { viewModel.selectTab(tab.tabId) },
                        label = { Text(tab.title.take(18)) },
                        trailingIcon = {
                            IconButton(onClick = { viewModel.closeTab(tab.tabId) }) {
                                Icon(Icons.Default.Close, contentDescription = "Close tab")
                            }
                        }
                    )
                }
                IconButton(onClick = { viewModel.createNewTab() }) {
                    Icon(Icons.Default.Add, contentDescription = "New private tab")
                }
            }

            if (activeTab?.isLoading == true) {
                LinearProgressIndicator(
                    progress = { (activeTab.progress.coerceIn(0, 100)) / 100f },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (!state.blockedNavigationMessage.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = state.blockedNavigationMessage.orEmpty(),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { viewModel.clearBlockedMessage() }) {
                        Text("Dismiss")
                    }
                }
            }

            // Isolated GeckoView surface
            val activeSession = viewModel.activeGeckoSession()
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (activeSession != null) {
                    AndroidView(
                        factory = { ctx ->
                            GeckoView(ctx).apply {
                                setSession(activeSession)
                            }
                        },
                        update = { view ->
                            if (view.session !== activeSession) {
                                view.releaseSession()
                                view.setSession(activeSession)
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }

    val downloadAlert = state.pendingDownloadAlert
    if (downloadAlert != null) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissDownloadAlert() },
            title = { Text("Download Blocked in Private Mode") },
            text = {
                Text(
                    "Exporting files (${downloadAlert.contentType}) places them outside VEIL's " +
                        "encrypted vault and emergency wipe guarantee. Downloads are disabled by default " +
                        "to preserve isolation."
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.dismissDownloadAlert() }) {
                    Text("OK")
                }
            }
        )
    }
}
