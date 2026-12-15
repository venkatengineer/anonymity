package com.veil.vault.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.veil.vault.core.database.entities.VaultItemEntity
import com.veil.vault.core.database.entities.VaultItemType
import kotlinx.coroutines.flow.Flow

@Dao
interface VaultItemDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: VaultItemEntity)

    @Query("SELECT * FROM vault_items WHERE itemId = :itemId LIMIT 1")
    suspend fun getById(itemId: String): VaultItemEntity?

    @Query("SELECT * FROM vault_items WHERE itemType = :type ORDER BY createdAt DESC")
    fun observeByType(type: VaultItemType): Flow<List<VaultItemEntity>>

    @Query("SELECT * FROM vault_items WHERE itemType = :type ORDER BY createdAt DESC")
    suspend fun getByType(type: VaultItemType): List<VaultItemEntity>

    @Query("SELECT * FROM vault_items")
    suspend fun getAll(): List<VaultItemEntity>

    @Query("SELECT COUNT(*) FROM vault_items WHERE itemType = :type")
    fun observeCountByType(type: VaultItemType): Flow<Int>

    @Query("DELETE FROM vault_items WHERE itemId = :itemId")
    suspend fun deleteById(itemId: String)

    @Query("DELETE FROM vault_items")
    suspend fun deleteAll()
}
