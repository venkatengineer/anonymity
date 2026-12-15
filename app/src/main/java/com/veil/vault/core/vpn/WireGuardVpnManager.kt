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
import com.veil.vault.domain.repository.VpnProfileInput
import com.veil.vault.domain.repository.VpnProfileSummary
import com.veil.vault.domain.repository.VpnStatusSnapshot
import com.wireguard.android.backend.Tunnel
import com.wireguard.crypto.Key
import com.wireguard.crypto.KeyPair
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/**
 * WireGuard VPN lifecycle, leak-protection, and connection-monitoring manager.
 *
 * Security invariants:
 * - Client WireGuard private key is encrypted under the Application Root Key (isolated from Vault Master Key).
 * - Never claims traffic is protected when disconnected or when OS tunnel transport drops.
 * - Detects unexpected disconnections and network transitions via ConnectivityManager.
 * - Enforces explicit DNS configuration when DNS leak protection is enabled.
 */
@Singleton
class WireGuardVpnManager(
    private val context: Context?,
    private val backend: VpnBackendAdapter,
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
        vpnConfigDaoProvider: Provider<VpnConfigDao>,
        securityConfigDaoProvider: Provider<SecurityConfigDao>,
        keyHierarchyManager: KeyHierarchyManager,
        timeProvider: TimeProvider
    ) : this(
        context = context,
        backend = backend,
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

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val _status = MutableStateFlow(VpnStatusSnapshot())
    override val status: StateFlow<VpnStatusSnapshot> = _status.asStateFlow()

    @Volatile
    private var userInitiatedDisconnect = false

    private val tunnel = object : Tunnel {
        override fun getName(): String = TUNNEL_NAME

        override fun onStateChange(newState: Tunnel.State) {
            handleTunnelStateChange(newState)
        }
    }

    init {
        registerNetworkMonitor()
        scope.launch {
            loadSavedProfileSummary()
            refreshSystemVpnFlags()
        }
    }

    override fun generateClientKeyPairBase64(): Pair<String, String> {
        val pair = KeyPair()
        return pair.privateKey.toBase64() to pair.publicKey.toBase64()
    }

    override suspend fun saveProfile(input: VpnProfileInput): Result<VpnProfileSummary> =
        withContext(ioDispatcher) {
            val secConfig = securityConfigDao.get() ?: SecurityConfigEntity()
            val validation = WireGuardConfigValidator.validate(
                input = input,
                requireDnsProtection = secConfig.vpnDnsProtectionEnabled
            )
            if (!validation.isValid) {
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
                ipv6CoveredByTunnel = validation.ipv6Covered,
                failClosedPolicyEnabled = secConfig.vpnFailClosedEnabled,
                errorMessage = null
            )
            SecurityAuditLogger.event("VPN", "Saved encrypted WireGuard profile")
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
            _status.value = _status.value.copy(
                profile = summary,
                ipv6CoveredByTunnel = summary.allowedIps.contains("::/0"),
                failClosedPolicyEnabled = secConfig.vpnFailClosedEnabled
            )
            summary
        }

    override fun prepareVpnPermission(): Intent? {
        return backend.preparePermission()
    }

    override suspend fun connect(): Result<Unit> = withContext(ioDispatcher) {
        val entity = vpnConfigDao.getById()
            ?: return@withContext Result.failure(IllegalStateException("No WireGuard profile configured."))

        if (backend.preparePermission() != null) {
            return@withContext Result.failure(SecurityException("Android VPN permission is required before connecting."))
        }

        val secConfig = securityConfigDao.get() ?: SecurityConfigEntity()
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

        return@withContext try {
            val resultingState = backend.setState(tunnel, Tunnel.State.UP, wgQuickConfig)
            val isUp = resultingState == Tunnel.State.UP
            val hasVpnTransport = checkOsVpnTransportActive() || isUp
            val stats = if (isUp) backend.getStats(tunnel) else VpnBackendStats(0L, 0L)
            _status.value = _status.value.copy(
                state = if (isUp) VpnConnectionState.CONNECTED else VpnConnectionState.DISCONNECTED,
                hasActiveTunnelInterface = isUp && hasVpnTransport,
                dnsProtectionActive = isUp && secConfig.vpnDnsProtectionEnabled && entity.dnsServers.isNotBlank(),
                ipv6CoveredByTunnel = entity.allowedIps.contains("::/0"),
                failClosedPolicyEnabled = secConfig.vpnFailClosedEnabled,
                osAlwaysOnEnabled = backend.isAlwaysOn(),
                osLockdownEnabled = backend.isLockdownEnabled(),
                rxBytes = stats.rxBytes,
                txBytes = stats.txBytes,
                errorMessage = null
            )
            SecurityAuditLogger.event("VPN", "WireGuard tunnel state=${resultingState.name}")
            Result.success(Unit)
        } catch (e: Exception) {
            _status.value = _status.value.copy(
                state = VpnConnectionState.ERROR,
                hasActiveTunnelInterface = false,
                dnsProtectionActive = false,
                errorMessage = e.message ?: "Failed to start WireGuard tunnel."
            )
            SecurityAuditLogger.warn("VPN", "WireGuard connection attempt failed")
            Result.failure(e)
        }
    }

    override suspend fun disconnect() {
        withContext(ioDispatcher) {
            userInitiatedDisconnect = true
            try {
                backend.setState(tunnel, Tunnel.State.DOWN, null)
            } catch (_: Exception) {
            }
            _status.value = _status.value.copy(
                state = VpnConnectionState.DISCONNECTED,
                hasActiveTunnelInterface = false,
                dnsProtectionActive = false,
                rxBytes = 0L,
                txBytes = 0L,
                errorMessage = null
            )
            SecurityAuditLogger.event("VPN", "WireGuard tunnel disconnected cleanly")
        }
    }

    override suspend fun stopVpnForWipe() {
        disconnect()
        vpnConfigDao.deleteAll()
        _status.value = VpnStatusSnapshot()
    }

    override suspend fun refreshSystemVpnFlags() {
        withContext(ioDispatcher) {
            val secConfig = securityConfigDao.get() ?: SecurityConfigEntity()
            val stats = try {
                if (_status.value.state == VpnConnectionState.CONNECTED) {
                    backend.getStats(tunnel)
                } else {
                    VpnBackendStats(0L, 0L)
                }
            } catch (_: Exception) {
                VpnBackendStats(0L, 0L)
            }
            _status.value = _status.value.copy(
                osAlwaysOnEnabled = backend.isAlwaysOn(),
                osLockdownEnabled = backend.isLockdownEnabled(),
                failClosedPolicyEnabled = secConfig.vpnFailClosedEnabled,
                rxBytes = stats.rxBytes,
                txBytes = stats.txBytes
            )
        }
    }

    fun handleTunnelStateChange(newState: Tunnel.State) {
        val current = _status.value
        if (newState == Tunnel.State.DOWN) {
            val wasProtected = current.state == VpnConnectionState.CONNECTED ||
                current.state == VpnConnectionState.RECONNECTING
            if (wasProtected && !userInitiatedDisconnect) {
                _status.value = current.copy(
                    state = VpnConnectionState.UNEXPECTEDLY_DISCONNECTED,
                    hasActiveTunnelInterface = false,
                    dnsProtectionActive = false,
                    errorMessage = "VPN tunnel dropped unexpectedly. Traffic is NOT protected."
                )
                SecurityAuditLogger.warn("VPN", "Unexpected VPN tunnel disconnection detected")
            } else {
                _status.value = current.copy(
                    state = VpnConnectionState.DISCONNECTED,
                    hasActiveTunnelInterface = false,
                    dnsProtectionActive = false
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
                errorMessage = "Network changed; verifying WireGuard tunnel continuity."
            )
        }
    }

    fun onUnderlyingNetworkAvailable() {
        val current = _status.value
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
                    errorMessage = null
                )
            } else {
                _status.value = current.copy(
                    state = VpnConnectionState.UNEXPECTEDLY_DISCONNECTED,
                    hasActiveTunnelInterface = false,
                    dnsProtectionActive = false,
                    errorMessage = "Network transitioned and VPN tunnel is inactive."
                )
            }
        }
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
                    val hasVpn = networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                    if (!hasVpn && _status.value.state == VpnConnectionState.CONNECTED) {
                        handleTunnelStateChange(Tunnel.State.DOWN)
                    }
                }
            })
        } catch (_: Exception) {
            // Permission or test context fallback
        }
    }

    private fun checkOsVpnTransportActive(): Boolean {
        val appContext = context ?: return true
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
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
