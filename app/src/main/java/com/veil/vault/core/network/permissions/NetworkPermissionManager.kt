package com.veil.vault.core.network.permissions

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.veil.vault.core.network.monitoring.SecurityEventEngine
import com.veil.vault.domain.model.EventSourceType
import com.veil.vault.domain.model.NetworkPermissionStatus
import com.veil.vault.domain.model.NetworkSecurityEventType
import com.veil.vault.domain.model.SecurityEventSeverity
import com.veil.vault.domain.repository.NetworkPermissionRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Runtime permission checker, rationale builder, and revocation detector for Wi-Fi and Bluetooth.
 *
 * Uses Android version-appropriate permissions:
 * - Wi-Fi: ACCESS_FINE_LOCATION (all supported versions for SSID/BSSID/scan results),
 *   NEARBY_WIFI_DEVICES (API 33+), ACCESS_LOCAL_NETWORK (API 37+).
 * - Bluetooth: BLUETOOTH_SCAN + BLUETOOTH_CONNECT (API 31+, neverForLocation) or
 *   ACCESS_FINE_LOCATION (API 26..30).
 */
@Singleton
class NetworkPermissionManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val securityEventEngine: SecurityEventEngine
) : NetworkPermissionRepository {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _permissionStatus = MutableStateFlow(computeStatus())
    override val permissionStatus: StateFlow<NetworkPermissionStatus> = _permissionStatus.asStateFlow()

    private var previouslyWifiGranted: Boolean? = null
    private var previouslyBtGranted: Boolean? = null

    override fun refreshPermissions(): NetworkPermissionStatus {
        val current = computeStatus()
        detectRevocations(current)
        _permissionStatus.value = current
        return current
    }

    override fun requiredWifiPermissions(): Array<String> {
        val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.NEARBY_WIFI_DEVICES)
        }
        if (Build.VERSION.SDK_INT > 36) {
            perms.add(Manifest.permission.ACCESS_LOCAL_NETWORK)
        }
        return perms.toTypedArray()
    }

    override fun requiredBluetoothPermissions(): Array<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    override fun openAppSettingsIntent(): Intent {
        return Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    override fun onPermissionResults(permissions: Map<String, Boolean>) {
        val current = refreshPermissions()
        val denied = permissions.filterValues { !it }.keys
        if (denied.isNotEmpty() && (!current.wifiPermissionsGranted || !current.bluetoothScanGranted)) {
            scope.launch {
                securityEventEngine.emit(
                    eventType = NetworkSecurityEventType.PERMISSION_REVOKED,
                    source = EventSourceType.SYSTEM_PERMISSIONS,
                    referenceId = denied.sorted().joinToString(","),
                    referenceLabel = "Runtime Permission Denied",
                    severity = SecurityEventSeverity.LOW,
                    evidence = "User denied or withheld: ${denied.joinToString(", ")}"
                )
            }
        }
    }

    private fun detectRevocations(current: NetworkPermissionStatus) {
        val prevWifi = previouslyWifiGranted
        if (prevWifi == true && !current.wifiPermissionsGranted) {
            scope.launch {
                securityEventEngine.emit(
                    eventType = NetworkSecurityEventType.PERMISSION_REVOKED,
                    source = EventSourceType.SYSTEM_PERMISSIONS,
                    referenceId = "wifi_permissions",
                    referenceLabel = "Wi-Fi Inspection Permission Revoked",
                    severity = SecurityEventSeverity.MEDIUM,
                    evidence = "Missing Wi-Fi permissions: ${current.wifiMissingPermissions.joinToString(", ")}"
                )
            }
        }
        previouslyWifiGranted = current.wifiPermissionsGranted

        val btGrantedNow = current.bluetoothScanGranted && current.bluetoothConnectGranted
        val prevBt = previouslyBtGranted
        if (prevBt == true && !btGrantedNow) {
            scope.launch {
                securityEventEngine.emit(
                    eventType = NetworkSecurityEventType.PERMISSION_REVOKED,
                    source = EventSourceType.SYSTEM_PERMISSIONS,
                    referenceId = "bluetooth_permissions",
                    referenceLabel = "Bluetooth Permission Revoked",
                    severity = SecurityEventSeverity.MEDIUM,
                    evidence = "Missing Bluetooth permissions: ${current.bluetoothMissingPermissions.joinToString(", ")}"
                )
            }
        }
        previouslyBtGranted = btGrantedNow
    }

    private fun computeStatus(): NetworkPermissionStatus {
        val wifiMissing = requiredWifiPermissions().filter { !isGranted(it) }
        val localNetGranted = if (Build.VERSION.SDK_INT > 36) {
            isGranted(Manifest.permission.ACCESS_LOCAL_NETWORK)
        } else {
            true
        }

        val btScanGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            isGranted(Manifest.permission.BLUETOOTH_SCAN)
        } else {
            isGranted(Manifest.permission.ACCESS_FINE_LOCATION) ||
                isGranted(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        val btConnectGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            isGranted(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            true
        }
        val btMissing = requiredBluetoothPermissions().filter { !isGranted(it) }

        return NetworkPermissionStatus(
            wifiPermissionsGranted = wifiMissing.isEmpty(),
            wifiMissingPermissions = wifiMissing,
            localNetworkPermissionGranted = localNetGranted,
            bluetoothScanGranted = btScanGranted,
            bluetoothConnectGranted = btConnectGranted,
            bluetoothMissingPermissions = btMissing,
            wifiRationaleSummary = "Wi-Fi & local discovery require Location / Nearby Wi-Fi permissions because " +
                "Android classifies Wi-Fi SSIDs, BSSIDs, and scan results as location-sensitive. VEIL never " +
                "tracks or stores your GPS coordinates.",
            bluetoothRationaleSummary = "Bluetooth Guardian requests Nearby Devices (BLUETOOTH_SCAN / BLUETOOTH_CONNECT " +
                "with neverForLocation on Android 12+, or Location on Android 6-11) strictly to list paired and " +
                "nearby BLE/Classic radios."
        )
    }

    private fun isGranted(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }
}
