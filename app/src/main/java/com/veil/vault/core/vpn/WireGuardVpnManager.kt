package com.veil.vault.core.vpn

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.veil.vault.core.crypto.KeyHierarchyManager
import com.veil.vault.core.crypto.MemoryCleaner
import com.veil.vault.core.database.dao.SecurityConfigDao
import com.veil.vault.core.database.dao.VpnConfigDao
import com.veil.vault.core.database.entities.SecurityConfigEntity
import com.veil.vault.core.database.entities.VpnConfigEntity
import com.veil.vault.core.security.SecurityAuditLogger
import com.veil.vault.core.security.TimeProvider
import com.veil.vault.domain.repository.VpnConnectionState
import com.veil.vault.domain.repository.VpnManager
import com.veil.vault.domain.repository.VpnPermissionManager
import com.veil.vault.domain.repository.VpnProfileInput
import com.veil.vault.domain.repository.VpnProfileSummary
import com.veil.vault.domain.repository.VpnStatusSnapshot
import com.wireguard.android.backend.Tunnel
import com.wireguard.crypto.Key
import com.wireguard.crypto.KeyPair
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/**
 * WireGuard VPN lifecycle, permission, handshake-monitoring, and leak-protection manager.
 *
 * Security invariants:
 * - Client WireGuard private key is encrypted under the Application Root Key (isolated from Vault Master Key).
 * - Never logs private keys or passwords.
 * - Never claims traffic is protected when disconnected, unauthorized, or missing TUN interface.
 * - Reports WireGuard handshake timestamp honestly from `GoBackend.getStatistics`.
 */
@Singleton
class WireGuardVpnManager(
    private val context: Context?,
    private val backend: VpnBackendAdapter,
    private val permissionManager: VpnPermissionManager,
    private val vpnConfigDaoProvider: Provider<VpnConfigDao>,
    private val securityConfigDaoProvider: Provider<SecurityConfigDao>,
    private val keyHierarchyManager: KeyHierarchyManager,
    private val timeProvider: TimeProvider,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : VpnManager {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        backend: VpnBackendAdapter,
        permissionManager: VpnPermissionManager,
        vpnConfigDaoProvider: Provider<VpnConfigDao>,
        securityConfigDaoProvider: Provider<SecurityConfigDao>,
        keyHierarchyManager: KeyHierarchyManager,
        timeProvider: TimeProvider
    ) : this(
        context = context,
        backend = backend,
        permissionManager = permissionManager,
        vpnConfigDaoProvider = vpnConfigDaoProvider,
        securityConfigDaoProvider = securityConfigDaoProvider,
        keyHierarchyManager = keyHierarchyManager,
        timeProvider = timeProvider,
        ioDispatcher = Dispatchers.IO
    )

    private val vpnConfigDao: VpnConfigDao
        get() = vpnConfigDaoProvider.get()

    private val securityConfigDao: SecurityConfigDao
        get() = securityConfigDaoProvider.get()

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        SecurityAuditLogger.error("VPN", "Async VPN scope error: ${throwable.javaClass.simpleName}")
    }
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher + exceptionHandler)
    private val _status = MutableStateFlow(VpnStatusSnapshot())
    override val status: StateFlow<VpnStatusSnapshot> = _status.asStateFlow()

    @Volatile
    private var userInitiatedDisconnect = false
    private var monitorJob: Job? = null

    private val tunnel = object : Tunnel {
        override fun getName(): String = TUNNEL_NAME

        override fun onStateChange(newState: Tunnel.State) {
            handleTunnelStateChange(newState)
        }
    }

    init {
        registerNetworkMonitor()
        try {
            backend.setAlwaysOnCallback {
                SecurityAuditLogger.event("VPN", "Android Always-on VPN callback triggered")
                scope.launch { connect() }
            }
        } catch (_: Exception) {
        }
        scope.launch {
            refreshPermissionState()
            loadSavedProfileSummary()
            refreshSystemVpnFlags()
        }
    }

    override fun generateClientKeyPairBase64(): Pair<String, String> {
        val pair = KeyPair()
        return pair.privateKey.toBase64() to pair.publicKey.toBase64()
    }

    override suspend fun importWgQuickConfig(
        profileName: String,
        rawWgQuick: String
    ): Result<VpnProfileSummary> {
        val parsed = WireGuardConfigValidator.parseWgQuickConfig(profileName, rawWgQuick)
        return parsed.fold(
            onSuccess = { input -> saveProfile(input) },
            onFailure = { err ->
                SecurityAuditLogger.warn("VPN", "WireGuard config import failed: ${err.message}")
                Result.failure(err)
            }
        )
    }

    override suspend fun saveProfile(input: VpnProfileInput): Result<VpnProfileSummary> =
        withContext(ioDispatcher) {
            val secConfig = securityConfigDao.get() ?: SecurityConfigEntity()
        if (context != null && VeilFreeDnsVpnService.shieldStatus.value.isActive) {
            VeilFreeDnsVpnService.stop(context)
        }
            val validation = WireGuardConfigValidator.validate(
                input = input,
                requireDnsProtection = secConfig.vpnDnsProtectionEnabled
            )
            if (!validation.isValid) {
                SecurityAuditLogger.warn("VPN", "Config validation failed: ${validation.errorMessage}")
                return@withContext Result.failure(IllegalArgumentException(validation.errorMessage))
            }

            val privateKeyBytes = input.clientPrivateKey.trim().toByteArray(StandardCharsets.UTF_8)
            val encryptedPrivateKey = try {
                keyHierarchyManager.encryptWithApplicationRootKey(privateKeyBytes, AAD_WG_KEY)
            } finally {
                MemoryCleaner.wipe(privateKeyBytes)
            }

            val entity = VpnConfigEntity(
                profileId = VpnConfigEntity.DEFAULT_PROFILE_ID,
                profileName = input.profileName.trim(),
                endpointHostPort = input.endpointHostPort.trim(),
                serverPublicKey = input.serverPublicKey.trim(),
                encryptedClientPrivateKey = encryptedPrivateKey,
                clientAddressCidr = input.clientAddressCidr.trim(),
                dnsServers = input.dnsServers.trim(),
                allowedIps = input.allowedIps.trim(),
                mtu = input.mtu,
                updatedAt = timeProvider.wallClockEpochMs()
            )
            vpnConfigDao.upsert(entity)

            val summary = entityToSummary(entity, input.clientPrivateKey.trim())
            _status.value = _status.value.copy(
                profile = summary,
                permissionGranted = permissionManager.isPermissionGranted(),
                ipv6CoveredByTunnel = validation.ipv6Covered,
                failClosedPolicyEnabled = secConfig.vpnFailClosedEnabled,
                errorMessage = null
            )
            SecurityAuditLogger.event("VPN", "Saved encrypted WireGuard profile endpoint=${summary.endpointHostPort}")
            Result.success(summary)
        }

    override suspend fun loadSavedProfileSummary(): VpnProfileSummary? =
        withContext(ioDispatcher) {
            val entity = vpnConfigDao.getById() ?: return@withContext null
            val privateKeyBytes = try {
                keyHierarchyManager.decryptWithApplicationRootKey(
                    entity.encryptedClientPrivateKey,
                    AAD_WG_KEY
                )
            } catch (_: Exception) {
                return@withContext null
            }
            val summary = try {
                val privStr = String(privateKeyBytes, StandardCharsets.UTF_8)
                entityToSummary(entity, privStr)
            } finally {
                MemoryCleaner.wipe(privateKeyBytes)
            }
            val secConfig = securityConfigDao.get() ?: SecurityConfigEntity()
        if (context != null && VeilFreeDnsVpnService.shieldStatus.value.isActive) {
            VeilFreeDnsVpnService.stop(context)
        }
            _status.value = _status.value.copy(
                profile = summary,
                permissionGranted = permissionManager.isPermissionGranted(),
                ipv6CoveredByTunnel = summary.allowedIps.contains("::/0"),
                failClosedPolicyEnabled = secConfig.vpnFailClosedEnabled
            )
            summary
        }

    override suspend fun removeConfiguration() {
        withContext(ioDispatcher) {
            disconnect()
            vpnConfigDao.deleteAll()
            _status.value = _status.value.copy(
                profile = null,
                ipv6CoveredByTunnel = false,
                errorMessage = null
            )
            SecurityAuditLogger.event("VPN", "WireGuard configuration removed")
        }
    }

    override fun prepareVpnPermission(): Intent? {
        val intent = permissionManager.prepareVpnPermissionIntent()
        _status.value = _status.value.copy(permissionGranted = intent == null)
        return intent
    }

    override fun refreshPermissionState(): Boolean {
        val granted = permissionManager.isPermissionGranted()
        _status.value = _status.value.copy(permissionGranted = granted)
        return granted
    }

    override suspend fun connect(): Result<Unit> = withContext(ioDispatcher) {
        val entity = vpnConfigDao.getById()
        if (entity == null) {
            val msg = "No WireGuard configuration saved. Import or configure a real server endpoint first."
            _status.value = _status.value.copy(
                state = VpnConnectionState.ERROR,
                hasActiveTunnelInterface = false,
                errorMessage = msg
            )
            return@withContext Result.failure(IllegalStateException(msg))
        }

        if (!refreshPermissionState()) {
            val msg = "Android VPN authorization is required before connecting."
            SecurityAuditLogger.warn("VPN", msg)
            _status.value = _status.value.copy(
                state = VpnConnectionState.DISCONNECTED,
                hasActiveTunnelInterface = false,
                errorMessage = msg
            )
            return@withContext Result.failure(SecurityException(msg))
        }

        val secConfig = securityConfigDao.get() ?: SecurityConfigEntity()
        if (context != null && VeilFreeDnsVpnService.shieldStatus.value.isActive) {
            VeilFreeDnsVpnService.stop(context)
        }
        val privateKeyBytes = try {
            keyHierarchyManager.decryptWithApplicationRootKey(entity.encryptedClientPrivateKey, AAD_WG_KEY)
        } catch (e: Exception) {
            _status.value = _status.value.copy(
                state = VpnConnectionState.ERROR,
                hasActiveTunnelInterface = false,
                errorMessage = "Unable to decrypt WireGuard client key."
            )
            return@withContext Result.failure(e)
        }

        val wgQuickConfig = try {
            val privateKeyStr = String(privateKeyBytes, StandardCharsets.UTF_8)
            val input = VpnProfileInput(
                profileName = entity.profileName,
                endpointHostPort = entity.endpointHostPort,
                serverPublicKey = entity.serverPublicKey,
                clientPrivateKey = privateKeyStr,
                clientAddressCidr = entity.clientAddressCidr,
                dnsServers = entity.dnsServers,
                allowedIps = entity.allowedIps,
                mtu = entity.mtu
            )
            val validation = WireGuardConfigValidator.validate(input, secConfig.vpnDnsProtectionEnabled)
            if (!validation.isValid) {
                return@withContext Result.failure(IllegalArgumentException(validation.errorMessage))
            }
            WireGuardConfigValidator.buildWgQuickConfig(input, secConfig.vpnDnsProtectionEnabled)
        } finally {
            MemoryCleaner.wipe(privateKeyBytes)
        }

        userInitiatedDisconnect = false
        _status.value = _status.value.copy(
            state = VpnConnectionState.CONNECTING,
            errorMessage = null,
            failClosedPolicyEnabled = secConfig.vpnFailClosedEnabled
        )
        SecurityAuditLogger.event("VPN", "Starting WireGuard tunnel for endpoint=${entity.endpointHostPort}")

        context?.let {
            VeilVpnForegroundService.startOrUpdate(it, "Connecting WireGuard tunnel...")
        }

        return@withContext try {
            val resultingState = backend.setState(tunnel, Tunnel.State.UP, wgQuickConfig)
            val isUp = resultingState == Tunnel.State.UP
            // Allow OS ConnectivityManager brief registration window when context != null
            val hasVpnTransport = if (isUp && context != null) {
                awaitVpnTransportActive()
            } else {
                isUp
            }
            val stats = if (isUp) backend.getStats(tunnel) else VpnBackendStats(0L, 0L, 0L)
            val now = timeProvider.wallClockEpochMs()

            _status.value = _status.value.copy(
                state = if (isUp && hasVpnTransport) VpnConnectionState.CONNECTED else VpnConnectionState.ERROR,
                hasActiveTunnelInterface = isUp && hasVpnTransport,
                dnsProtectionActive = isUp && hasVpnTransport && secConfig.vpnDnsProtectionEnabled && entity.dnsServers.isNotBlank(),
                ipv6CoveredByTunnel = entity.allowedIps.contains("::/0"),
                failClosedPolicyEnabled = secConfig.vpnFailClosedEnabled,
                osAlwaysOnEnabled = backend.isAlwaysOn(),
                osLockdownEnabled = backend.isLockdownEnabled(),
                handshakeVerified = stats.latestHandshakeEpochMs > 0L,
                latestHandshakeEpochMs = stats.latestHandshakeEpochMs,
                connectedSinceEpochMs = if (isUp && hasVpnTransport) now else null,
                connectionDurationSeconds = 0L,
                activeUnderlyingTransport = detectUnderlyingTransport(),
                rxBytes = stats.rxBytes,
                txBytes = stats.txBytes,
                errorMessage = if (isUp && !hasVpnTransport) {
                    "TUN interface did not become active in Android ConnectivityManager."
                } else null
            )

            if (isUp && hasVpnTransport) {
                context?.let {
                    VeilVpnForegroundService.startOrUpdate(it, "Protected via ${entity.endpointHostPort}")
                }
                startStatsAndHandshakeMonitor()
                SecurityAuditLogger.event("VPN", "WireGuard tunnel UP; handshakeVerified=${stats.latestHandshakeEpochMs > 0L}")
                Result.success(Unit)
            } else {
                context?.let { VeilVpnForegroundService.stop(it) }
                Result.failure(IllegalStateException("WireGuard tunnel failed to become active."))
            }
        } catch (e: Exception) {
            context?.let { VeilVpnForegroundService.stop(it) }
            _status.value = _status.value.copy(
                state = VpnConnectionState.ERROR,
                hasActiveTunnelInterface = false,
                dnsProtectionActive = false,
                handshakeVerified = false,
                connectedSinceEpochMs = null,
                connectionDurationSeconds = 0L,
                errorMessage = e.message ?: "Failed to start WireGuard tunnel."
            )
            SecurityAuditLogger.error("VPN", "WireGuard connection error: ${e.message}")
            Result.failure(e)
        }
    }

    override suspend fun disconnect() {
        withContext(ioDispatcher) {
            userInitiatedDisconnect = true
            monitorJob?.cancel()
            monitorJob = null
            try {
                backend.setState(tunnel, Tunnel.State.DOWN, null)
            } catch (e: Exception) {
                SecurityAuditLogger.warn("VPN", "Error tearing down tunnel: ${e.message}")
            }
            context?.let { VeilVpnForegroundService.stop(it) }
            _status.value = _status.value.copy(
                state = VpnConnectionState.DISCONNECTED,
                hasActiveTunnelInterface = false,
                dnsProtectionActive = false,
                handshakeVerified = false,
                latestHandshakeEpochMs = 0L,
                connectedSinceEpochMs = null,
                connectionDurationSeconds = 0L,
                rxBytes = 0L,
                txBytes = 0L,
                errorMessage = null
            )
            SecurityAuditLogger.event("VPN", "WireGuard tunnel disconnected (reason=user_request)")
        }
    }

    override suspend fun reconnect(): Result<Unit> {
        SecurityAuditLogger.event("VPN", "Reconnecting WireGuard tunnel")
        disconnect()
        return connect()
    }

    override suspend fun stopVpnForWipe() {
        disconnect()
        if (context != null && VeilFreeDnsVpnService.shieldStatus.value.isActive) {
            VeilFreeDnsVpnService.stop(context)
        }
        vpnConfigDao.deleteAll()
        _status.value = VpnStatusSnapshot(permissionGranted = permissionManager.isPermissionGranted())
    }

    override suspend fun refreshSystemVpnFlags() {
        withContext(ioDispatcher) {
            val secConfig = securityConfigDao.get() ?: SecurityConfigEntity()
        if (context != null && VeilFreeDnsVpnService.shieldStatus.value.isActive) {
            VeilFreeDnsVpnService.stop(context)
        }
            val stats = try {
                if (_status.value.state == VpnConnectionState.CONNECTED) {
                    backend.getStats(tunnel)
                } else {
                    VpnBackendStats(0L, 0L, 0L)
                }
            } catch (_: Exception) {
                VpnBackendStats(0L, 0L, 0L)
            }
            val since = _status.value.connectedSinceEpochMs
            val duration = if (since != null && _status.value.state == VpnConnectionState.CONNECTED) {
                ((timeProvider.wallClockEpochMs() - since) / 1000L).coerceAtLeast(0L)
            } else 0L

            _status.value = _status.value.copy(
                permissionGranted = permissionManager.isPermissionGranted(),
                osAlwaysOnEnabled = backend.isAlwaysOn(),
                osLockdownEnabled = backend.isLockdownEnabled(),
                failClosedPolicyEnabled = secConfig.vpnFailClosedEnabled,
                handshakeVerified = stats.latestHandshakeEpochMs > 0L,
                latestHandshakeEpochMs = stats.latestHandshakeEpochMs,
                connectionDurationSeconds = duration,
                activeUnderlyingTransport = detectUnderlyingTransport(),
                rxBytes = stats.rxBytes,
                txBytes = stats.txBytes
            )
        }
    }

    fun handleTunnelStateChange(newState: Tunnel.State) {
        val current = _status.value
        if (newState == Tunnel.State.DOWN) {
            monitorJob?.cancel()
            monitorJob = null
            context?.let { VeilVpnForegroundService.stop(it) }
            val wasProtected = current.state == VpnConnectionState.CONNECTED ||
                current.state == VpnConnectionState.RECONNECTING
            if (wasProtected && !userInitiatedDisconnect) {
                _status.value = current.copy(
                    state = VpnConnectionState.UNEXPECTEDLY_DISCONNECTED,
                    hasActiveTunnelInterface = false,
                    dnsProtectionActive = false,
                    handshakeVerified = false,
                    connectedSinceEpochMs = null,
                    connectionDurationSeconds = 0L,
                    errorMessage = "VPN tunnel dropped unexpectedly. Traffic is NOT protected."
                )
                SecurityAuditLogger.warn("VPN", "Unexpected VPN tunnel disconnection detected")
            } else {
                _status.value = current.copy(
                    state = VpnConnectionState.DISCONNECTED,
                    hasActiveTunnelInterface = false,
                    dnsProtectionActive = false,
                    handshakeVerified = false,
                    connectedSinceEpochMs = null,
                    connectionDurationSeconds = 0L
                )
            }
        } else if (newState == Tunnel.State.UP) {
            _status.value = current.copy(
                state = VpnConnectionState.CONNECTED,
                hasActiveTunnelInterface = true,
                errorMessage = null
            )
        }
    }

    fun onUnderlyingNetworkLost() {
        val current = _status.value
        if (current.state == VpnConnectionState.CONNECTED) {
            _status.value = current.copy(
                state = VpnConnectionState.RECONNECTING,
                hasActiveTunnelInterface = false,
                activeUnderlyingTransport = "NONE",
                errorMessage = "Underlying network lost; verifying WireGuard tunnel continuity."
            )
            SecurityAuditLogger.warn("VPN", "Underlying network lost while VPN active")
        }
    }

    fun onUnderlyingNetworkAvailable() {
        val current = _status.value
        val transport = detectUnderlyingTransport()
        if (current.state == VpnConnectionState.RECONNECTING) {
            val backendUp = try {
                backend.getState(tunnel) == Tunnel.State.UP
            } catch (_: Exception) {
                false
            }
            if (backendUp && checkOsVpnTransportActive()) {
                _status.value = current.copy(
                    state = VpnConnectionState.CONNECTED,
                    hasActiveTunnelInterface = true,
                    activeUnderlyingTransport = transport,
                    errorMessage = null
                )
                SecurityAuditLogger.event("VPN", "VPN tunnel survived network transition ($transport)")
            } else {
                _status.value = current.copy(
                    state = VpnConnectionState.UNEXPECTEDLY_DISCONNECTED,
                    hasActiveTunnelInterface = false,
                    dnsProtectionActive = false,
                    handshakeVerified = false,
                    activeUnderlyingTransport = transport,
                    errorMessage = "Network transitioned ($transport) and VPN tunnel dropped."
                )
                SecurityAuditLogger.warn("VPN", "VPN tunnel dropped after network transition ($transport)")
            }
        } else {
            _status.value = current.copy(activeUnderlyingTransport = transport)
        }
    }

    private fun startStatsAndHandshakeMonitor() {
        monitorJob?.cancel()
        monitorJob = scope.launch {
            while (isActive && _status.value.state == VpnConnectionState.CONNECTED) {
                refreshSystemVpnFlags()
                delay(2_000L)
            }
        }
    }

    private suspend fun awaitVpnTransportActive(): Boolean {
        repeat(6) {
            if (checkOsVpnTransportActive()) return true
            delay(100L)
        }
        return checkOsVpnTransportActive()
    }

    private fun registerNetworkMonitor() {
        val appContext = context ?: return
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return
        try {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onLost(network: Network) {
                    onUnderlyingNetworkLost()
                }

                override fun onAvailable(network: Network) {
                    onUnderlyingNetworkAvailable()
                }

                override fun onCapabilitiesChanged(
                    network: Network,
                    networkCapabilities: NetworkCapabilities
                ) {
                    val hasVpn = checkOsVpnTransportActive()
                    if (!hasVpn && _status.value.state == VpnConnectionState.CONNECTED) {
                        handleTunnelStateChange(Tunnel.State.DOWN)
                    } else {
                        _status.value = _status.value.copy(activeUnderlyingTransport = detectUnderlyingTransport())
                    }
                }
            })
        } catch (_: Exception) {
        }
    }

    @Suppress("DEPRECATION")
    private fun checkOsVpnTransportActive(): Boolean {
        val appContext = context ?: return true
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val activeCaps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        if (activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) {
            return true
        }
        return cm.allNetworks.any { net ->
            cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }
    }

    @Suppress("DEPRECATION")
    private fun detectUnderlyingTransport(): String {
        val appContext = context ?: return "NONE"
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return "NONE"
        val networks = cm.allNetworks
        val hasWifi = networks.any { net ->
            val caps = cm.getNetworkCapabilities(net)
            caps != null && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        }
        if (hasWifi) return "WIFI"
        val hasCell = networks.any { net ->
            val caps = cm.getNetworkCapabilities(net)
            caps != null && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        }
        return if (hasCell) "CELLULAR" else "NONE"
    }

    private fun entityToSummary(entity: VpnConfigEntity, privateKeyBase64: String): VpnProfileSummary {
        val clientPublicKey = try {
            KeyPair(Key.fromBase64(privateKeyBase64)).publicKey.toBase64()
        } catch (_: Exception) {
            "Invalid"
        }
        return VpnProfileSummary(
            profileName = entity.profileName,
            endpointHostPort = entity.endpointHostPort,
            serverPublicKey = entity.serverPublicKey,
            clientPublicKey = clientPublicKey,
            clientAddressCidr = entity.clientAddressCidr,
            dnsServers = entity.dnsServers,
            allowedIps = entity.allowedIps,
            mtu = entity.mtu,
            isConfigured = true
        )
    }

    companion object {
        private const val TUNNEL_NAME = "veil_wg0"
        private val AAD_WG_KEY = "veil:vpn:wg-client-privkey:v1".toByteArray(StandardCharsets.UTF_8)
    }
}
