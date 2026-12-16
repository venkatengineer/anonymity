package com.veil.vault.feature.vpn

import android.app.Activity
import android.content.Intent
import android.provider.Settings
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.veil.vault.core.vpn.FreeDnsResolver
import com.veil.vault.domain.repository.VpnConnectionState
import com.veil.vault.domain.repository.VpnProfileInput
import com.veil.vault.ui.components.SecurityNoticeCard
import com.veil.vault.ui.components.StatusPill
import com.veil.vault.ui.components.VeilContextualProgress
import com.veil.vault.ui.components.VeilTopBar

@Composable
fun VpnDashboardScreen(
    viewModel: VpnViewModel,
    onBack: () -> Unit
) {
    val status by viewModel.status.collectAsStateWithLifecycle()
    val freeDnsStatus by viewModel.freeDnsStatus.collectAsStateWithLifecycle()
    val selectedResolver by viewModel.selectedFreeDnsResolver.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var showPasteConfigDialog by remember { mutableStateOf(false) }
    var pendingFreeDnsPerm by remember { mutableStateOf(false) }

    val vpnPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val isDnsGrant = pendingFreeDnsPerm
        pendingFreeDnsPerm = false
        viewModel.onSystemDialogResult(
            granted = result.resultCode == Activity.RESULT_OK,
            retryConnect = !isDnsGrant,
            startFreeDnsAfterGrant = isDnsGrant
        )
    }

    val importConfFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        viewModel.onSystemDialogResult(granted = true, retryConnect = false)
        if (uri != null) {
            viewModel.importWgQuickFromUri(uri)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.refreshFlags()
    }

    var profileName by remember(status.profile?.profileName) {
        mutableStateOf(status.profile?.profileName ?: "Trusted WireGuard Endpoint")
    }
    var endpoint by remember(status.profile?.endpointHostPort) {
        mutableStateOf(status.profile?.endpointHostPort ?: "")
    }
    var serverPubKey by remember(status.profile?.serverPublicKey) {
        mutableStateOf(status.profile?.serverPublicKey ?: "")
    }
    var clientPrivKey by remember { mutableStateOf("") }
    var clientPubPreview by remember(status.profile?.clientPublicKey) {
        mutableStateOf(status.profile?.clientPublicKey ?: "Generate or enter private key")
    }
    var clientIp by remember(status.profile?.clientAddressCidr) {
        mutableStateOf(status.profile?.clientAddressCidr ?: "10.8.0.2/32")
    }
    var dnsServers by remember(status.profile?.dnsServers) {
        mutableStateOf(status.profile?.dnsServers ?: "10.8.0.1")
    }
    var allowedIps by remember(status.profile?.allowedIps) {
        mutableStateOf(status.profile?.allowedIps ?: "0.0.0.0/0, ::/0")
    }

    Scaffold(
        topBar = {
            VeilTopBar(
                title = "VPN & Network Protection",
                subtitle = "WireGuard Android Tunnel",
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
            // Built-in Free Encrypted DNS VPN Shield (zero account / zero cost)
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (status.state == VpnConnectionState.CONNECTING || status.state == VpnConnectionState.RECONNECTING) {
                        VeilContextualProgress(label = "Negotiating WireGuard tunnel...")
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Free Encrypted DNS VPN Shield", style = MaterialTheme.typography.titleMedium)
                        StatusPill(
                            label = if (freeDnsStatus.isActive) "DNS SHIELD ON" else "OFF",
                            isPositive = freeDnsStatus.isActive
                        )
                    }
                    Text(
                        text = "Built-in free Android VpnService using DNS-over-TLS (Quad9 / Cloudflare) with zero account or API key required. " +
                            "Encrypts DNS lookups only (external IP is NOT masked; use WireGuard below for full-tunnel VPN).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FreeDnsResolver.entries.forEach { res ->
                            FilterChip(
                                selected = selectedResolver == res,
                                onClick = { viewModel.selectFreeDnsResolver(res) },
                                label = { Text(if (res == FreeDnsResolver.QUAD9) "Quad9 (9.9.9.9)" else "Cloudflare (1.1.1.1)") }
                            )
                        }
                    }
                    if (freeDnsStatus.isActive) {
                        Text(
                            text = "Resolver: ${freeDnsStatus.resolver.displayName} • Encrypted Queries: ${freeDnsStatus.forwardedQueries}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (!freeDnsStatus.errorMessage.isNullOrBlank()) {
                        Text(
                            text = freeDnsStatus.errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    if (status.state == VpnConnectionState.CONNECTING || status.state == VpnConnectionState.RECONNECTING) {
                        VeilContextualProgress(label = "Negotiating WireGuard tunnel...")
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                val intent = viewModel.prepareVpnPermission()
                                if (intent != null) {
                                    pendingFreeDnsPerm = true
                                    viewModel.onLaunchingSystemDialog()
                                    vpnPermLauncher.launch(intent)
                                } else {
                                    viewModel.startFreeDnsShield()
                                }
                            },
                            enabled = !freeDnsStatus.isActive,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Enable Free DNS Shield")
                        }
                        OutlinedButton(
                            onClick = { viewModel.stopFreeDnsShield() },
                            enabled = freeDnsStatus.isActive,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Stop Shield")
                        }
                    }
                }
            }

            // Status summary card
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (status.state == VpnConnectionState.CONNECTING || status.state == VpnConnectionState.RECONNECTING) {
                        VeilContextualProgress(label = "Negotiating WireGuard tunnel...")
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Tunnel Status", style = MaterialTheme.typography.titleMedium)
                        StatusPill(
                            label = status.state.name,
                            isPositive = status.isTrafficProtected,
                            isWarning = status.state == VpnConnectionState.UNEXPECTEDLY_DISCONNECTED ||
                                status.state == VpnConnectionState.ERROR
                        )
                    }

                    Text(
                        text = "VPN Permission: ${if (status.permissionGranted) "GRANTED" else "REQUIRED"} • " +
                            "Configuration: ${if (status.profile?.isConfigured == true) "CONFIGURED" else "MISSING"}",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Text(
                        text = "Endpoint: ${status.profile?.endpointHostPort ?: "Not configured"} • " +
                            "Transport: ${status.activeUnderlyingTransport}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "TUN Interface: ${if (status.hasActiveTunnelInterface) "ACTIVE" else "DOWN"} • " +
                            "Handshake: ${if (status.handshakeVerified) "VERIFIED" else "AWAITING PEER"}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "Duration: ${status.connectionDurationSeconds}s • " +
                            "Rx ${status.rxBytes} B / Tx ${status.txBytes} B",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Text(
                        text = "DNS Leak Guard: ${status.dnsProtectionActive} • IPv6 Tunnel: ${status.ipv6CoveredByTunnel}",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Text(
                        text = "OS Always-on: ${status.osAlwaysOnEnabled} • OS Lockdown: ${status.osLockdownEnabled}",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Text(
                        text = if (status.isTrafficProtected) {
                            "TUN interface is active through WireGuard."
                        } else {
                            "Traffic is NOT protected by VEIL VPN."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (status.isTrafficProtected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        }
                    )
                    if (!status.errorMessage.isNullOrBlank()) {
                        Text(
                            text = "Last error: ${status.errorMessage.orEmpty()}",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            // Connect / Disconnect / Reconnect buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        val intent = viewModel.prepareVpnPermission()
                        if (intent != null) {
                            viewModel.onLaunchingSystemDialog()
                            vpnPermLauncher.launch(intent)
                        } else {
                            viewModel.connect()
                        }
                    },
                    enabled = status.profile?.isConfigured == true &&
                        status.state != VpnConnectionState.CONNECTED &&
                        status.state != VpnConnectionState.CONNECTING,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Connect")
                }
                OutlinedButton(
                    onClick = { viewModel.disconnect() },
                    enabled = status.state == VpnConnectionState.CONNECTED ||
                        status.state == VpnConnectionState.CONNECTING ||
                        status.state == VpnConnectionState.RECONNECTING,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Disconnect")
                }
                OutlinedButton(
                    onClick = { viewModel.reconnect() },
                    enabled = status.profile?.isConfigured == true,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Reconnect")
                }
            }

            // Import / Remove Configuration buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        viewModel.onLaunchingSystemDialog()
                        importConfFileLauncher.launch(arrayOf("text/*", "application/octet-stream", "*/*"))
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Import .conf")
                }
                OutlinedButton(
                    onClick = { showPasteConfigDialog = true },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Paste Config")
                }
                if (status.profile?.isConfigured == true) {
                    OutlinedButton(
                        onClick = { viewModel.removeConfiguration() },
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Remove")
                    }
                }
            }

            OutlinedButton(
                onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_VPN_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Open Android Always-on & Lockdown VPN Settings")
            }

            SecurityNoticeCard(
                title = "Encryption vs. Anonymity & Real Server Requirement",
                body = "WireGuard encrypts traffic to your configured endpoint and routes DNS through the tunnel when specified. " +
                    "A real WireGuard server endpoint and keys are required—VEIL never fakes a connection or invents keys. " +
                    "VPN is not absolute anonymity: your VPN provider can observe destination IPs and timestamps."
            )

            Text("Manual WireGuard Configuration", style = MaterialTheme.typography.titleMedium)

            OutlinedTextField(
                value = profileName,
                onValueChange = { profileName = it },
                label = { Text("Profile Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = endpoint,
                onValueChange = { endpoint = it },
                label = { Text("Trusted Server Endpoint (host:port)") },
                placeholder = { Text("vpn.example.org:51820") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = serverPubKey,
                onValueChange = { serverPubKey = it },
                label = { Text("Server Public Key (Base64)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = clientPrivKey,
                onValueChange = { clientPrivKey = it },
                label = { Text("Client Private Key (encrypted at rest)") },
                placeholder = { Text("Tap Generate Keypair or paste Base64 key") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                text = "Client Public Key: $clientPubPreview",
                style = MaterialTheme.typography.labelMedium
            )
            OutlinedButton(
                onClick = {
                    val (priv, pub) = viewModel.generateKeyPair()
                    clientPrivKey = priv
                    clientPubPreview = pub
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Generate Curve25519 Client Keypair")
            }
            OutlinedTextField(
                value = clientIp,
                onValueChange = { clientIp = it },
                label = { Text("Client Tunnel IP CIDR") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = dnsServers,
                onValueChange = { dnsServers = it },
                label = { Text("Tunnel DNS Servers (leak protection)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = allowedIps,
                onValueChange = { allowedIps = it },
                label = { Text("AllowedIPs (IPv4 + IPv6 full tunnel)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            if (!message.isNullOrBlank()) {
                Text(
                    text = message.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Button(
                onClick = {
                    viewModel.saveProfile(
                        VpnProfileInput(
                            profileName = profileName,
                            endpointHostPort = endpoint,
                            serverPublicKey = serverPubKey,
                            clientPrivateKey = clientPrivKey,
                            clientAddressCidr = clientIp,
                            dnsServers = dnsServers,
                            allowedIps = allowedIps
                        )
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Encrypt & Save WireGuard Profile")
            }
        }
    }

    if (showPasteConfigDialog) {
        var rawConfigText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPasteConfigDialog = false },
            title = { Text("Import WireGuard Configuration") },
            text = {
                OutlinedTextField(
                    value = rawConfigText,
                    onValueChange = { rawConfigText = it },
                    label = { Text("Paste wg-quick .conf text") },
                    minLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    val text = rawConfigText
                    rawConfigText = ""
                    showPasteConfigDialog = false
                    viewModel.importWgQuickText("Imported Profile", text)
                }) {
                    Text("Import")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPasteConfigDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}
