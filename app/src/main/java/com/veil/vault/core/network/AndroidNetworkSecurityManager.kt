package com.veil.vault.core.network

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.veil.vault.domain.repository.BluetoothDeviceInfo
import com.veil.vault.domain.repository.NetworkSecurityManager
import com.veil.vault.domain.repository.NetworkSecuritySnapshot
import com.veil.vault.domain.repository.WifiNetworkStatus
import com.veil.vault.domain.repository.WifiSecurityLevel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Wi-Fi and Bluetooth security visibility manager.
 *
 * Respects all Android OS restrictions:
 * - Never claims to block unknown Wi-Fi devices or router connections.
 * - Requests/checks Bluetooth permissions only when inspecting Bluetooth state.
 * - Uses system Settings intents where Android restricts programmatic changes.
 */
@Singleton
class AndroidNetworkSecurityManager @Inject constructor(
    @ApplicationContext private val context: Context
) : NetworkSecurityManager {

    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val _state = MutableStateFlow(
        NetworkSecuritySnapshot(
            platformLimitationNote = PLATFORM_LIMITATION_SUMMARY
        )
    )
    override val state: StateFlow<NetworkSecuritySnapshot> = _state.asStateFlow()

    private var lastObservedWifiSsid: String? = null
    private var lastObservedBssid: String? = null

    init {
        registerConnectivityWatcher()
        refreshStatus()
    }

    override fun refreshStatus() {
        val approved = prefs.getStringSet(KEY_APPROVED_WIFIS, emptySet())?.toSet() ?: emptySet()
        val wifiStatus = inspectWifi(approved)
        val (btEnabled, hasBtPerm, btDevices) = inspectBluetooth()

        _state.value = _state.value.copy(
            wifi = wifiStatus,
            approvedWifiNames = approved,
            bluetoothEnabled = btEnabled,
            hasBluetoothPermission = hasBtPerm,
            bondedBluetoothDevices = btDevices,
            platformLimitationNote = PLATFORM_LIMITATION_SUMMARY
        )
    }

    override fun approveCurrentWifiNetwork(ssid: String) {
        val clean = sanitizeSsid(ssid)
        if (clean.isBlank() || clean == "<unknown ssid>") return
        val updated = (prefs.getStringSet(KEY_APPROVED_WIFIS, emptySet()) ?: emptySet())
            .toMutableSet()
            .apply { add(clean) }
        prefs.edit().putStringSet(KEY_APPROVED_WIFIS, updated).apply()
        refreshStatus()
    }

    override fun removeApprovedWifiNetwork(ssid: String) {
        val updated = (prefs.getStringSet(KEY_APPROVED_WIFIS, emptySet()) ?: emptySet())
            .toMutableSet()
            .apply { remove(ssid) }
        prefs.edit().putStringSet(KEY_APPROVED_WIFIS, updated).apply()
        refreshStatus()
    }

    override fun clearUnexpectedWarning() {
        _state.value = _state.value.copy(
            wifi = _state.value.wifi.copy(unexpectedChangeWarning = null)
        )
    }

    override fun openWifiSystemSettingsIntent(): Intent {
        return Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    override fun openBluetoothSystemSettingsIntent(): Intent {
        return Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun wipePreferences() {
        prefs.edit().clear().commit()
        lastObservedWifiSsid = null
        lastObservedBssid = null
        _state.value = NetworkSecuritySnapshot(platformLimitationNote = PLATFORM_LIMITATION_SUMMARY)
    }

    @Suppress("DEPRECATION")
    private fun inspectWifi(approvedNetworks: Set<String>): WifiNetworkStatus {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return WifiNetworkStatus()
        val activeNetwork = cm.activeNetwork
        val caps = activeNetwork?.let { cm.getNetworkCapabilities(it) }

        val isWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val isCellular = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        val isVpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        val hasLocPerm = hasLocationOrNearbyWifiPermission()

        if (!isWifi) {
            return WifiNetworkStatus(
                isWifiConnected = false,
                isCellularConnected = isCellular,
                isVpnActive = isVpn,
                ssidOrLabel = if (isCellular) "Cellular Data" else "Offline / No Wi-Fi",
                hasLocationPermission = hasLocPerm
            )
        }

        val wifiInfo: WifiInfo? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            caps?.transportInfo as? WifiInfo
        } else {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            wm?.connectionInfo
        }

        val rawSsid = if (hasLocPerm) sanitizeSsid(wifiInfo?.ssid.orEmpty()) else ""
        val label = when {
            rawSsid.isNotBlank() && rawSsid != "<unknown ssid>" -> rawSsid
            hasLocPerm -> "Connected Wi-Fi (SSID hidden)"
            else -> "Connected Wi-Fi (grant Location permission to inspect SSID)"
        }
        val bssid = if (hasLocPerm) wifiInfo?.bssid else null
        val secLevel = resolveWifiSecurityLevel(wifiInfo)
        val isApproved = rawSsid.isNotBlank() && rawSsid in approvedNetworks

        var warning: String? = null
        if (rawSsid.isNotBlank() && lastObservedWifiSsid != null) {
            if (lastObservedWifiSsid != rawSsid) {
                warning = "Wi-Fi network changed from '$lastObservedWifiSsid' to '$rawSsid'."
            } else if (bssid != null && lastObservedBssid != null && bssid != lastObservedBssid) {
                warning = "Access point BSSID changed for '$rawSsid' (possible rogue AP or roaming)."
            }
        }
        if (secLevel == WifiSecurityLevel.OPEN_OR_UNENCRYPTED) {
            warning = (warning?.plus(" ") ?: "") +
                "Current Wi-Fi appears unencrypted/open. Enable VPN or switch to WPA2/WPA3."
        }
        if (rawSsid.isNotBlank()) {
            lastObservedWifiSsid = rawSsid
            lastObservedBssid = bssid
        }

        return WifiNetworkStatus(
            isWifiConnected = true,
            isCellularConnected = isCellular,
            isVpnActive = isVpn,
            ssidOrLabel = label,
            bssid = bssid,
            securityLevel = secLevel,
            isApprovedNetwork = isApproved,
            unexpectedChangeWarning = warning,
            hasLocationPermission = hasLocPerm
        )
    }

    private fun resolveWifiSecurityLevel(info: WifiInfo?): WifiSecurityLevel {
        if (info == null) return WifiSecurityLevel.UNKNOWN
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return when (info.currentSecurityType) {
                WifiInfo.SECURITY_TYPE_SAE,
                WifiInfo.SECURITY_TYPE_OWE -> WifiSecurityLevel.WPA3_OR_SAE
                WifiInfo.SECURITY_TYPE_PSK -> WifiSecurityLevel.WPA2_OR_PSK
                WifiInfo.SECURITY_TYPE_EAP,
                WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE,
                WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE_192_BIT -> WifiSecurityLevel.ENTERPRISE_EAP
                WifiInfo.SECURITY_TYPE_OPEN,
                WifiInfo.SECURITY_TYPE_WEP -> WifiSecurityLevel.OPEN_OR_UNENCRYPTED
                else -> WifiSecurityLevel.UNKNOWN
            }
        }
        return WifiSecurityLevel.UNKNOWN
    }

    @SuppressLint("MissingPermission")
    private fun inspectBluetooth(): Triple<Boolean, Boolean, List<BluetoothDeviceInfo>> {
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter: BluetoothAdapter? = btManager?.adapter
        val hasPerm = hasBluetoothConnectPermission()
        if (adapter == null) {
            return Triple(false, hasPerm, emptyList())
        }
        val enabled = adapter.isEnabled
        if (!hasPerm) {
            return Triple(enabled, false, emptyList())
        }
        val devices = try {
            adapter.bondedDevices?.map { dev ->
                BluetoothDeviceInfo(
                    name = dev.name ?: "Unnamed Device",
                    addressMasked = maskAddress(dev.address),
                    isConnected = isBluetoothDeviceConnected(dev)
                )
            } ?: emptyList()
        } catch (_: SecurityException) {
            emptyList()
        }
        return Triple(enabled, true, devices)
    }

    private fun isBluetoothDeviceConnected(device: BluetoothDevice): Boolean {
        return try {
            val method = device.javaClass.getMethod("isConnected")
            (method.invoke(device) as? Boolean) ?: false
        } catch (_: Exception) {
            false
        }
    }

    private fun hasBluetoothConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun hasLocationOrNearbyWifiPermission(): Boolean {
        val fineLoc = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val nearbyWifi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.NEARBY_WIFI_DEVICES
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            false
        }
        return fineLoc || nearbyWifi
    }

    private fun registerConnectivityWatcher() {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        try {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = refreshStatus()
                override fun onLost(network: Network) = refreshStatus()
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = refreshStatus()
            })
        } catch (_: Exception) {
        }
    }

    private fun sanitizeSsid(raw: String): String = raw.trim().removePrefix("\"").removeSuffix("\"")

    private fun maskAddress(addr: String?): String {
        if (addr.isNullOrBlank() || addr.length < 8) return "Hidden"
        return "**:**:**:${addr.takeLast(5)}"
    }

    companion object {
        private const val PREFS_NAME = "veil_network_prefs"
        private const val KEY_APPROVED_WIFIS = "approved_wifi_ssids"
        private const val PLATFORM_LIMITATION_SUMMARY =
            "Android restricts normal apps from blocking unknown Wi-Fi devices, altering router firewalls, " +
                "or forcing system Bluetooth off on Android 13+. Use system settings and cryptographic peer " +
                "authentication rather than trusting SSIDs, MAC addresses, or Bluetooth names."
    }
}
