package com.veil.vault.core.network.discovery

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.veil.vault.core.network.monitoring.SecurityEventEngine
import com.veil.vault.core.security.SecurityAuditLogger
import com.veil.vault.core.security.TimeProvider
import com.veil.vault.domain.model.DeviceDiscoveryResult
import com.veil.vault.domain.model.DeviceTrustState
import com.veil.vault.domain.model.EventSourceType
import com.veil.vault.domain.model.GuardianBluetoothDevice
import com.veil.vault.domain.model.GuardianBluetoothType
import com.veil.vault.domain.model.NetworkSecurityEventType
import com.veil.vault.domain.model.SecurityEventSeverity
import com.veil.vault.domain.repository.BluetoothIntelligenceRepository
import com.veil.vault.domain.repository.NetworkGuardianRepository
import com.veil.vault.domain.repository.NetworkPermissionRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Genuine Android Classic Bluetooth & BLE Intelligence Engine.
 *
 * - Inspects bonded (paired) and GATT-connected devices via BluetoothManager/BluetoothAdapter.
 * - Executes real BLE scanning via BluetoothLeScanner + Classic discovery via startDiscovery().
 * - Cleanly stops scans on user request, timeout (12s), or lifecycle/wipe termination.
 * - Never fabricates devices or silently trusts / auto-pairs nearby devices.
 */
@Singleton
class BluetoothIntelligenceEngine(
    private val context: Context,
    private val permissionRepository: NetworkPermissionRepository,
    private val guardianRepository: NetworkGuardianRepository,
    private val securityEventEngine: SecurityEventEngine,
    private val timeProvider: TimeProvider,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : BluetoothIntelligenceRepository {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        permissionRepository: NetworkPermissionRepository,
        guardianRepository: NetworkGuardianRepository,
        securityEventEngine: SecurityEventEngine,
        timeProvider: TimeProvider
    ) : this(
        context = context,
        permissionRepository = permissionRepository,
        guardianRepository = guardianRepository,
        securityEventEngine = securityEventEngine,
        timeProvider = timeProvider,
        ioDispatcher = Dispatchers.IO
    )

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    private val _adapterEnabled = MutableStateFlow(false)
    override val adapterEnabled: StateFlow<Boolean> = _adapterEnabled.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    override val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _bluetoothDevices = MutableStateFlow<List<GuardianBluetoothDevice>>(emptyList())
    override val bluetoothDevices: StateFlow<List<GuardianBluetoothDevice>> = _bluetoothDevices.asStateFlow()

    private val _discoveryStatus = MutableStateFlow(DeviceDiscoveryResult(source = EventSourceType.BLUETOOTH))
    override val discoveryStatus: StateFlow<DeviceDiscoveryResult> = _discoveryStatus.asStateFlow()

    private val deviceMap = ConcurrentHashMap<String, GuardianBluetoothDevice>()
    private var trustedIdsCache: Set<String> = emptySet()
    private val companionAssociatedAddresses = mutableSetOf<String>()
    private val seenEventAddresses = mutableSetOf<String>()

    private var leCallback: ScanCallback? = null
    private var discoveryReceiver: BroadcastReceiver? = null
    private var scanTimeoutJob: Job? = null

    init {
        scope.launch {
            guardianRepository.observeTrustedDevices().collect { trusted ->
                trustedIdsCache = trusted.map { it.deviceId }.toSet()
                syncDevicesSnapshot()
            }
        }
        refreshBluetoothState()
    }

    @SuppressLint("MissingPermission")
    override fun refreshBluetoothState() {
        val perms = permissionRepository.refreshPermissions()
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = btManager?.adapter
        if (adapter == null) {
            _adapterEnabled.value = false
            _bluetoothDevices.value = emptyList()
            _discoveryStatus.value = _discoveryStatus.value.copy(
                errorMessage = "Bluetooth radio unavailable on this device."
            )
            return
        }
        _adapterEnabled.value = adapter.isEnabled

        if (!perms.bluetoothConnectGranted) {
            _bluetoothDevices.value = emptyList()
            return
        }

        val now = timeProvider.wallClockEpochMs()
        val connectedGattAddrs = runCatching {
            val gatt = btManager.getConnectedDevices(BluetoothProfile.GATT).orEmpty()
            val gattServer = btManager.getConnectedDevices(BluetoothProfile.GATT_SERVER).orEmpty()
            (gatt + gattServer).mapNotNull { it.address }.toSet()
        }.getOrDefault(emptySet())

        val bonded = runCatching { adapter.bondedDevices.orEmpty() }.getOrDefault(emptySet())
        val bondedAddrs = bonded.mapNotNull { it.address }.toSet()

        // Sync any previously paired devices that have since been unpaired at the OS level
        deviceMap.entries.forEach { (id, dev) ->
            val addr = dev.address
            if (addr != null && addr !in bondedAddrs) {
                val isGattConn = addr in connectedGattAddrs
                deviceMap[id] = dev.copy(
                    isPairedWithAndroid = false,
                    isConnectedToAndroid = isGattConn
                )
            }
        }

        bonded.forEach { dev ->
            val addr = dev.address ?: return@forEach
            val id = buildBluetoothDeviceId(addr)
            val isConn = addr in connectedGattAddrs || isClassicDeviceConnected(dev)
            val existing = deviceMap[id]
            deviceMap[id] = GuardianBluetoothDevice(
                deviceId = id,
                name = dev.name?.ifBlank { null } ?: existing?.name ?: "Paired Device ($addr)",
                address = addr,
                deviceType = resolveBtType(dev.type),
                rssiDbm = existing?.rssiDbm,
                advertisedServices = existing?.advertisedServices ?: dev.uuids?.map { it.uuid.toString() }.orEmpty(),
                isNearbyDiscovered = existing?.isNearbyDiscovered ?: false,
                isPairedWithAndroid = true,
                isConnectedToAndroid = isConn,
                isAssociatedWithVeil = addr in companionAssociatedAddresses || (id in trustedIdsCache),
                isCryptographicallyAuthenticated = false,
                lastDiscoveredEpochMs = existing?.lastDiscoveredEpochMs ?: now,
                trustState = if (id in trustedIdsCache) DeviceTrustState.TRUSTED else DeviceTrustState.UNKNOWN
            )
        }
        syncDevicesSnapshot()
    }

    @SuppressLint("MissingPermission")
    override suspend fun startScan(): Result<Unit> = withContext(ioDispatcher) {
        val perms = permissionRepository.refreshPermissions()
        if (!perms.bluetoothScanGranted || !perms.bluetoothConnectGranted) {
            val msg = "Bluetooth Scan and Connect permissions are required."
            securityEventEngine.emit(
                eventType = NetworkSecurityEventType.DISCOVERY_FAILED,
                source = EventSourceType.BLUETOOTH,
                referenceId = "bt_scan_perm",
                referenceLabel = "Bluetooth Scan Blocked",
                severity = SecurityEventSeverity.LOW,
                evidence = msg
            )
            return@withContext Result.failure(SecurityException(msg))
        }

        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = btManager?.adapter
        if (adapter == null || !adapter.isEnabled) {
            val msg = "Bluetooth adapter is turned off."
            _discoveryStatus.value = _discoveryStatus.value.copy(inProgress = false, errorMessage = msg)
            return@withContext Result.failure(IllegalStateException(msg))
        }

        stopScan()
        refreshBluetoothState()

        val startedAt = timeProvider.wallClockEpochMs()
        _isScanning.value = true
        _discoveryStatus.value = _discoveryStatus.value.copy(
            inProgress = true,
            startedAtEpochMs = startedAt,
            errorMessage = null,
            notes = "Scanning BLE advertisements & Classic Bluetooth discovery (12s bounded window)..."
        )

        registerClassicReceiver(adapter)
        runCatching {
            if (adapter.isDiscovering) adapter.cancelDiscovery()
            adapter.startDiscovery()
        }.onFailure { err ->
            SecurityAuditLogger.warn("BluetoothGuardian", "Classic discovery unavailable: ${err.message}")
        }

        val scanner: BluetoothLeScanner? = runCatching { adapter.bluetoothLeScanner }.getOrNull()
        if (scanner != null) {
            val callback = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    handleBleScanResult(result)
                }

                override fun onBatchScanResults(results: MutableList<ScanResult>) {
                    results.forEach { handleBleScanResult(it) }
                }

                override fun onScanFailed(errorCode: Int) {
                    val errText = "BluetoothLeScanner failed with error code $errorCode."
                    _discoveryStatus.value = _discoveryStatus.value.copy(
                        inProgress = false,
                        errorMessage = errText
                    )
                    if (!runCatching { adapter.isDiscovering }.getOrDefault(false)) {
                        _isScanning.value = false
                    }
                    scope.launch {
                        securityEventEngine.emit(
                            eventType = NetworkSecurityEventType.DISCOVERY_FAILED,
                            source = EventSourceType.BLUETOOTH,
                            referenceId = "ble_err_$errorCode",
                            referenceLabel = "BLE Scan Error ($errorCode)",
                            severity = SecurityEventSeverity.LOW,
                            evidence = errText
                        )
                    }
                }
            }
            leCallback = callback
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()
            runCatching { scanner.startScan(null, settings, callback) }.onFailure { err ->
                _discoveryStatus.value = _discoveryStatus.value.copy(
                    errorMessage = err.message ?: "Unable to start BLE scanner."
                )
            }
        }

        scanTimeoutJob = scope.launch {
            delay(SCAN_WINDOW_MS)
            stopScan()
        }

        SecurityAuditLogger.event("BluetoothGuardian", "Started BLE + Classic scan")
        Result.success(Unit)
    }

    @SuppressLint("MissingPermission")
    override fun stopScan() {
        scanTimeoutJob?.cancel()
        scanTimeoutJob = null

        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = btManager?.adapter
        val perms = permissionRepository.refreshPermissions()

        leCallback?.let { cb ->
            if (perms.bluetoothScanGranted) {
                runCatching { adapter?.bluetoothLeScanner?.stopScan(cb) }
            }
            leCallback = null
        }

        if (perms.bluetoothScanGranted && adapter != null) {
            runCatching {
                if (adapter.isDiscovering) adapter.cancelDiscovery()
            }
        }

        discoveryReceiver?.let { receiver ->
            runCatching { context.unregisterReceiver(receiver) }
            discoveryReceiver = null
        }

        if (_isScanning.value) {
            _isScanning.value = false
            _discoveryStatus.value = _discoveryStatus.value.copy(
                inProgress = false,
                completedAtEpochMs = timeProvider.wallClockEpochMs(),
                discoveredBluetoothDevices = _bluetoothDevices.value,
                notes = "Scan stopped (${_bluetoothDevices.value.size} device(s) visible)."
            )
        }
    }

    @SuppressLint("MissingPermission")
    override fun requestPairDevice(address: String): Result<Boolean> {
        val perms = permissionRepository.refreshPermissions()
        if (!perms.bluetoothConnectGranted) {
            return Result.failure(SecurityException("BLUETOOTH_CONNECT permission is required to pair."))
        }
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = btManager?.adapter ?: return Result.failure(IllegalStateException("Bluetooth adapter missing."))
        val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("Invalid Bluetooth address."))
        val initiated = runCatching { device.createBond() }.getOrElse {
            return Result.failure(it)
        }
        return Result.success(initiated)
    }

    override fun markCompanionAssociated(address: String, displayName: String?) {
        val cleanAddr = address.uppercase()
        companionAssociatedAddresses.add(cleanAddr)
        val id = buildBluetoothDeviceId(cleanAddr)
        val existing = deviceMap[id]
        if (existing != null) {
            deviceMap[id] = existing.copy(
                name = displayName?.ifBlank { null } ?: existing.name,
                isAssociatedWithVeil = true
            )
            syncDevicesSnapshot()
        }
    }

    override fun openBluetoothSettingsIntent(): Intent {
        return Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun resetVolatileState() {
        stopScan()
        deviceMap.clear()
        seenEventAddresses.clear()
        companionAssociatedAddresses.clear()
        _bluetoothDevices.value = emptyList()
        _discoveryStatus.value = DeviceDiscoveryResult(source = EventSourceType.BLUETOOTH)
    }

    @SuppressLint("MissingPermission")
    private fun registerClassicReceiver(adapter: BluetoothAdapter) {
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val action = intent?.action ?: return
                when (action) {
                    BluetoothDevice.ACTION_FOUND -> {
                        val device = getParcelableDevice(intent) ?: return
                        val rssi = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE)
                            .takeIf { it != Short.MIN_VALUE }?.toInt()
                        upsertDiscoveredDevice(device, rssi, emptyList())
                    }
                    BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                        val device = getParcelableDevice(intent) ?: return
                        val bondState = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
                        refreshBluetoothState()
                        if (bondState == BluetoothDevice.BOND_BONDED) {
                            scope.launch {
                                securityEventEngine.emit(
                                    eventType = NetworkSecurityEventType.NEW_BLUETOOTH_PAIRING,
                                    source = EventSourceType.BLUETOOTH,
                                    referenceId = device.address,
                                    referenceLabel = device.name ?: device.address ?: "Bluetooth Device",
                                    severity = SecurityEventSeverity.MEDIUM,
                                    evidence = "Android OS bonded device ${device.address} (still UNKNOWN in VEIL until explicitly approved)."
                                )
                            }
                        }
                    }
                    BluetoothDevice.ACTION_ACL_CONNECTED,
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                        val device = getParcelableDevice(intent) ?: return
                        val connectedNow = action == BluetoothDevice.ACTION_ACL_CONNECTED
                        refreshBluetoothState()
                        scope.launch {
                            securityEventEngine.emit(
                                eventType = NetworkSecurityEventType.BLUETOOTH_CONNECTION_CHANGED,
                                source = EventSourceType.BLUETOOTH,
                                referenceId = "${device.address}:$connectedNow",
                                referenceLabel = device.name ?: device.address ?: "Bluetooth Device",
                                severity = SecurityEventSeverity.LOW,
                                evidence = if (connectedNow) "ACL connected to ${device.address}" else "ACL disconnected from ${device.address}"
                            )
                        }
                    }
                    BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                        if (leCallback == null) {
                            _isScanning.value = false
                        }
                    }
                }
            }
        }
        discoveryReceiver = receiver
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    @SuppressLint("MissingPermission")
    private fun handleBleScanResult(result: ScanResult) {
        val device = result.device ?: return
        val uuids = result.scanRecord?.serviceUuids?.map { uuid ->
            shortGattName(uuid.uuid.toString())
        }.orEmpty()
        upsertDiscoveredDevice(device, result.rssi, uuids)
    }

    @SuppressLint("MissingPermission")
    private fun upsertDiscoveredDevice(
        device: BluetoothDevice,
        rssiDbm: Int?,
        services: List<String>
    ) {
        val addr = device.address ?: return
        val id = buildBluetoothDeviceId(addr)
        val now = timeProvider.wallClockEpochMs()
        val existing = deviceMap[id]
        val bonded = runCatching { device.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false)
        val devName = runCatching { device.name }.getOrNull()?.ifBlank { null }
            ?: existing?.name
            ?: "Unnamed Device ($addr)"
        val mergedServices = ((existing?.advertisedServices ?: emptyList()) + services).distinct()

        deviceMap[id] = GuardianBluetoothDevice(
            deviceId = id,
            name = devName,
            address = addr,
            deviceType = resolveBtType(runCatching { device.type }.getOrDefault(BluetoothDevice.DEVICE_TYPE_UNKNOWN)),
            rssiDbm = rssiDbm ?: existing?.rssiDbm,
            advertisedServices = mergedServices,
            isNearbyDiscovered = true,
            isPairedWithAndroid = bonded,
            isConnectedToAndroid = existing?.isConnectedToAndroid ?: false,
            isAssociatedWithVeil = addr in companionAssociatedAddresses || (id in trustedIdsCache),
            isCryptographicallyAuthenticated = false,
            lastDiscoveredEpochMs = now,
            trustState = if (id in trustedIdsCache) DeviceTrustState.TRUSTED else DeviceTrustState.UNKNOWN
        )
        syncDevicesSnapshot()

        if (seenEventAddresses.add(id)) {
            scope.launch {
                val isTrusted = id in trustedIdsCache
                securityEventEngine.emit(
                    eventType = if (isTrusted) {
                        NetworkSecurityEventType.TRUSTED_DEVICE_DETECTED
                    } else {
                        NetworkSecurityEventType.BLUETOOTH_DEVICE_DISCOVERED
                    },
                    source = EventSourceType.BLUETOOTH,
                    referenceId = id,
                    referenceLabel = devName,
                    severity = SecurityEventSeverity.INFORMATIONAL,
                    evidence = "Discovered ${resolveBtType(runCatching { device.type }.getOrDefault(0))} radio $addr (RSSI=${rssiDbm ?: "N/A"} dBm)"
                )
            }
        }
    }

    private fun syncDevicesSnapshot() {
        _bluetoothDevices.value = deviceMap.entries.map { (id, dev) ->
            val addr = dev.address
            val trustedNow = id in trustedIdsCache
            dev.copy(
                isAssociatedWithVeil = (addr != null && addr in companionAssociatedAddresses) || trustedNow,
                trustState = if (trustedNow) DeviceTrustState.TRUSTED else DeviceTrustState.UNKNOWN
            )
        }.sortedWith(
            compareByDescending<GuardianBluetoothDevice> { it.trustState == DeviceTrustState.TRUSTED }
                .thenByDescending { it.isConnectedToAndroid }
                .thenByDescending { it.isPairedWithAndroid }
                .thenByDescending { it.rssiDbm ?: -200 }
        )
    }

    @Suppress("DEPRECATION")
    private fun getParcelableDevice(intent: Intent): BluetoothDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
    }

    private fun resolveBtType(rawType: Int): GuardianBluetoothType {
        return when (rawType) {
            BluetoothDevice.DEVICE_TYPE_CLASSIC -> GuardianBluetoothType.CLASSIC
            BluetoothDevice.DEVICE_TYPE_LE -> GuardianBluetoothType.BLE
            BluetoothDevice.DEVICE_TYPE_DUAL -> GuardianBluetoothType.DUAL
            else -> GuardianBluetoothType.UNKNOWN
        }
    }

    private fun isClassicDeviceConnected(device: BluetoothDevice): Boolean {
        return runCatching {
            val m = device.javaClass.getMethod("isConnected")
            (m.invoke(device) as? Boolean) ?: false
        }.getOrDefault(false)
    }

    private fun shortGattName(uuid: String): String {
        val upper = uuid.uppercase()
        return when {
            upper.startsWith("00001812") -> "HID (0x1812)"
            upper.startsWith("0000180F") -> "Battery (0x180F)"
            upper.startsWith("0000180D") -> "Heart Rate (0x180D)"
            upper.startsWith("0000FE2C") -> "Google Fast Pair"
            upper.startsWith("0000FD6F") -> "Exposure Notification"
            else -> uuid.take(8)
        }
    }

    companion object {
        private const val SCAN_WINDOW_MS = 12_000L

        fun buildBluetoothDeviceId(address: String): String = "bt:${address.trim().uppercase()}"
    }
}
