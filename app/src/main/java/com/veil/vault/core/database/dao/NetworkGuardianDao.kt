package com.veil.vault.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.veil.vault.core.database.entities.NetworkSecurityEventEntity
import com.veil.vault.core.database.entities.TrustedGuardianDeviceEntity
import com.veil.vault.core.database.entities.TrustedNetworkEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface NetworkGuardianDao {

    @Query("SELECT * FROM trusted_networks ORDER BY lastConnectedEpochMs DESC")
    fun observeTrustedNetworks(): Flow<List<TrustedNetworkEntity>>

    @Query("SELECT * FROM trusted_networks WHERE networkKey = :networkKey LIMIT 1")
    suspend fun getTrustedNetwork(networkKey: String): TrustedNetworkEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrustedNetwork(entity: TrustedNetworkEntity)

    @Query("DELETE FROM trusted_networks WHERE networkKey = :networkKey")
    suspend fun deleteTrustedNetwork(networkKey: String)

    @Query("SELECT * FROM trusted_guardian_devices ORDER BY trustedAtEpochMs DESC")
    fun observeTrustedDevices(): Flow<List<TrustedGuardianDeviceEntity>>

    @Query("SELECT deviceId FROM trusted_guardian_devices")
    suspend fun getTrustedDeviceIds(): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrustedDevices(entities: List<TrustedGuardianDeviceEntity>)

    @Query("DELETE FROM trusted_guardian_devices WHERE deviceId IN (:deviceIds)")
    suspend fun deleteTrustedDevices(deviceIds: List<String>)

    @Query("SELECT * FROM network_security_events ORDER BY timestampEpochMs DESC LIMIT 200")
    fun observeSecurityEvents(): Flow<List<NetworkSecurityEventEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEvent(entity: NetworkSecurityEventEntity)

    @Query("UPDATE network_security_events SET acknowledged = 1 WHERE eventId = :eventId")
    suspend fun acknowledgeEvent(eventId: String)

    @Query("UPDATE network_security_events SET acknowledged = 1")
    suspend fun acknowledgeAllEvents()
}
