package com.veil.vault.domain.repository

import android.content.Intent
import kotlinx.coroutines.flow.StateFlow

enum class VpnConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    UNEXPECTEDLY_DISCONNECTED,
    ERROR
}

data class VpnProfileInput(
    val profileName: String,
    val endpointHostPort: String,
    val serverPublicKey: String,
    val clientPrivateKey: String,
    val clientAddressCidr: String,
    val dnsServers: String,
    val allowedIps: String = "0.0.0.0/0, ::/0",
    val mtu: Int = 1280
)

data class VpnProfileSummary(
    val profileName: String,
    val endpointHostPort: String,
    val serverPublicKey: String,
    val clientPublicKey: String,
    val clientAddressCidr: String,
    val dnsServers: String,
    val allowedIps: String,
    val mtu: Int,
    val isConfigured: Boolean
)

data class VpnStatusSnapshot(
    val state: VpnConnectionState = VpnConnectionState.DISCONNECTED,
    val profile: VpnProfileSummary? = null,
    val dnsProtectionActive: Boolean = false,
    val ipv6CoveredByTunnel: Boolean = false,
    val failClosedPolicyEnabled: Boolean = false,
    val osAlwaysOnEnabled: Boolean = false,
    val osLockdownEnabled: Boolean = false,
    val hasActiveTunnelInterface: Boolean = false,
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L,
    val errorMessage: String? = null
) {
    val isTrafficProtected: Boolean
        get() = state == VpnConnectionState.CONNECTED && hasActiveTunnelInterface
}

interface VpnManager {
    val status: StateFlow<VpnStatusSnapshot>

    fun generateClientKeyPairBase64(): Pair<String, String>
    suspend fun saveProfile(input: VpnProfileInput): Result<VpnProfileSummary>
    suspend fun loadSavedProfileSummary(): VpnProfileSummary?
    fun prepareVpnPermission(): Intent?
    suspend fun connect(): Result<Unit>
    suspend fun disconnect()
    suspend fun stopVpnForWipe()
    suspend fun refreshSystemVpnFlags()
}
