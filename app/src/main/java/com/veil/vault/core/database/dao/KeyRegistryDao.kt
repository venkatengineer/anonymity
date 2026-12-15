package com.veil.vault.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.veil.vault.core.database.entities.KeyRegistryEntity

@Dao
interface KeyRegistryDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: KeyRegistryEntity)

    @Query("SELECT * FROM key_registry WHERE keyType = :keyType ORDER BY keyVersion DESC LIMIT 1")
    suspend fun getLatestByType(keyType: String): KeyRegistryEntity?

    @Query("SELECT * FROM key_registry WHERE keyId = :keyId LIMIT 1")
    suspend fun getById(keyId: String): KeyRegistryEntity?

    @Query("SELECT * FROM key_registry")
    suspend fun getAll(): List<KeyRegistryEntity>

    @Query("DELETE FROM key_registry")
    suspend fun deleteAll()
}
