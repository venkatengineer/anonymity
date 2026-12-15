package com.veil.vault.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.veil.vault.core.database.entities.CredentialEntity
import com.veil.vault.core.database.entities.CredentialType
import kotlinx.coroutines.flow.Flow

@Dao
interface CredentialDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(credential: CredentialEntity)

    @Query("SELECT * FROM credentials WHERE credentialType = :type LIMIT 1")
    suspend fun getByType(type: CredentialType): CredentialEntity?

    @Query("SELECT * FROM credentials")
    suspend fun getAll(): List<CredentialEntity>

    @Query("SELECT credentialType FROM credentials")
    fun observeRegisteredTypes(): Flow<List<CredentialType>>

    @Query("SELECT COUNT(*) FROM credentials")
    suspend fun count(): Int

    @Query("DELETE FROM credentials WHERE credentialType = :type")
    suspend fun deleteByType(type: CredentialType)

    @Query("DELETE FROM credentials")
    suspend fun deleteAll()
}
