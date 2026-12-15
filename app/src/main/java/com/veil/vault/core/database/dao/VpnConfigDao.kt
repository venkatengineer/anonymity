package com.veil.vault.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.veil.vault.core.database.entities.VpnConfigEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface VpnConfigDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(config: VpnConfigEntity)

    @Query("SELECT * FROM vpn_configs WHERE profileId = :profileId LIMIT 1")
    suspend fun getById(profileId: String = VpnConfigEntity.DEFAULT_PROFILE_ID): VpnConfigEntity?

    @Query("SELECT * FROM vpn_configs WHERE profileId = :profileId LIMIT 1")
    fun observeById(profileId: String = VpnConfigEntity.DEFAULT_PROFILE_ID): Flow<VpnConfigEntity?>

    @Query("DELETE FROM vpn_configs")
    suspend fun deleteAll()
}
