package com.veil.vault.feature.networkguardian

import android.content.Intent
import android.content.IntentSender
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.veil.vault.core.network.discovery.CompanionDeviceAssociationHelper
import com.veil.vault.core.security.SystemDialogInFlightGuard
import com.veil.vault.domain.model.DeviceDiscoveryResult
import com.veil.vault.domain.model.DeviceTrustState
import com.veil.vault.domain.model.EventSourceType
import com.veil.vault.domain.model.GuardianBluetoothDevice
import com.veil.vault.domain.model.NearbyWifiAp
import com.veil.vault.domain.model.NetworkDevice
import com.veil.vault.domain.model.NetworkPermissionStatus
import com.veil.vault.domain.model.NetworkSecurityEvent
import com.veil.vault.domain.model.RouterControlStatus
import com.veil.vault.domain.model.TrustedDevice
import com.veil.vault.domain.model.TrustedNetwork
import com.veil.vault.domain.model.WifiConnectionSnapshot
import com.veil.vault.domain.repository.BluetoothIntelligenceRepository
import com.veil.vault.domain.repository.NetworkGuardianRepository
import com.veil.vault.domain.repository.NetworkPermissionRepository
import com.veil.vault.domain.repository.RouterIntegrationAdapter
import com.veil.vault.domain.repository.WifiIntelligenceRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class NetworkGuardianViewModel @Inject constructor(
    private val permissionRepository: NetworkPermissionRepository,
    private val wifiRepository: WifiIntelligenceRepository,
    private val bluetoothRepository: BluetoothIntelligenceRepository,
    private val guardianRepository: NetworkGuardianRepository,
    private val routerAdapter: RouterIntegrationAdapter,
    private val companionHelper: CompanionDeviceAssociationHelper,
    private val systemDialogGuard: SystemDialogInFlightGuard
) : ViewModel() {

    val permissionStatus: StateFlow<NetworkPermissionStatus> = permissionRepository.permissionStatus
    val wifiConnection: StateFlow<WifiConnectionSnapshot> = wifiRepository.connectionSnapshot
    val nearbyAps: StateFlow<List<NearbyWifiAp>> = wifiRepository.nearbyAps
    val wifiDevices: StateFlow<List<NetworkDevice>> = wifiRepository.discoveredDevices
    val wifiDiscoveryStatus: StateFlow<DeviceDiscoveryResult> = wifiRepository.discoveryStatus

    val bluetoothEnabled: StateFlow<Boolean> = bluetoothRepository.adapterEnabled
    val bluetoothScanning: StateFlow<Boolean> = bluetoothRepository.isScanning
    val bluetoothDevices: StateFlow<List<GuardianBluetoothDevice>> = bluetoothRepository.bluetoothDevices
    val bluetoothDiscoveryStatus: StateFlow<DeviceDiscoveryResult> = bluetoothRepository.discoveryStatus

    val trustedNetworks: StateFlow<List<TrustedNetwork>> = guardianRepository.observeTrustedNetworks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val trustedDevices: StateFlow<List<TrustedDevice>> = guardianRepository.observeTrustedDevices()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val securityEvents: StateFlow<List<NetworkSecurityEvent>> = guardianRepository.observeSecurityEvents()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val routerStatus: StateFlow<RouterControlStatus> = routerAdapter.controlStatus

    private val _selectedDeviceIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedDeviceIds: StateFlow<Set<String>> = _selectedDeviceIds.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _wifiApScanning = MutableStateFlow(false)
    val wifiApScanning: StateFlow<Boolean> = _wifiApScanning.asStateFlow()

    private val _wifiPermissionDeniedOnce = MutableStateFlow(false)
    val wifiPermissionDeniedOnce: StateFlow<Boolean> = _wifiPermissionDeniedOnce.asStateFlow()

    private val _bluetoothPermissionDeniedOnce = MutableStateFlow(false)
    val bluetoothPermissionDeniedOnce: StateFlow<Boolean> = _bluetoothPermissionDeniedOnce.asStateFlow()

    fun refreshAll() {
        permissionRepository.refreshPermissions()
        bluetoothRepository.refreshBluetoothState()
        viewModelScope.launch {
            val snap = wifiRepository.refreshConnectionInfo()
            routerAdapter.refreshRouterCapabilities(snap.gatewayIp)
        }
    }

    fun markSystemDialogLaunched() = systemDialogGuard.markSystemDialogLaunched()
    fun clearSystemDialogGuard() = systemDialogGuard.clear()

    fun requiredWifiPermissions(): Array<String> = permissionRepository.requiredWifiPermissions()
    fun requiredBluetoothPermissions(): Array<String> = permissionRepository.requiredBluetoothPermissions()
    fun openAppSettingsIntent(): Intent = permissionRepository.openAppSettingsIntent()
    fun openBluetoothSettingsIntent(): Intent = bluetoothRepository.openBluetoothSettingsIntent()

    fun onWifiPermissionResult(results: Map<String, Boolean>) {
        systemDialogGuard.clear()
        permissionRepository.onPermissionResults(results)
        val granted = permissionRepository.permissionStatus.value.wifiPermissionsGranted
        _wifiPermissionDeniedOnce.value = !granted
        if (granted) {
            _statusMessage.value = "Wi-Fi permissions granted."
            refreshAll()
        } else {
            _statusMessage.value = "Wi-Fi permissions denied. Grant access in App Settings to inspect SSIDs and APs."
        }
    }

    fun onBluetoothPermissionResult(results: Map<String, Boolean>) {
        systemDialogGuard.clear()
        permissionRepository.onPermissionResults(results)
        val perms = permissionRepository.permissionStatus.value
        val granted = perms.bluetoothScanGranted && perms.bluetoothConnectGranted
        _bluetoothPermissionDeniedOnce.value = !granted
        if (granted) {
            _statusMessage.value = "Bluetooth permissions granted."
            bluetoothRepository.refreshBluetoothState()
        } else {
            _statusMessage.value = "Bluetooth permissions denied. Grant Nearby Devices access in App Settings."
        }
    }

    fun scanNearbyWifi() {
        viewModelScope.launch {
            _wifiApScanning.value = true
            try {
                val res = wifiRepository.scanNearbyWifiNetworks()
                _statusMessage.value = res.fold(
                    onSuccess = {
                        wifiRepository.discoveryStatus.value.notes ?: "Found ${it.size} Wi-Fi access point(s)."
                    },
                    onFailure = { it.message ?: "Wi-Fi AP scan failed." }
                )
            } finally {
                _wifiApScanning.value = false
            }
        }
    }

    fun startLocalWifiDiscovery() {
        viewModelScope.launch {
            val res = wifiRepository.startLocalDeviceDiscovery()
            _statusMessage.value = res.fold(
                onSuccess = { "Discovered ${it.size} LAN host(s)." },
                onFailure = { it.message ?: "Local network discovery failed." }
            )
        }
    }

    fun stopLocalWifiDiscovery() {
        wifiRepository.stopLocalDeviceDiscovery()
        _statusMessage.value = "Local Wi-Fi device discovery stopped."
    }

    fun trustCurrentWifiNetwork() {
        viewModelScope.launch {
            val net = guardianRepository.trustNetwork(wifiRepository.connectionSnapshot.value)
            _statusMessage.value = if (net != null) {
                "Added '${net.ssid}' to trusted networks."
            } else {
                "No valid SSID available to trust (ensure Wi-Fi and permissions are active)."
            }
            wifiRepository.refreshConnectionInfo()
        }
    }

    fun removeTrustedNetwork(networkKey: String) {
        viewModelScope.launch {
            guardianRepository.removeTrustedNetwork(networkKey)
            wifiRepository.refreshConnectionInfo()
            _statusMessage.value = "Removed network from trusted list."
        }
    }

    fun startBluetoothScan() {
        viewModelScope.launch {
            val res = bluetoothRepository.startScan()
            if (res.isFailure) {
                _statusMessage.value = res.exceptionOrNull()?.message ?: "Bluetooth scan failed."
            }
        }
    }

    fun stopBluetoothScan() {
        bluetoothRepository.stopScan()
        _statusMessage.value = "Bluetooth scan stopped."
    }

    fun requestBluetoothPairing(address: String) {
        val res = bluetoothRepository.requestPairDevice(address)
        _statusMessage.value = res.fold(
            onSuccess = { started ->
                if (started) "Pairing request initiated with $address." else "Pairing request could not start for $address."
            },
            onFailure = { it.message ?: "Bluetooth pairing failed." }
        )
    }

    fun launchCompanionAssociation(
        address: String?,
        namePrefix: String?,
        onLaunchIntentSender: (IntentSender) -> Unit
    ) {
        systemDialogGuard.markSystemDialogLaunched()
        companionHelper.requestAssociation(
            address = address,
            namePrefix = namePrefix,
            onLaunchIntentSender = onLaunchIntentSender,
            onAssociated = {
                systemDialogGuard.clear()
                if (!address.isNullOrBlank()) {
                    bluetoothRepository.markCompanionAssociated(address, namePrefix)
                }
                _statusMessage.value = "Device associated with VEIL via CompanionDeviceManager."
            },
            onFailure = { err ->
                systemDialogGuard.clear()
                _statusMessage.value = err
            }
        )
    }

    fun onCompanionAssociationResult(address: String?, name: String?) {
        systemDialogGuard.clear()
        if (!address.isNullOrBlank()) {
            bluetoothRepository.markCompanionAssociated(address, name)
            _statusMessage.value = "Device associated with VEIL (remains UNKNOWN until explicitly trusted)."
        }
    }

    // Explicit manual device selection controls (never auto-trusts)
    fun toggleDeviceSelection(deviceId: String) {
        val updated = _selectedDeviceIds.value.toMutableSet()
        if (!updated.add(deviceId)) updated.remove(deviceId)
        _selectedDeviceIds.value = updated
    }

    fun selectMultiple(ids: Collection<String>) {
        _selectedDeviceIds.value = (_selectedDeviceIds.value + ids).toSet()
    }

    fun selectAllUnknownDevices() {
        val unknownWifi = wifiDevices.value.filter { it.trustState != DeviceTrustState.TRUSTED }.map { it.deviceId }
        val unknownBt = bluetoothDevices.value.filter { it.trustState != DeviceTrustState.TRUSTED }.map { it.deviceId }
        _selectedDeviceIds.value = (unknownWifi + unknownBt).toSet()
    }

    fun clearSelection() {
        _selectedDeviceIds.value = emptySet()
    }

    fun trustSelectedDevices() {
        val ids = _selectedDeviceIds.value
        if (ids.isEmpty()) return
        viewModelScope.launch {
            val selectedWifi = wifiDevices.value.filter { it.deviceId in ids }
            val selectedBt = bluetoothDevices.value.filter { it.deviceId in ids }
            guardianRepository.trustNetworkDevices(selectedWifi, associatedWithVeil = true)
            guardianRepository.trustBluetoothDevices(selectedBt, associatedWithVeil = true)
            _selectedDeviceIds.value = emptySet()
            _statusMessage.value = "Explicitly trusted ${selectedWifi.size + selectedBt.size} selected device(s)."
        }
    }

    fun untrustSelectedDevices() {
        val ids = _selectedDeviceIds.value
        if (ids.isEmpty()) return
        viewModelScope.launch {
            guardianRepository.untrustDevices(ids)
            _selectedDeviceIds.value = emptySet()
            _statusMessage.value = "Removed trust from ${ids.size} device(s)."
        }
    }

    fun trustSingleWifiDevice(device: NetworkDevice) {
        viewModelScope.launch {
            guardianRepository.trustNetworkDevices(listOf(device), associatedWithVeil = true)
            _statusMessage.value = "Marked '${device.displayName}' as TRUSTED."
        }
    }

    fun trustSingleBluetoothDevice(device: GuardianBluetoothDevice) {
        viewModelScope.launch {
            guardianRepository.trustBluetoothDevices(listOf(device), associatedWithVeil = true)
            _statusMessage.value = "Marked '${device.name}' as TRUSTED."
        }
    }

    fun untrustDevice(deviceId: String) {
        viewModelScope.launch {
            guardianRepository.untrustDevices(setOf(deviceId))
            _statusMessage.value = "Device trust removed."
        }
    }

    fun requestRouterBlock(device: NetworkDevice) {
        viewModelScope.launch {
            val res = routerAdapter.blockClientOnRouter(device)
            _statusMessage.value = res.exceptionOrNull()?.message ?: "Router request completed."
        }
    }

    fun acknowledgeEvent(eventId: String) {
        viewModelScope.launch { guardianRepository.acknowledgeEvent(eventId) }
    }

    fun acknowledgeAllEvents() {
        viewModelScope.launch { guardianRepository.acknowledgeAllEvents() }
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    override fun onCleared() {
        super.onCleared()
        wifiRepository.stopLocalDeviceDiscovery()
        bluetoothRepository.stopScan()
    }
}
