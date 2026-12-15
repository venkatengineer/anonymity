package com.veil.vault.core.network.security

import com.veil.vault.domain.model.NetworkDevice
import com.veil.vault.domain.model.RouterControlStatus
import com.veil.vault.domain.repository.RouterIntegrationAdapter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Honest router-integration adapter respecting Android OS boundaries.
 *
 * Ordinary unprivileged Android apps cannot universally block or kick arbitrary LAN clients
 * from consumer routers without an explicit authenticated vendor API (e.g. OpenWrt ubus /
 * UPnP/TR-069 / vendor API credentials). When none is configured, VEIL clearly reports the
 * limitation and instructs the user to use router admin controls or Android's VPN lockdown.
 */
@Singleton
class AndroidRouterIntegrationAdapter @Inject constructor() : RouterIntegrationAdapter {

    private val _controlStatus = MutableStateFlow(defaultStatus(null))
    override val controlStatus: StateFlow<RouterControlStatus> = _controlStatus.asStateFlow()

    override suspend fun refreshRouterCapabilities(gatewayIp: String?): RouterControlStatus {
        val status = defaultStatus(gatewayIp)
        _controlStatus.value = status
        return status
    }

    override suspend fun blockClientOnRouter(device: NetworkDevice): Result<Unit> {
        return Result.failure(
            UnsupportedOperationException(
                "Router client blocking requires an authenticated router management API (e.g., OpenWrt/UniFi credentials). " +
                    "Unprivileged Android applications cannot modify third-party router ACLs."
            )
        )
    }

    private fun defaultStatus(gatewayIp: String?): RouterControlStatus {
        val gwInfo = if (!gatewayIp.isNullOrBlank()) "Gateway $gatewayIp detected, " else ""
        return RouterControlStatus(
            isSupportedRouterConnected = false,
            summary = "${gwInfo}no authenticated router management API configured.",
            fallbackGuidance = "To isolate or block ${if (!gatewayIp.isNullOrBlank()) "clients on $gatewayIp" else "unknown LAN devices"}, " +
                "open your router admin portal directly, enable AP/client isolation, or enable VEIL WireGuard VPN with OS Lockdown."
        )
    }
}
