package com.veil.vault.core.network.discovery

import com.veil.vault.domain.model.GuardianDeviceCategory
import java.util.Locale

/**
 * Deterministic vendor & device-category classifier derived strictly from accessible
 * IEEE MAC OUI prefixes and advertised DNS-SD / GATT service names. Never invents data.
 */
object OuiVendorLookup {

    private val ouiPrefixes = mapOf(
        "00:1A:2B" to "Ayecom",
        "00:50:56" to "VMware",
        "08:00:27" to "VirtualBox",
        "14:91:82" to "Belkin / Linksys",
        "18:B4:30" to "Nest / Google",
        "24:5E:BE" to "QNAP",
        "28:CF:E9" to "Apple",
        "3C:5A:B4" to "Google",
        "44:D9:E7" to "Ubiquiti",
        "50:C7:BF" to "TP-Link",
        "60:38:E0" to "Belkin",
        "74:DA:38" to "Edimax",
        "80:2A:A8" to "Ubiquiti",
        "98:DE:D0" to "TP-Link",
        "A4:2B:B0" to "TP-Link",
        "B8:27:EB" to "Raspberry Pi",
        "D8:50:E6" to "ASUS",
        "DC:A6:32" to "Raspberry Pi",
        "E4:5F:01" to "Raspberry Pi",
        "F4:F5:D8" to "Google"
    )

    fun resolveVendorFromMac(mac: String?): String? {
        if (mac.isNullOrBlank()) return null
        val normalized = mac.trim().uppercase(Locale.US)
        if (normalized.length < 8) return null
        val prefix = normalized.take(8)
        return ouiPrefixes[prefix]
    }

    fun inferCategoryFromServices(
        services: List<String>,
        isGateway: Boolean
    ): GuardianDeviceCategory {
        if (isGateway) return GuardianDeviceCategory.ROUTER_GATEWAY
        val joined = services.joinToString(" ").lowercase(Locale.US)
        return when {
            "_ipp" in joined || "_printer" in joined -> GuardianDeviceCategory.PRINTER_OR_PERIPHERAL
            "_googlecast" in joined || "_airplay" in joined || "_raop" in joined -> GuardianDeviceCategory.MEDIA_OR_CAST
            "_ssh" in joined || "_smb" in joined || "_sftp" in joined -> GuardianDeviceCategory.COMPUTE_HOST
            "_http" in joined || "_https" in joined -> GuardianDeviceCategory.COMPUTE_HOST
            else -> GuardianDeviceCategory.UNKNOWN
        }
    }
}
