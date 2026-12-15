package com.veil.vault.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.veil.vault.core.database.entities.SecurityConfigEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SecurityConfigDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(config: SecurityConfigEntity)

    @Query("SELECT * FROM security_config WHERE id = 1 LIMIT 1")
    suspend fun get(): SecurityConfigEntity?

    @Query("SELECT * FROM security_config WHERE id = 1 LIMIT 1")
    fun observe(): Flow<SecurityConfigEntity?>

    @Query("DELETE FROM security_config")
    suspend fun deleteAll()
}
