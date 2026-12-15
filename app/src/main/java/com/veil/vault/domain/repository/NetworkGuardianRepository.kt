package com.veil.vault.domain.repository

import android.content.Intent
import com.veil.vault.domain.model.DeviceDiscoveryResult
import com.veil.vault.domain.model.DeviceTrustState
import com.veil.vault.domain.model.EventSourceType
import com.veil.vault.domain.model.GuardianBluetoothDevice
import com.veil.vault.domain.model.NearbyWifiAp
import com.veil.vault.domain.model.NetworkDevice
import com.veil.vault.domain.model.NetworkPermissionStatus
import com.veil.vault.domain.model.NetworkSecurityEvent
import com.veil.vault.domain.model.NetworkSecurityEventType
import com.veil.vault.domain.model.RouterControlStatus
import com.veil.vault.domain.model.SecurityEventSeverity
import com.veil.vault.domain.model.TrustedDevice
import com.veil.vault.domain.model.TrustedNetwork
import com.veil.vault.domain.model.WifiConnectionSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface NetworkGuardianRepository {
    fun observeTrustedNetworks(): Flow<List<TrustedNetwork>>
    fun observeTrustedDevices(): Flow<List<TrustedDevice>>
    fun observeSecurityEvents(): Flow<List<NetworkSecurityEvent>>

    suspend fun trustNetwork(snapshot: WifiConnectionSnapshot): TrustedNetwork?
    suspend fun removeTrustedNetwork(networkKey: String)
    suspend fun recordNetworkConnectionIfChanged(snapshot: WifiConnectionSnapshot)

    suspend fun markDevicesTrustState(
        deviceIds: Set<String>,
        trustState: DeviceTrustState
    )

    suspend fun trustNetworkDevices(devices: List<NetworkDevice>, associatedWithVeil: Boolean = true)
    suspend fun trustBluetoothDevices(devices: List<GuardianBluetoothDevice>, associatedWithVeil: Boolean = true)
    suspend fun untrustDevices(deviceIds: Set<String>)
    suspend fun getTrustedDeviceIds(): Set<String>

    suspend fun recordEvent(
        eventType: NetworkSecurityEventType,
        source: EventSourceType,
        referenceId: String?,
        referenceLabel: String,
        severity: SecurityEventSeverity,
        supportingEvidence: String
    )

    suspend fun acknowledgeEvent(eventId: String)
    suspend fun acknowledgeAllEvents()
}

interface NetworkPermissionRepository {
    val permissionStatus: StateFlow<NetworkPermissionStatus>
    fun refreshPermissions(): NetworkPermissionStatus
    fun requiredWifiPermissions(): Array<String>
    fun requiredBluetoothPermissions(): Array<String>
    fun openAppSettingsIntent(): Intent
    fun onPermissionResults(permissions: Map<String, Boolean>)
}

interface WifiIntelligenceRepository {
    val connectionSnapshot: StateFlow<WifiConnectionSnapshot>
    val nearbyAps: StateFlow<List<NearbyWifiAp>>
    val discoveredDevices: StateFlow<List<NetworkDevice>>
    val discoveryStatus: StateFlow<DeviceDiscoveryResult>

    suspend fun refreshConnectionInfo(): WifiConnectionSnapshot
    suspend fun scanNearbyWifiNetworks(): Result<List<NearbyWifiAp>>
    suspend fun startLocalDeviceDiscovery(): Result<List<NetworkDevice>>
    fun stopLocalDeviceDiscovery()
}

interface BluetoothIntelligenceRepository {
    val adapterEnabled: StateFlow<Boolean>
    val isScanning: StateFlow<Boolean>
    val bluetoothDevices: StateFlow<List<GuardianBluetoothDevice>>
    val discoveryStatus: StateFlow<DeviceDiscoveryResult>

    fun refreshBluetoothState()
    suspend fun startScan(): Result<Unit>
    fun stopScan()
    fun requestPairDevice(address: String): Result<Boolean>
    fun markCompanionAssociated(address: String, displayName: String?)
    fun openBluetoothSettingsIntent(): Intent
}

interface RouterIntegrationAdapter {
    val controlStatus: StateFlow<RouterControlStatus>
    suspend fun refreshRouterCapabilities(gatewayIp: String?): RouterControlStatus
    suspend fun blockClientOnRouter(device: NetworkDevice): Result<Unit>
}
