package com.veil.vault.core.network.monitoring

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.veil.vault.core.security.SecurityAuditLogger
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

data class RadioExposureState(
    val wifiEnabled: Boolean = false,
    val bluetoothEnabled: Boolean = false,
    val locationEnabled: Boolean = false,
    val appHasLocationPermission: Boolean = false
) {
    val anyExposureActive: Boolean
        get() = wifiEnabled || bluetoothEnabled || locationEnabled

    fun buildWarningMessage(): String? {
        val activeItems = buildList {
            if (wifiEnabled) add("Wi-Fi")
            if (bluetoothEnabled) add("Bluetooth")
            if (locationEnabled) add("System Location")
        }
        if (activeItems.isEmpty()) return null
        val joined = when (activeItems.size) {
            1 -> activeItems[0]
            2 -> "${activeItems[0]} and ${activeItems[1]}"
            else -> "${activeItems[0]}, ${activeItems[1]}, and ${activeItems[2]}"
        }
        val verb = if (activeItems.size == 1) "is" else "are"
        val locNote = if (locationEnabled) {
            " Android prevents apps from toggling system Location off directly—tap Location Settings to turn it off."
        } else {
            ""
        }
        val autoRevokeNote = if (appHasLocationPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            " App Location permission will auto-revoke on close."
        } else {
            ""
        }
        return "$joined $verb turned on.$locNote$autoRevokeNote"
    }
}

/**
 * Monitors device Wi-Fi, Bluetooth, and System Location enabled states on launch/resume,
 * and schedules automatic self-revocation of Location runtime permissions on Android 13+.
 */
@Singleton
class RadioExposureMonitor @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val _state = MutableStateFlow(readCurrentState())
    val state: StateFlow<RadioExposureState> = _state.asStateFlow()

    init {
        registerRadioStateReceiver()
    }

    fun refreshRadioStates(): RadioExposureState {
        val current = readCurrentState()
        _state.value = current
        return current
    }

    /**
     * Automatically queues OS revocation of granted Location permissions on Android 13+ (API 33+)
     * when the app backgrounds or locks, so Location access is never retained unnecessarily.
     * Normal Android apps cannot toggle the device-wide system GPS switch off programmatically.
     */
    fun scheduleAutoRevokeLocationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val grantedToRevoke = listOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ).filter { perm ->
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
        if (grantedToRevoke.isEmpty()) return false
        return runCatching {
            context.revokeSelfPermissionsOnKill(grantedToRevoke)
            SecurityAuditLogger.event("Privacy", "Scheduled auto-revocation of Location permissions on process stop")
            true
        }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    private fun readCurrentState(): RadioExposureState {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val wifiOn = runCatching { wm?.isWifiEnabled == true }.getOrDefault(false)

        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val btOn = runCatching { btManager?.adapter?.isEnabled == true }.getOrDefault(false)

        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        val locOn = runCatching { lm != null && LocationManagerCompat.isLocationEnabled(lm) }.getOrDefault(false)

        val hasFine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        return RadioExposureState(
            wifiEnabled = wifiOn,
            bluetoothEnabled = btOn,
            locationEnabled = locOn,
            appHasLocationPermission = hasFine || hasCoarse
        )
    }

    private fun registerRadioStateReceiver() {
        val filter = IntentFilter().apply {
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(LocationManager.MODE_CHANGED_ACTION)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                refreshRadioStates()
            }
        }
        runCatching {
            ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        }
    }
}
