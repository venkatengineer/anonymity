package com.veil.vault.domain.repository

import android.content.Intent
import kotlinx.coroutines.flow.StateFlow

enum class WifiSecurityLevel {
    WPA3_OR_SAE,
    WPA2_OR_PSK,
    ENTERPRISE_EAP,
    OPEN_OR_UNENCRYPTED,
    UNKNOWN
}

data class WifiNetworkStatus(
    val isWifiConnected: Boolean = false,
    val isCellularConnected: Boolean = false,
    val isVpnActive: Boolean = false,
    val ssidOrLabel: String = "Not connected",
    val bssid: String? = null,
    val securityLevel: WifiSecurityLevel = WifiSecurityLevel.UNKNOWN,
    val isApprovedNetwork: Boolean = false,
    val unexpectedChangeWarning: String? = null,
    val hasLocationPermission: Boolean = false
)

data class BluetoothDeviceInfo(
    val name: String,
    val addressMasked: String,
    val isConnected: Boolean
)

data class NetworkSecuritySnapshot(
    val wifi: WifiNetworkStatus = WifiNetworkStatus(),
    val approvedWifiNames: Set<String> = emptySet(),
    val bluetoothEnabled: Boolean = false,
    val hasBluetoothPermission: Boolean = false,
    val bondedBluetoothDevices: List<BluetoothDeviceInfo> = emptyList(),
    val platformLimitationNote: String = ""
)

interface NetworkSecurityManager {
    val state: StateFlow<NetworkSecuritySnapshot>

    fun refreshStatus()
    fun approveCurrentWifiNetwork(ssid: String)
    fun removeApprovedWifiNetwork(ssid: String)
    fun clearUnexpectedWarning()
    fun openWifiSystemSettingsIntent(): Intent
    fun openBluetoothSystemSettingsIntent(): Intent
}
