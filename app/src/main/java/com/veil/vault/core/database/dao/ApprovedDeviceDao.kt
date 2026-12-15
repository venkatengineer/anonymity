package com.veil.vault.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.veil.vault.core.database.entities.ApprovedDeviceEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ApprovedDeviceDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(device: ApprovedDeviceEntity)

    @Query("SELECT * FROM approved_devices ORDER BY approvedAtEpochMs DESC")
    fun observeAll(): Flow<List<ApprovedDeviceEntity>>

    @Query("SELECT * FROM approved_devices ORDER BY approvedAtEpochMs DESC")
    suspend fun getAll(): List<ApprovedDeviceEntity>

    @Query("SELECT * FROM approved_devices WHERE deviceId = :deviceId LIMIT 1")
    suspend fun getById(deviceId: String): ApprovedDeviceEntity?

    @Query("DELETE FROM approved_devices WHERE deviceId = :deviceId")
    suspend fun deleteById(deviceId: String)

    @Query("DELETE FROM approved_devices")
    suspend fun deleteAll()
}
