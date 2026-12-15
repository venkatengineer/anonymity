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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.veil.vault.domain.repository.VpnConnectionState
import com.veil.vault.domain.repository.VpnProfileInput
import com.veil.vault.ui.components.SecurityNoticeCard
import com.veil.vault.ui.components.StatusPill
import com.veil.vault.ui.components.VeilTopBar

@Composable
fun VpnDashboardScreen(
    viewModel: VpnViewModel,
    onBack: () -> Unit
) {
    val status by viewModel.status.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val vpnPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.connect()
        }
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
                subtitle = "WireGuard Tunnel",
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
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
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
                        text = if (status.isTrafficProtected) {
                            "Traffic is routed through active WireGuard interface (DNS protected: ${status.dnsProtectionActive}, IPv6 covered: ${status.ipv6CoveredByTunnel})."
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
                    Text(
                        text = "OS Always-on VPN: ${status.osAlwaysOnEnabled} • OS Lockdown (Block without VPN): ${status.osLockdownEnabled}",
                        style = MaterialTheme.typography.labelMedium
                    )
                    if (!status.errorMessage.isNullOrBlank()) {
                        Text(
                            text = status.errorMessage.orEmpty(),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        val intent = viewModel.prepareVpnPermission()
                        if (intent != null) {
                            vpnPermLauncher.launch(intent)
                        } else {
                            viewModel.connect()
                        }
                    },
                    enabled = status.profile?.isConfigured == true && !status.isTrafficProtected,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Connect VPN")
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
                title = "Encryption vs. Anonymity",
                body = "A WireGuard VPN encrypts traffic between your device and your configured VPN endpoint, " +
                    "masks your IP address from destination sites, and routes DNS through the tunnel when configured. " +
                    "However, your VPN server provider still sees destination IPs and timestamps—VPN is NOT absolute anonymity, " +
                    "and requires a real trusted WireGuard server endpoint."
            )

            Text("WireGuard Endpoint Configuration", style = MaterialTheme.typography.titleMedium)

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
}
