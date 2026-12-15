package com.veil.vault.feature.network

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.veil.vault.core.network.DeviceChallengeAuthenticator
import com.veil.vault.domain.repository.ApprovedDevice
import com.veil.vault.domain.repository.ApprovedDeviceRepository
import com.veil.vault.domain.repository.DeviceConnectionType
import com.veil.vault.domain.repository.NetworkSecurityManager
import com.veil.vault.domain.repository.NetworkSecuritySnapshot
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class NetworkAndDevicesViewModel @Inject constructor(
    private val networkSecurityManager: NetworkSecurityManager,
    private val approvedDeviceRepository: ApprovedDeviceRepository,
    private val challengeAuthenticator: DeviceChallengeAuthenticator
) : ViewModel() {

    val networkState: StateFlow<NetworkSecuritySnapshot> = networkSecurityManager.state

    val approvedDevices: StateFlow<List<ApprovedDevice>> = approvedDeviceRepository.observeDevices()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _deviceStatusMessage = MutableStateFlow<String?>(null)
    val deviceStatusMessage: StateFlow<String?> = _deviceStatusMessage.asStateFlow()

    fun refreshNetwork() = networkSecurityManager.refreshStatus()
    fun approveCurrentWifi(ssid: String) = networkSecurityManager.approveCurrentWifiNetwork(ssid)
    fun removeApprovedWifi(ssid: String) = networkSecurityManager.removeApprovedWifiNetwork(ssid)
    fun clearWifiWarning() = networkSecurityManager.clearUnexpectedWarning()
    fun wifiSettingsIntent(): Intent = networkSecurityManager.openWifiSystemSettingsIntent()
    fun bluetoothSettingsIntent(): Intent = networkSecurityManager.openBluetoothSystemSettingsIntent()

    fun generateSamplePeerPublicKey(): String {
        val kp = challengeAuthenticator.generateEd25519KeyPair()
        return challengeAuthenticator.encodePublicKeyBase64(kp.public)
    }

    fun registerDevice(
        displayName: String,
        publicKeyBase64: String,
        type: DeviceConnectionType,
        approveImmediately: Boolean
    ) {
        viewModelScope.launch {
            val res = approvedDeviceRepository.registerPendingOrApproveDevice(
                displayName = displayName,
                publicKeyIdentity = publicKeyBase64,
                connectionType = type,
                approveImmediately = approveImmediately
            )
            _deviceStatusMessage.value = res.fold(
                onSuccess = { "Peer '${it.displayName}' registered (${it.approvalStatus})." },
                onFailure = { it.message ?: "Failed to register peer device." }
            )
        }
    }

    fun approveDevice(deviceId: String) {
        viewModelScope.launch {
            val res = approvedDeviceRepository.approveDevice(deviceId)
            _deviceStatusMessage.value = res.fold(
                onSuccess = { "Device approved." },
                onFailure = { it.message ?: "Approval failed." }
            )
        }
    }

    fun revokeDevice(deviceId: String) {
        viewModelScope.launch {
            approvedDeviceRepository.revokeDevice(deviceId)
            _deviceStatusMessage.value = "Device authorization revoked."
        }
    }

    fun removeDevice(deviceId: String) {
        viewModelScope.launch {
            approvedDeviceRepository.removeDevice(deviceId)
            _deviceStatusMessage.value = "Device removed from registry."
        }
    }

    fun clearDeviceMessage() {
        _deviceStatusMessage.value = null
    }
}
