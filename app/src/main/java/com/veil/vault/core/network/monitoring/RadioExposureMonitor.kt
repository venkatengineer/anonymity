package com.veil.vault.core.network.monitoring

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

data class RadioExposureState(
    val wifiEnabled: Boolean = false,
    val bluetoothEnabled: Boolean = false
) {
    val anyRadioEnabled: Boolean
        get() = wifiEnabled || bluetoothEnabled

    fun buildWarningMessage(): String? {
        return when {
            wifiEnabled && bluetoothEnabled ->
                "Wi-Fi and Bluetooth are turned on. Nearby radios can broadcast metadata unless disabled."
            wifiEnabled ->
                "Wi-Fi is turned on. Nearby access points and LAN hosts can observe your wireless interface."
            bluetoothEnabled ->
                "Bluetooth is turned on. Your device radio may be discoverable or reachable by nearby devices."
            else -> null
        }
    }
}

/**
 * Monitors device Wi-Fi and Bluetooth radio enabled states using normal Android APIs
 * without requiring location or nearby-device runtime permissions on launch.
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

    @SuppressLint("MissingPermission")
    private fun readCurrentState(): RadioExposureState {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val wifiOn = runCatching { wm?.isWifiEnabled == true }.getOrDefault(false)

        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val btOn = runCatching { btManager?.adapter?.isEnabled == true }.getOrDefault(false)

        return RadioExposureState(
            wifiEnabled = wifiOn,
            bluetoothEnabled = btOn
        )
    }

    private fun registerRadioStateReceiver() {
        val filter = IntentFilter().apply {
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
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
