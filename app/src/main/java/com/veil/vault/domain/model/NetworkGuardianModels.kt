package com.veil.vault.domain.model

/**
 * Trust classification for discovered Wi-Fi LAN peers and Bluetooth devices.
 * Newly discovered devices ALWAYS start as [UNKNOWN] until explicitly approved by the user.
 */
enum class DeviceTrustState {
    UNKNOWN,
    TRUSTED,
    UNTRUSTED_FLAGGED
}

enum class GuardianDeviceCategory {
    ROUTER_GATEWAY,
    COMPUTE_HOST,
    PRINTER_OR_PERIPHERAL,
    MEDIA_OR_CAST,
    MOBILE_OR_IOT,
    AUDIO_OR_WEARABLE,
    UNKNOWN
}

enum class DiscoveryMethod {
    NSD_MDNS,
    ARP_NEIGHBOR,
    SUBNET_PROBE,
    GATEWAY_CHECK,
    BLE_SCAN,
    CLASSIC_DISCOVERY,
    BONDED_ADAPTER
}

enum class GuardianBluetoothType {
    CLASSIC,
    BLE,
    DUAL,
    UNKNOWN
}

data class NetworkDevice(
    val deviceId: String,
    val displayName: String,
    val hostname: String?,
    val ipAddress: String,
    val macAddress: String?,
    val vendorName: String?,
    val category: GuardianDeviceCategory,
    val isReachable: Boolean,
    val lastSeenEpochMs: Long,
    val advertisedServices: List<String>,
    val discoveryMethod: DiscoveryMethod,
    val trustState: DeviceTrustState = DeviceTrustState.UNKNOWN
)

data class GuardianBluetoothDevice(
    val deviceId: String,
    val name: String,
    val address: String?,
    val deviceType: GuardianBluetoothType,
    val rssiDbm: Int?,
    val advertisedServices: List<String>,
    val isNearbyDiscovered: Boolean,
    val isPairedWithAndroid: Boolean,
    val isConnectedToAndroid: Boolean,
    val isAssociatedWithVeil: Boolean,
    val isCryptographicallyAuthenticated: Boolean,
    val lastDiscoveredEpochMs: Long,
    val trustState: DeviceTrustState = DeviceTrustState.UNKNOWN,
    val securityNote: String = "Identity unverified: BT names/MAC addresses can be spoofed."
)

data class NearbyWifiAp(
    val ssid: String,
    val bssid: String,
    val capabilities: String,
    val frequencyMhz: Int,
    val levelDbm: Int,
    val securityLabel: String
)

data class TrustedDevice(
    val deviceId: String,
    val source: EventSourceType,
    val label: String,
    val hardwareOrIpIdentifier: String,
    val secondaryIdentifier: String?,
    val vendorOrType: String?,
    val trustedAtEpochMs: Long,
    val lastSeenEpochMs: Long,
    val associatedWithVeil: Boolean,
    val cryptoDeviceId: String? = null
)

data class TrustedNetwork(
    val networkKey: String,
    val ssid: String,
    val bssid: String?,
    val gatewayIp: String?,
    val securityLabel: String,
    val trustedAtEpochMs: Long,
    val lastConnectedEpochMs: Long,
    val connectionCount: Int
)

data class DeviceDiscoveryResult(
    val source: EventSourceType,
    val inProgress: Boolean = false,
    val startedAtEpochMs: Long? = null,
    val completedAtEpochMs: Long? = null,
    val discoveredNetworkDevices: List<NetworkDevice> = emptyList(),
    val discoveredBluetoothDevices: List<GuardianBluetoothDevice> = emptyList(),
    val nearbyWifiAps: List<NearbyWifiAp> = emptyList(),
    val notes: String? = null,
    val errorMessage: String? = null
)

enum class EventSourceType {
    WIFI,
    BLUETOOTH,
    SYSTEM_PERMISSIONS,
    ROUTER
}

enum class NetworkSecurityEventType {
    NEW_WIFI_DEVICE_DISCOVERED,
    UNKNOWN_DEVICE_DETECTED,
    TRUSTED_DEVICE_DETECTED,
    WIFI_NETWORK_CHANGED,
    GATEWAY_CHANGED,
    BLUETOOTH_DEVICE_DISCOVERED,
    NEW_BLUETOOTH_PAIRING,
    BLUETOOTH_CONNECTION_CHANGED,
    PERMISSION_REVOKED,
    DISCOVERY_FAILED
}

enum class SecurityEventSeverity {
    INFORMATIONAL,
    LOW,
    MEDIUM,
    HIGH
}

data class NetworkSecurityEvent(
    val eventId: String,
    val eventType: NetworkSecurityEventType,
    val timestampEpochMs: Long,
    val source: EventSourceType,
    val referenceId: String?,
    val referenceLabel: String,
    val severity: SecurityEventSeverity,
    val supportingEvidence: String,
    val acknowledged: Boolean = false
)

data class WifiConnectionSnapshot(
    val isConnected: Boolean = false,
    val isVpnActive: Boolean = false,
    val ssid: String? = null,
    val ssidStatusLabel: String = "Not connected",
    val bssid: String? = null,
    val localIpAddress: String? = null,
    val subnetPrefixLength: Int? = null,
    val gatewayIp: String? = null,
    val dnsServers: List<String> = emptyList(),
    val linkSpeedMbps: Int? = null,
    val frequencyMhz: Int? = null,
    val securityLabel: String = "UNKNOWN",
    val isTrustedNetwork: Boolean = false,
    val locationServicesEnabled: Boolean = false
)

data class NetworkPermissionStatus(
    val wifiPermissionsGranted: Boolean = false,
    val wifiMissingPermissions: List<String> = emptyList(),
    val localNetworkPermissionGranted: Boolean = true,
    val bluetoothScanGranted: Boolean = false,
    val bluetoothConnectGranted: Boolean = false,
    val bluetoothMissingPermissions: List<String> = emptyList(),
    val wifiRationaleSummary: String = "",
    val bluetoothRationaleSummary: String = ""
)

data class RouterControlStatus(
    val isSupportedRouterConnected: Boolean = false,
    val summary: String,
    val fallbackGuidance: String
)
