package com.veil.vault.core.network.discovery

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.ScanResult
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.location.LocationManagerCompat
import com.veil.vault.core.network.monitoring.SecurityEventEngine
import com.veil.vault.core.security.SecurityAuditLogger
import com.veil.vault.core.security.TimeProvider
import com.veil.vault.data.repository.NetworkGuardianRepositoryImpl
import com.veil.vault.domain.model.DeviceDiscoveryResult
import com.veil.vault.domain.model.DeviceTrustState
import com.veil.vault.domain.model.DiscoveryMethod
import com.veil.vault.domain.model.EventSourceType
import com.veil.vault.domain.model.GuardianDeviceCategory
import com.veil.vault.domain.model.NearbyWifiAp
import com.veil.vault.domain.model.NetworkDevice
import com.veil.vault.domain.model.NetworkSecurityEventType
import com.veil.vault.domain.model.SecurityEventSeverity
import com.veil.vault.domain.model.WifiConnectionSnapshot
import com.veil.vault.domain.repository.NetworkGuardianRepository
import com.veil.vault.domain.repository.NetworkPermissionRepository
import com.veil.vault.domain.repository.WifiIntelligenceRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Genuine Android Wi-Fi & Local LAN Intelligence Engine.
 *
 * Uses ConnectivityManager + LinkProperties + WifiManager + NsdManager (mDNS/DNS-SD) +
 * best-effort ARP neighbor parsing + bounded /24 subnet reachability checks.
 * Never fabricates missing MAC addresses, vendor strings, or hosts.
 */
@Singleton
class WifiIntelligenceEngine(
    private val context: Context,
    private val permissionRepository: NetworkPermissionRepository,
    private val guardianRepository: NetworkGuardianRepository,
    private val securityEventEngine: SecurityEventEngine,
    private val timeProvider: TimeProvider,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : WifiIntelligenceRepository {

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

    private val engineScope = CoroutineScope(SupervisorJob() + ioDispatcher)

    private val _connectionSnapshot = MutableStateFlow(WifiConnectionSnapshot())
    override val connectionSnapshot: StateFlow<WifiConnectionSnapshot> = _connectionSnapshot.asStateFlow()

    private val _nearbyAps = MutableStateFlow<List<NearbyWifiAp>>(emptyList())
    override val nearbyAps: StateFlow<List<NearbyWifiAp>> = _nearbyAps.asStateFlow()

    private val _discoveredDevices = MutableStateFlow<List<NetworkDevice>>(emptyList())
    override val discoveredDevices: StateFlow<List<NetworkDevice>> = _discoveredDevices.asStateFlow()

    private val _discoveryStatus = MutableStateFlow(DeviceDiscoveryResult(source = EventSourceType.WIFI))
    override val discoveryStatus: StateFlow<DeviceDiscoveryResult> = _discoveryStatus.asStateFlow()

    private var discoveryJob: Job? = null
    @Volatile
    private var scanStoppedManually: Boolean = false
    private var previousSsid: String? = null
    private var previousGatewayIp: String? = null
    private val knownSessionDeviceIds = mutableSetOf<String>()
    @Volatile
    private var trustedNetworkKeysCache: Set<String> = emptySet()

    init {
        registerConnectivityWatcher()
        engineScope.launch {
            guardianRepository.observeTrustedDevices().collect { trusted ->
                val trustedSet = trusted.map { it.deviceId }.toSet()
                _discoveredDevices.value = _discoveredDevices.value.map { dev ->
                    dev.copy(
                        trustState = if (dev.deviceId in trustedSet) DeviceTrustState.TRUSTED else DeviceTrustState.UNKNOWN
                    )
                }
            }
        }
        engineScope.launch {
            guardianRepository.observeTrustedNetworks().collect { networks ->
                val keys = networks.map { it.networkKey }.toSet()
                trustedNetworkKeysCache = keys
                val currentSsid = _connectionSnapshot.value.ssid
                if (!currentSsid.isNullOrBlank()) {
                    val key = NetworkGuardianRepositoryImpl.buildNetworkKey(currentSsid)
                    _connectionSnapshot.value = _connectionSnapshot.value.copy(
                        isTrustedNetwork = key in keys
                    )
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun refreshConnectionInfo(): WifiConnectionSnapshot = withContext(ioDispatcher) {
        val permStatus = permissionRepository.refreshPermissions()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        val locationEnabled = lm != null && LocationManagerCompat.isLocationEnabled(lm)

        val activeNetwork = cm?.activeNetwork
        val caps = activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val linkProps: LinkProperties? = activeNetwork?.let { cm.getLinkProperties(it) }

        val isWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val isVpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true

        if (!isWifi) {
            val offlineLabel = when {
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "Cellular Data (Wi-Fi disconnected)"
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "Ethernet"
                else -> "Wi-Fi Disconnected"
            }
            val snap = WifiConnectionSnapshot(
                isConnected = false,
                isVpnActive = isVpn,
                ssidStatusLabel = offlineLabel,
                locationServicesEnabled = locationEnabled
            )
            _connectionSnapshot.value = snap
            return@withContext snap
        }

        val wifiInfo = extractWifiInfo(caps, wm)
        val canReadSsid = permStatus.wifiPermissionsGranted && locationEnabled
        val rawSsid = if (canReadSsid) sanitizeSsid(wifiInfo?.ssid.orEmpty()) else ""
        val validSsid = rawSsid.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
        val bssid = if (canReadSsid) wifiInfo?.bssid?.takeIf { it != "02:00:00:00:00:00" } else null

        val v4Addr = linkProps?.linkAddresses
            ?.firstOrNull { it.address is Inet4Address }
        val localIp = v4Addr?.address?.hostAddress
        val prefixLen = v4Addr?.prefixLength
        val gatewayIp = resolveGatewayIp(linkProps)
        val dnsServers = linkProps?.dnsServers?.mapNotNull { it.hostAddress }.orEmpty()
        val securityLabel = resolveSecurityLabel(wifiInfo)

        val trustedKeys = runCatching {
            guardianRepository.observeTrustedNetworks().first().map { it.networkKey }.toSet()
        }.getOrElse { trustedNetworkKeysCache }
        trustedNetworkKeysCache = trustedKeys

        val label = when {
            validSsid != null -> validSsid
            !permStatus.wifiPermissionsGranted -> "Connected Wi-Fi (Permission needed for SSID)"
            !locationEnabled -> "Connected Wi-Fi (Enable Location toggle for SSID)"
            else -> "Connected Wi-Fi"
        }

        val snap = WifiConnectionSnapshot(
            isConnected = true,
            isVpnActive = isVpn,
            ssid = validSsid,
            ssidStatusLabel = label,
            bssid = bssid,
            localIpAddress = localIp,
            subnetPrefixLength = prefixLen,
            gatewayIp = gatewayIp,
            dnsServers = dnsServers,
            linkSpeedMbps = wifiInfo?.linkSpeed?.takeIf { it > 0 },
            frequencyMhz = wifiInfo?.frequency?.takeIf { it > 0 },
            securityLabel = securityLabel,
            isTrustedNetwork = validSsid != null &&
                NetworkGuardianRepositoryImpl.buildNetworkKey(validSsid) in trustedKeys,
            locationServicesEnabled = locationEnabled
        )

        evaluateNetworkChanges(snap)
        _connectionSnapshot.value = snap
        snap
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    override suspend fun scanNearbyWifiNetworks(): Result<List<NearbyWifiAp>> = withContext(ioDispatcher) {
        val perms = permissionRepository.refreshPermissions()
        if (!perms.wifiPermissionsGranted) {
            val err = "Wi-Fi permissions required before scanning nearby networks."
            securityEventEngine.emit(
                eventType = NetworkSecurityEventType.DISCOVERY_FAILED,
                source = EventSourceType.WIFI,
                referenceId = "wifi_scan_perm",
                referenceLabel = "Wi-Fi Scan Blocked",
                severity = SecurityEventSeverity.LOW,
                evidence = err
            )
            return@withContext Result.failure(SecurityException(err))
        }
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return@withContext Result.failure(IllegalStateException("WifiManager unavailable on this device."))

        return@withContext runCatching {
            val started = runCatching { wm.startScan() }.getOrDefault(false)
            if (started) {
                awaitFreshScanResults(wm)
            }
            val rawResults = wm.scanResults.orEmpty()
            val aps = rawResults
                .map { res -> mapScanResult(res) }
                .filter { it.bssid.isNotBlank() || it.ssid.isNotBlank() }
                .sortedByDescending { it.levelDbm }
                .distinctBy { if (it.bssid.isNotBlank()) it.bssid.uppercase() else it.ssid }
            _nearbyAps.value = aps
            _discoveryStatus.value = _discoveryStatus.value.copy(
                nearbyWifiAps = aps,
                errorMessage = null,
                notes = if (!started) {
                    "Wi-Fi scan throttled by Android OS (4 scans / 2 min limit); showing ${aps.size} cached AP(s)."
                } else {
                    "Wi-Fi AP scan finished (${aps.size} access point(s) visible)."
                }
            )
            SecurityAuditLogger.event("NetworkGuardian", "Wi-Fi scan completed started=$started aps=${aps.size}")
            aps
        }.onFailure { err ->
            val msg = err.message ?: "WifiManager scan threw an exception."
            _discoveryStatus.value = _discoveryStatus.value.copy(errorMessage = msg)
            securityEventEngine.emit(
                eventType = NetworkSecurityEventType.DISCOVERY_FAILED,
                source = EventSourceType.WIFI,
                referenceId = "wifi_scan_error",
                referenceLabel = "Wi-Fi Scan Failed",
                severity = SecurityEventSeverity.LOW,
                evidence = msg
            )
        }
    }

    override suspend fun startLocalDeviceDiscovery(): Result<List<NetworkDevice>> = withContext(ioDispatcher) {
        val perms = permissionRepository.refreshPermissions()
        if (!perms.localNetworkPermissionGranted) {
            val msg = "ACCESS_LOCAL_NETWORK permission required for LAN discovery on this Android version."
            return@withContext Result.failure(SecurityException(msg))
        }
        val snap = refreshConnectionInfo()
        if (!snap.isConnected || snap.localIpAddress.isNullOrBlank()) {
            val msg = "Connect to Wi-Fi before discovering local subnet devices."
            _discoveryStatus.value = _discoveryStatus.value.copy(inProgress = false, errorMessage = msg)
            return@withContext Result.failure(IllegalStateException(msg))
        }

        discoveryJob?.cancel()
        scanStoppedManually = false
        val startedAt = timeProvider.wallClockEpochMs()
        _discoveryStatus.value = _discoveryStatus.value.copy(
            inProgress = true,
            startedAtEpochMs = startedAt,
            errorMessage = null,
            notes = "Running mDNS (NSD), gateway check, ARP lookup, and bounded /24 reachability scan..."
        )

        val collected = ConcurrentHashMap<String, NetworkDevice>()
        val trustedIds = runCatching { guardianRepository.getTrustedDeviceIds() }.getOrDefault(emptySet())
        val arpTable = readArpNeighborTable()

        return@withContext runCatching {
            coroutineScope {
                val job = launch {
                    val now = timeProvider.wallClockEpochMs()
                    // 1. Always inspect Default Gateway explicitly
                    snap.gatewayIp?.let { gwIp ->
                        val gwMac = arpTable[gwIp]
                        val reachable = probeHost(gwIp)
                        val gwId = buildNetworkDeviceId(gwIp, gwMac)
                        collected[gwId] = NetworkDevice(
                            deviceId = gwId,
                            displayName = "Default Gateway ($gwIp)",
                            hostname = resolveCanonicalHostOrNull(gwIp),
                            ipAddress = gwIp,
                            macAddress = gwMac,
                            vendorName = OuiVendorLookup.resolveVendorFromMac(gwMac),
                            category = GuardianDeviceCategory.ROUTER_GATEWAY,
                            isReachable = reachable,
                            lastSeenEpochMs = now,
                            advertisedServices = listOf("Gateway / DHCP"),
                            discoveryMethod = DiscoveryMethod.GATEWAY_CHECK,
                            trustState = if (gwId in trustedIds) DeviceTrustState.TRUSTED else DeviceTrustState.UNKNOWN
                        )
                    }

                    // 2. Include visible ARP neighbors where Android SELinux allows /proc/net/arp
                    arpTable.forEach { (ip, mac) ->
                        val id = buildNetworkDeviceId(ip, mac)
                        if (!collected.containsKey(id) && ip != snap.localIpAddress) {
                            collected[id] = NetworkDevice(
                                deviceId = id,
                                displayName = resolveCanonicalHostOrNull(ip) ?: ip,
                                hostname = resolveCanonicalHostOrNull(ip),
                                ipAddress = ip,
                                macAddress = mac,
                                vendorName = OuiVendorLookup.resolveVendorFromMac(mac),
                                category = GuardianDeviceCategory.UNKNOWN,
                                isReachable = probeHost(ip),
                                lastSeenEpochMs = now,
                                advertisedServices = emptyList(),
                                discoveryMethod = DiscoveryMethod.ARP_NEIGHBOR,
                                trustState = if (id in trustedIds) DeviceTrustState.TRUSTED else DeviceTrustState.UNKNOWN
                            )
                        }
                    }

                    // 3. Parallel NSD/mDNS + bounded /24 reachability probe
                    val mdnsJob = async {
                        discoverMdnsServices(
                            collected = collected,
                            arpTable = arpTable,
                            trustedIds = trustedIds,
                            selfIp = snap.localIpAddress
                        )
                    }
                    val subnetJob = async {
                        probeLocalSubnetHosts(
                            localIp = snap.localIpAddress,
                            arpTable = arpTable,
                            trustedIds = trustedIds,
                            collected = collected
                        )
                    }
                    mdnsJob.await()
                    subnetJob.await()
                }
                discoveryJob = job
                job.join()
            }

            if (scanStoppedManually) {
                return@runCatching _discoveredDevices.value
            }

            val finalList = collected.values
                .sortedWith(compareByDescending<NetworkDevice> { it.category == GuardianDeviceCategory.ROUTER_GATEWAY }
                    .thenBy { it.ipAddress })

            _discoveredDevices.value = finalList
            _discoveryStatus.value = DeviceDiscoveryResult(
                source = EventSourceType.WIFI,
                inProgress = false,
                startedAtEpochMs = startedAt,
                completedAtEpochMs = timeProvider.wallClockEpochMs(),
                discoveredNetworkDevices = finalList,
                notes = if (arpTable.isEmpty()) {
                    "Discovery completed via NSD/mDNS and TCP/ICMP probes (ARP MAC reading restricted by Android 10+ SELinux)."
                } else {
                    "Discovery completed (${finalList.size} local host(s) observed)."
                }
            )
            emitDeviceDiscoveryEvents(finalList, trustedIds)
            finalList
        }.onFailure { err ->
            val msg = err.message ?: "Local Wi-Fi device discovery interrupted."
            _discoveryStatus.value = _discoveryStatus.value.copy(
                inProgress = false,
                completedAtEpochMs = timeProvider.wallClockEpochMs(),
                errorMessage = msg
            )
            if (err !is kotlinx.coroutines.CancellationException) {
                securityEventEngine.emit(
                    eventType = NetworkSecurityEventType.DISCOVERY_FAILED,
                    source = EventSourceType.WIFI,
                    referenceId = "lan_discovery_err",
                    referenceLabel = "Local Device Discovery Failed",
                    severity = SecurityEventSeverity.LOW,
                    evidence = msg
                )
            }
        }
    }

    override fun stopLocalDeviceDiscovery() {
        scanStoppedManually = true
        discoveryJob?.cancel()
        discoveryJob = null
        _discoveryStatus.value = _discoveryStatus.value.copy(
            inProgress = false,
            completedAtEpochMs = timeProvider.wallClockEpochMs(),
            notes = "Local device scan stopped by user."
        )
    }

    fun resetVolatileState() {
        stopLocalDeviceDiscovery()
        previousSsid = null
        previousGatewayIp = null
        knownSessionDeviceIds.clear()
        _discoveredDevices.value = emptyList()
        _nearbyAps.value = emptyList()
        _connectionSnapshot.value = WifiConnectionSnapshot()
        _discoveryStatus.value = DeviceDiscoveryResult(source = EventSourceType.WIFI)
    }

    private suspend fun emitDeviceDiscoveryEvents(
        devices: List<NetworkDevice>,
        trustedIds: Set<String>
    ) {
        for (device in devices) {
            val isNew = knownSessionDeviceIds.add(device.deviceId)
            if (device.deviceId in trustedIds) {
                if (isNew) {
                    securityEventEngine.emit(
                        eventType = NetworkSecurityEventType.TRUSTED_DEVICE_DETECTED,
                        source = EventSourceType.WIFI,
                        referenceId = device.deviceId,
                        referenceLabel = device.displayName,
                        severity = SecurityEventSeverity.INFORMATIONAL,
                        evidence = "Trusted LAN host seen at ${device.ipAddress} via ${device.discoveryMethod.name}"
                    )
                }
            } else if (isNew) {
                securityEventEngine.emit(
                    eventType = NetworkSecurityEventType.NEW_WIFI_DEVICE_DISCOVERED,
                    source = EventSourceType.WIFI,
                    referenceId = device.deviceId,
                    referenceLabel = device.displayName,
                    severity = SecurityEventSeverity.LOW,
                    evidence = "Unapproved LAN host ${device.ipAddress} (${device.discoveryMethod.name})"
                )
                securityEventEngine.emit(
                    eventType = NetworkSecurityEventType.UNKNOWN_DEVICE_DETECTED,
                    source = EventSourceType.WIFI,
                    referenceId = "${device.deviceId}:unknown",
                    referenceLabel = "Unknown Host: ${device.displayName}",
                    severity = SecurityEventSeverity.MEDIUM,
                    evidence = "Host at ${device.ipAddress} has not been approved by user."
                )
            }
        }
    }

    private suspend fun evaluateNetworkChanges(snap: WifiConnectionSnapshot) {
        val ssid = snap.ssid
        if (!ssid.isNullOrBlank()) {
            if (previousSsid != null && previousSsid != ssid) {
                securityEventEngine.emit(
                    eventType = NetworkSecurityEventType.WIFI_NETWORK_CHANGED,
                    source = EventSourceType.WIFI,
                    referenceId = ssid,
                    referenceLabel = "Wi-Fi Changed to $ssid",
                    severity = SecurityEventSeverity.LOW,
                    evidence = "Previous SSID: $previousSsid -> New SSID: $ssid (BSSID=${snap.bssid ?: "Hidden"})"
                )
            }
            previousSsid = ssid
            guardianRepository.recordNetworkConnectionIfChanged(snap)
        }

        val gw = snap.gatewayIp
        if (!gw.isNullOrBlank()) {
            if (previousGatewayIp != null && previousGatewayIp != gw) {
                securityEventEngine.emit(
                    eventType = NetworkSecurityEventType.GATEWAY_CHANGED,
                    source = EventSourceType.WIFI,
                    referenceId = gw,
                    referenceLabel = "Default Gateway Changed",
                    severity = SecurityEventSeverity.HIGH,
                    evidence = "Gateway changed from $previousGatewayIp to $gw on ${ssid ?: "Wi-Fi"}"
                )
            }
            previousGatewayIp = gw
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun discoverMdnsServices(
        collected: ConcurrentHashMap<String, NetworkDevice>,
        arpTable: Map<String, String>,
        trustedIds: Set<String>,
        selfIp: String
    ) {
        val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = runCatching {
            wm?.createMulticastLock("veil_mdns_lock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()

        val activeListeners = mutableListOf<NsdManager.DiscoveryListener>()
        val resolveMutex = Mutex()
        try {
            val serviceTypes = listOf("_http._tcp.", "_ipp._tcp.", "_smb._tcp.", "_ssh._tcp.", "_googlecast._tcp.", "_airplay._tcp.")
            serviceTypes.forEach { svcType ->
                val listener = object : NsdManager.DiscoveryListener {
                    override fun onDiscoveryStarted(regType: String) = Unit
                    override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                        runCatching { nsd.stopServiceDiscovery(this) }
                    }
                    override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                        runCatching { nsd.stopServiceDiscovery(this) }
                    }
                    override fun onDiscoveryStopped(serviceType: String) = Unit
                    override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit

                    override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                        engineScope.launch {
                            val resolved = resolveMutex.withLock {
                                withTimeoutOrNull(750L) {
                                    suspendCancellableCoroutine<NsdServiceInfo?> { cont ->
                                        val invoked = runCatching {
                                            nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                                                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                                                    if (cont.isActive) cont.resume(null) {}
                                                }
                                                override fun onServiceResolved(resolved: NsdServiceInfo) {
                                                    if (cont.isActive) cont.resume(resolved) {}
                                                }
                                            })
                                        }.isSuccess
                                        if (!invoked && cont.isActive) {
                                            cont.resume(null) {}
                                        }
                                    }
                                }
                            } ?: return@launch

                            val ip = resolved.host?.hostAddress ?: return@launch
                            if (ip == selfIp || ip.contains(':')) return@launch
                            val mac = arpTable[ip]
                            val id = buildNetworkDeviceId(ip, mac)
                            val svcLabel = "${resolved.serviceName} (${resolved.serviceType})"
                            collected.compute(id) { _, existing ->
                                val services = ((existing?.advertisedServices ?: emptyList()) + svcLabel).distinct()
                                NetworkDevice(
                                    deviceId = id,
                                    displayName = resolved.serviceName.ifBlank { ip },
                                    hostname = resolved.host?.canonicalHostName ?: existing?.hostname,
                                    ipAddress = ip,
                                    macAddress = mac ?: existing?.macAddress,
                                    vendorName = OuiVendorLookup.resolveVendorFromMac(mac) ?: existing?.vendorName,
                                    category = OuiVendorLookup.inferCategoryFromServices(
                                        services,
                                        existing?.category == GuardianDeviceCategory.ROUTER_GATEWAY
                                    ),
                                    isReachable = true,
                                    lastSeenEpochMs = timeProvider.wallClockEpochMs(),
                                    advertisedServices = services,
                                    discoveryMethod = DiscoveryMethod.NSD_MDNS,
                                    trustState = if (id in trustedIds) DeviceTrustState.TRUSTED else DeviceTrustState.UNKNOWN
                                )
                            }
                        }
                    }
                }
                if (runCatching {
                        nsd.discoverServices(svcType, NsdManager.PROTOCOL_DNS_SD, listener)
                    }.isSuccess
                ) {
                    activeListeners.add(listener)
                }
            }
            delay(2_200L)
        } finally {
            activeListeners.forEach { listener ->
                runCatching { nsd.stopServiceDiscovery(listener) }
            }
            runCatching {
                if (lock?.isHeld == true) lock.release()
            }
        }
    }

    private suspend fun probeLocalSubnetHosts(
        localIp: String,
        arpTable: Map<String, String>,
        trustedIds: Set<String>,
        collected: ConcurrentHashMap<String, NetworkDevice>
    ) = coroutineScope {
        val parts = localIp.split('.')
        if (parts.size != 4) return@coroutineScope
        val prefix = "${parts[0]}.${parts[1]}.${parts[2]}"
        val semaphore = Semaphore(permits = 24)
        (1..254).mapNotNull { hostOctet ->
            val targetIp = "$prefix.$hostOctet"
            if (targetIp == localIp) null
            else async {
                semaphore.withPermit {
                    if (probeHost(targetIp)) {
                        val mac = arpTable[targetIp]
                        val id = buildNetworkDeviceId(targetIp, mac)
                        val hostName = resolveCanonicalHostOrNull(targetIp)
                        collected.compute(id) { _, existing ->
                            if (existing != null) {
                                existing.copy(isReachable = true, lastSeenEpochMs = timeProvider.wallClockEpochMs())
                            } else {
                                NetworkDevice(
                                    deviceId = id,
                                    displayName = hostName ?: targetIp,
                                    hostname = hostName,
                                    ipAddress = targetIp,
                                    macAddress = mac,
                                    vendorName = OuiVendorLookup.resolveVendorFromMac(mac),
                                    category = GuardianDeviceCategory.UNKNOWN,
                                    isReachable = true,
                                    lastSeenEpochMs = timeProvider.wallClockEpochMs(),
                                    advertisedServices = emptyList(),
                                    discoveryMethod = DiscoveryMethod.SUBNET_PROBE,
                                    trustState = if (id in trustedIds) DeviceTrustState.TRUSTED else DeviceTrustState.UNKNOWN
                                )
                            }
                        }
                    }
                }
            }
        }.awaitAll()
    }

    private fun probeHost(ip: String): Boolean {
        val reachable = runCatching { InetAddress.getByName(ip).isReachable(120) }.getOrDefault(false)
        if (reachable) return true
        for (port in PROBE_PORTS) {
            val open = runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(ip, port), 110)
                }
                true
            }.getOrDefault(false)
            if (open) return true
        }
        return false
    }

    private fun resolveCanonicalHostOrNull(ip: String): String? {
        return runCatching {
            val host = InetAddress.getByName(ip).canonicalHostName
            if (host == ip || host.isBlank()) null else host
        }.getOrNull()
    }

    private fun readArpNeighborTable(): Map<String, String> {
        val result = mutableMapOf<String, String>()
        runCatching {
            val arpFile = File("/proc/net/arp")
            if (!arpFile.exists() || !arpFile.canRead()) return emptyMap()
            arpFile.useLines { lines ->
                lines.drop(1).forEach { line ->
                    val cols = line.trim().split(Regex("\\s+"))
                    if (cols.size >= 4) {
                        val ip = cols[0]
                        val mac = cols[3].uppercase()
                        if (mac != "00:00:00:00:00:00" && mac.length == 17) {
                            result[ip] = mac
                        }
                    }
                }
            }
        }
        return result
    }

    @Suppress("DEPRECATION")
    private fun extractWifiInfo(caps: NetworkCapabilities?, wm: WifiManager?): WifiInfo? {
        val fromCaps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            caps?.transportInfo as? WifiInfo
        } else {
            null
        }
        return fromCaps ?: runCatching { wm?.connectionInfo }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun resolveGatewayIp(linkProps: LinkProperties?): String? {
        if (linkProps == null) return null
        val routeGateway = linkProps.routes.firstOrNull { route ->
            route.isDefaultRoute &&
                route.gateway != null &&
                !route.gateway!!.isAnyLocalAddress &&
                route.gateway is Inet4Address
        }?.gateway?.hostAddress
        if (!routeGateway.isNullOrBlank()) return routeGateway
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return linkProps.dhcpServerAddress?.hostAddress
        }
        return null
    }

    private fun resolveSecurityLabel(info: WifiInfo?): String {
        if (info == null) return "UNKNOWN"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return when (info.currentSecurityType) {
                WifiInfo.SECURITY_TYPE_SAE -> "WPA3-SAE"
                WifiInfo.SECURITY_TYPE_OWE -> "OWE (Enhanced Open)"
                WifiInfo.SECURITY_TYPE_PSK -> "WPA2-PSK"
                WifiInfo.SECURITY_TYPE_EAP,
                WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE,
                WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE_192_BIT -> "WPA2/WPA3-Enterprise"
                WifiInfo.SECURITY_TYPE_WEP -> "WEP (Weak)"
                WifiInfo.SECURITY_TYPE_OPEN -> "OPEN (Unencrypted)"
                else -> "UNKNOWN"
            }
        }
        return "UNKNOWN"
    }

    @Suppress("DEPRECATION")
    private fun mapScanResult(res: ScanResult): NearbyWifiAp {
        val rawSsid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            res.wifiSsid?.toString().orEmpty()
        } else {
            res.SSID.orEmpty()
        }
        val clean = sanitizeSsid(rawSsid).ifBlank { "<Hidden SSID>" }
        val caps = res.capabilities.orEmpty()
        val secLabel = when {
            "SAE" in caps -> "WPA3-SAE"
            "PSK" in caps -> "WPA2-PSK"
            "EAP" in caps -> "Enterprise"
            "WEP" in caps -> "WEP (Weak)"
            "OWE" in caps -> "OWE"
            else -> "OPEN"
        }
        return NearbyWifiAp(
            ssid = clean,
            bssid = res.BSSID.orEmpty(),
            capabilities = caps,
            frequencyMhz = res.frequency,
            levelDbm = res.level,
            securityLabel = secLabel
        )
    }

    private fun registerConnectivityWatcher() {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    engineScope.launch { refreshConnectionInfo() }
                }

                override fun onLost(network: Network) {
                    engineScope.launch { refreshConnectionInfo() }
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    engineScope.launch { refreshConnectionInfo() }
                }

                override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                    engineScope.launch { refreshConnectionInfo() }
                }
            })
        }
    }

    private fun sanitizeSsid(raw: String): String = raw.trim().removePrefix("\"").removeSuffix("\"")

    private suspend fun awaitFreshScanResults(wm: WifiManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            withTimeoutOrNull(2_000L) {
                suspendCancellableCoroutine<Unit> { cont ->
                    val callback = object : WifiManager.ScanResultsCallback() {
                        override fun onScanResultsAvailable() {
                            runCatching { wm.unregisterScanResultsCallback(this) }
                            if (cont.isActive) cont.resume(Unit) {}
                        }
                    }
                    val registered = runCatching {
                        wm.registerScanResultsCallback(context.mainExecutor, callback)
                    }.isSuccess
                    if (!registered) {
                        if (cont.isActive) cont.resume(Unit) {}
                    } else {
                        cont.invokeOnCancellation {
                            runCatching { wm.unregisterScanResultsCallback(callback) }
                        }
                    }
                }
            }
        } else {
            delay(1_200L)
        }
    }

    companion object {
        private val PROBE_PORTS = listOf(80, 443, 22, 445, 554, 8008, 9100)

        fun buildNetworkDeviceId(ipAddress: String, macAddress: String?): String {
            return if (!macAddress.isNullOrBlank()) {
                "wifi:mac:${macAddress.uppercase()}"
            } else {
                "wifi:ip:$ipAddress"
            }
        }
    }
}
