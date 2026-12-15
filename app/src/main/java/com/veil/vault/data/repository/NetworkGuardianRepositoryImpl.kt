package com.veil.vault.data.repository

import com.veil.vault.core.database.dao.NetworkGuardianDao
import com.veil.vault.core.database.entities.NetworkSecurityEventEntity
import com.veil.vault.core.database.entities.TrustedGuardianDeviceEntity
import com.veil.vault.core.database.entities.TrustedNetworkEntity
import com.veil.vault.core.security.TimeProvider
import com.veil.vault.domain.model.DeviceTrustState
import com.veil.vault.domain.model.EventSourceType
import com.veil.vault.domain.model.GuardianBluetoothDevice
import com.veil.vault.domain.model.NetworkDevice
import com.veil.vault.domain.model.NetworkSecurityEvent
import com.veil.vault.domain.model.NetworkSecurityEventType
import com.veil.vault.domain.model.SecurityEventSeverity
import com.veil.vault.domain.model.TrustedDevice
import com.veil.vault.domain.model.TrustedNetwork
import com.veil.vault.domain.model.WifiConnectionSnapshot
import com.veil.vault.domain.repository.NetworkGuardianRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

@Singleton
class NetworkGuardianRepositoryImpl @Inject constructor(
    private val daoProvider: Provider<NetworkGuardianDao>,
    private val timeProvider: TimeProvider
) : NetworkGuardianRepository {

    override fun observeTrustedNetworks(): Flow<List<TrustedNetwork>> {
        return daoProvider.get().observeTrustedNetworks().map { list ->
            list.map { it.toDomain() }
        }
    }

    override fun observeTrustedDevices(): Flow<List<TrustedDevice>> {
        return daoProvider.get().observeTrustedDevices().map { list ->
            list.map { it.toDomain() }
        }
    }

    override fun observeSecurityEvents(): Flow<List<NetworkSecurityEvent>> {
        return daoProvider.get().observeSecurityEvents().map { list ->
            list.mapNotNull { it.toDomainOrNull() }
        }
    }

    override suspend fun trustNetwork(snapshot: WifiConnectionSnapshot): TrustedNetwork? {
        val ssid = snapshot.ssid?.takeIf { it.isNotBlank() } ?: return null
        val key = buildNetworkKey(ssid)
        val now = timeProvider.wallClockEpochMs()
        val existing = daoProvider.get().getTrustedNetwork(key)
        val entity = TrustedNetworkEntity(
            networkKey = key,
            ssid = ssid,
            bssid = snapshot.bssid ?: existing?.bssid,
            gatewayIp = snapshot.gatewayIp ?: existing?.gatewayIp,
            securityLabel = snapshot.securityLabel,
            trustedAtEpochMs = existing?.trustedAtEpochMs ?: now,
            lastConnectedEpochMs = now,
            connectionCount = (existing?.connectionCount ?: 0) + 1
        )
        daoProvider.get().upsertTrustedNetwork(entity)
        return entity.toDomain()
    }

    override suspend fun removeTrustedNetwork(networkKey: String) {
        daoProvider.get().deleteTrustedNetwork(networkKey)
    }

    override suspend fun recordNetworkConnectionIfChanged(snapshot: WifiConnectionSnapshot) {
        val ssid = snapshot.ssid?.takeIf { it.isNotBlank() } ?: return
        val key = buildNetworkKey(ssid)
        val existing = daoProvider.get().getTrustedNetwork(key) ?: return
        val now = timeProvider.wallClockEpochMs()
        daoProvider.get().upsertTrustedNetwork(
            existing.copy(
                bssid = snapshot.bssid ?: existing.bssid,
                gatewayIp = snapshot.gatewayIp ?: existing.gatewayIp,
                securityLabel = snapshot.securityLabel,
                lastConnectedEpochMs = now,
                connectionCount = existing.connectionCount + 1
            )
        )
    }

    override suspend fun markDevicesTrustState(
        deviceIds: Set<String>,
        trustState: DeviceTrustState
    ) {
        if (deviceIds.isEmpty()) return
        if (trustState != DeviceTrustState.TRUSTED) {
            daoProvider.get().deleteTrustedDevices(deviceIds.toList())
        }
    }

    override suspend fun trustNetworkDevices(
        devices: List<NetworkDevice>,
        associatedWithVeil: Boolean
    ) {
        if (devices.isEmpty()) return
        val now = timeProvider.wallClockEpochMs()
        val entities = devices.map { device ->
            TrustedGuardianDeviceEntity(
                deviceId = device.deviceId,
                source = EventSourceType.WIFI.name,
                label = device.displayName.ifBlank { device.ipAddress },
                hardwareOrIpIdentifier = device.macAddress ?: device.ipAddress,
                secondaryIdentifier = device.ipAddress,
                vendorOrType = device.vendorName ?: device.category.name,
                trustedAtEpochMs = now,
                lastSeenEpochMs = device.lastSeenEpochMs,
                associatedWithVeil = associatedWithVeil,
                cryptoDeviceId = null
            )
        }
        daoProvider.get().upsertTrustedDevices(entities)
    }

    override suspend fun trustBluetoothDevices(
        devices: List<GuardianBluetoothDevice>,
        associatedWithVeil: Boolean
    ) {
        if (devices.isEmpty()) return
        val now = timeProvider.wallClockEpochMs()
        val entities = devices.map { dev ->
            TrustedGuardianDeviceEntity(
                deviceId = dev.deviceId,
                source = EventSourceType.BLUETOOTH.name,
                label = dev.name.ifBlank { dev.address ?: "Bluetooth Device" },
                hardwareOrIpIdentifier = dev.address ?: dev.deviceId,
                secondaryIdentifier = dev.advertisedServices.take(3).joinToString(", ").ifBlank { null },
                vendorOrType = dev.deviceType.name,
                trustedAtEpochMs = now,
                lastSeenEpochMs = dev.lastDiscoveredEpochMs,
                associatedWithVeil = associatedWithVeil || dev.isAssociatedWithVeil,
                cryptoDeviceId = null
            )
        }
        daoProvider.get().upsertTrustedDevices(entities)
    }

    override suspend fun untrustDevices(deviceIds: Set<String>) {
        if (deviceIds.isEmpty()) return
        daoProvider.get().deleteTrustedDevices(deviceIds.toList())
    }

    override suspend fun getTrustedDeviceIds(): Set<String> {
        return daoProvider.get().getTrustedDeviceIds().toSet()
    }

    override suspend fun recordEvent(
        eventType: NetworkSecurityEventType,
        source: EventSourceType,
        referenceId: String?,
        referenceLabel: String,
        severity: SecurityEventSeverity,
        supportingEvidence: String
    ) {
        val entity = NetworkSecurityEventEntity(
            eventId = UUID.randomUUID().toString(),
            eventType = eventType.name,
            timestampEpochMs = timeProvider.wallClockEpochMs(),
            source = source.name,
            referenceId = referenceId,
            referenceLabel = referenceLabel,
            severity = severity.name,
            supportingEvidence = supportingEvidence,
            acknowledged = false
        )
        daoProvider.get().insertEvent(entity)
    }

    override suspend fun acknowledgeEvent(eventId: String) {
        daoProvider.get().acknowledgeEvent(eventId)
    }

    override suspend fun acknowledgeAllEvents() {
        daoProvider.get().acknowledgeAllEvents()
    }

    companion object {
        fun buildNetworkKey(ssid: String): String = "wifi:${ssid.trim()}"
    }
}

private fun TrustedNetworkEntity.toDomain() = TrustedNetwork(
    networkKey = networkKey,
    ssid = ssid,
    bssid = bssid,
    gatewayIp = gatewayIp,
    securityLabel = securityLabel,
    trustedAtEpochMs = trustedAtEpochMs,
    lastConnectedEpochMs = lastConnectedEpochMs,
    connectionCount = connectionCount
)

private fun TrustedGuardianDeviceEntity.toDomain() = TrustedDevice(
    deviceId = deviceId,
    source = runCatching { EventSourceType.valueOf(source) }.getOrDefault(EventSourceType.WIFI),
    label = label,
    hardwareOrIpIdentifier = hardwareOrIpIdentifier,
    secondaryIdentifier = secondaryIdentifier,
    vendorOrType = vendorOrType,
    trustedAtEpochMs = trustedAtEpochMs,
    lastSeenEpochMs = lastSeenEpochMs,
    associatedWithVeil = associatedWithVeil,
    cryptoDeviceId = cryptoDeviceId
)

private fun NetworkSecurityEventEntity.toDomainOrNull(): NetworkSecurityEvent? {
    val parsedType = runCatching { NetworkSecurityEventType.valueOf(eventType) }.getOrNull() ?: return null
    val parsedSource = runCatching { EventSourceType.valueOf(source) }.getOrNull() ?: EventSourceType.SYSTEM_PERMISSIONS
    val parsedSeverity = runCatching { SecurityEventSeverity.valueOf(severity) }.getOrNull() ?: SecurityEventSeverity.INFORMATIONAL
    return NetworkSecurityEvent(
        eventId = eventId,
        eventType = parsedType,
        timestampEpochMs = timestampEpochMs,
        source = parsedSource,
        referenceId = referenceId,
        referenceLabel = referenceLabel,
        severity = parsedSeverity,
        supportingEvidence = supportingEvidence,
        acknowledged = acknowledged
    )
}
