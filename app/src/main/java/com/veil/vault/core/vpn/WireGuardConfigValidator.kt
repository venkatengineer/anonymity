package com.veil.vault.core.vpn

import com.veil.vault.domain.repository.VpnProfileInput
import com.wireguard.config.Config
import com.wireguard.crypto.Key
import java.io.BufferedReader
import java.io.StringReader

/**
 * Validates and parses explicit WireGuard `.conf` configurations, Curve25519 keys,
 * endpoints, DNS servers, and AllowedIPs to prevent DNS leaks or invalid tunnels.
 */
object WireGuardConfigValidator {

    data class ValidationResult(
        val isValid: Boolean,
        val errorMessage: String? = null,
        val ipv6Covered: Boolean = false,
        val hasExplicitDns: Boolean = false
    )

    fun parseWgQuickConfig(profileName: String, rawWgQuick: String): Result<VpnProfileInput> {
        return try {
            val parsed = Config.parse(BufferedReader(StringReader(rawWgQuick)))
            val iface = parsed.`interface`
            val peer = parsed.peers.firstOrNull()
                ?: return Result.failure(IllegalArgumentException("WireGuard config must define at least one [Peer]."))

            val endpoint = peer.endpoint.orElse(null)?.toString()
                ?: return Result.failure(IllegalArgumentException("WireGuard [Peer] must define an Endpoint."))

            val addresses = iface.addresses.joinToString(", ") { it.toString() }
            if (addresses.isBlank()) {
                return Result.failure(IllegalArgumentException("WireGuard [Interface] must define Address."))
            }

            val dns = iface.dnsServers.joinToString(", ") { it.hostAddress ?: it.toString() }
            val allowedIps = if (peer.allowedIps.isEmpty()) {
                "0.0.0.0/0, ::/0"
            } else {
                peer.allowedIps.joinToString(", ") { it.toString() }
            }
            val mtu = iface.mtu.orElse(1280)

            Result.success(
                VpnProfileInput(
                    profileName = profileName.ifBlank { "Imported WireGuard Profile" },
                    endpointHostPort = endpoint,
                    serverPublicKey = peer.publicKey.toBase64(),
                    clientPrivateKey = iface.keyPair.privateKey.toBase64(),
                    clientAddressCidr = addresses,
                    dnsServers = dns,
                    allowedIps = allowedIps,
                    mtu = mtu
                )
            )
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException(e.message ?: "Invalid WireGuard .conf format."))
        }
    }

    fun validate(input: VpnProfileInput, requireDnsProtection: Boolean): ValidationResult {
        if (input.profileName.isBlank()) {
            return ValidationResult(false, "Profile name is required.")
        }
        if (!isValidEndpoint(input.endpointHostPort)) {
            return ValidationResult(false, "Valid WireGuard endpoint (host:port) is required.")
        }
        try {
            Key.fromBase64(input.serverPublicKey.trim())
        } catch (_: Exception) {
            return ValidationResult(false, "Invalid WireGuard server public key (Base64 Curve25519).")
        }
        try {
            Key.fromBase64(input.clientPrivateKey.trim())
        } catch (_: Exception) {
            return ValidationResult(false, "Invalid WireGuard client private key (Base64 Curve25519).")
        }
        if (input.clientAddressCidr.isBlank() || !input.clientAddressCidr.contains("/")) {
            return ValidationResult(false, "Client interface CIDR address is required (e.g. 10.8.0.2/32).")
        }
        val dnsList = input.dnsServers.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        if (requireDnsProtection && dnsList.isEmpty()) {
            return ValidationResult(false, "Explicit tunnel DNS server is required when DNS leak protection is enabled.")
        }
        val allowed = input.allowedIps.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        if (allowed.isEmpty()) {
            return ValidationResult(false, "AllowedIPs cannot be empty.")
        }
        val ipv6Covered = allowed.any { it == "::/0" || it.contains(":") }
        return ValidationResult(
            isValid = true,
            ipv6Covered = ipv6Covered,
            hasExplicitDns = dnsList.isNotEmpty()
        )
    }

    fun buildWgQuickConfig(input: VpnProfileInput, dnsProtectionEnabled: Boolean): String {
        val sb = StringBuilder()
        sb.appendLine("[Interface]")
        sb.appendLine("PrivateKey = ${input.clientPrivateKey.trim()}")
        sb.appendLine("Address = ${input.clientAddressCidr.trim()}")
        if (dnsProtectionEnabled && input.dnsServers.isNotBlank()) {
            sb.appendLine("DNS = ${input.dnsServers.trim()}")
        }
        if (input.mtu in 1280..1500) {
            sb.appendLine("MTU = ${input.mtu}")
        }
        sb.appendLine()
        sb.appendLine("[Peer]")
        sb.appendLine("PublicKey = ${input.serverPublicKey.trim()}")
        sb.appendLine("Endpoint = ${input.endpointHostPort.trim()}")
        sb.appendLine("AllowedIPs = ${input.allowedIps.trim()}")
        sb.appendLine("PersistentKeepalive = 25")
        return sb.toString()
    }

    private fun isValidEndpoint(raw: String): Boolean {
        val trimmed = raw.trim()
        val lastColon = trimmed.lastIndexOf(':')
        if (lastColon <= 0 || lastColon == trimmed.length - 1) return false
        val host = trimmed.substring(0, lastColon).trim('[', ']')
        val port = trimmed.substring(lastColon + 1).toIntOrNull() ?: return false
        return host.isNotBlank() && port in 1..65535
    }
}
