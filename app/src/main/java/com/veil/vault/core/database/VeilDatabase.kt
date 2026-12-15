package com.veil.vault.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.veil.vault.core.database.dao.ApprovedDeviceDao
import com.veil.vault.core.database.dao.CredentialDao
import com.veil.vault.core.database.dao.KeyRegistryDao
import com.veil.vault.core.database.dao.SecurityConfigDao
import com.veil.vault.core.database.dao.VaultItemDao
import com.veil.vault.core.database.dao.VpnConfigDao
import com.veil.vault.core.database.entities.ApprovedDeviceEntity
import com.veil.vault.core.database.entities.CredentialEntity
import com.veil.vault.core.database.entities.KeyRegistryEntity
import com.veil.vault.core.database.entities.SecurityConfigEntity
import com.veil.vault.core.database.entities.VaultItemEntity
import com.veil.vault.core.database.entities.VpnConfigEntity

@Database(
    entities = [
        CredentialEntity::class,
        VaultItemEntity::class,
        KeyRegistryEntity::class,
        SecurityConfigEntity::class,
        ApprovedDeviceEntity::class,
        VpnConfigEntity::class
    ],
    version = 1,
    exportSchema = true
)
@TypeConverters(VeilDatabaseConverters::class)
abstract class VeilDatabase : RoomDatabase() {
    abstract fun credentialDao(): CredentialDao
    abstract fun vaultItemDao(): VaultItemDao
    abstract fun keyRegistryDao(): KeyRegistryDao
    abstract fun securityConfigDao(): SecurityConfigDao
    abstract fun approvedDeviceDao(): ApprovedDeviceDao
    abstract fun vpnConfigDao(): VpnConfigDao

    companion object {
        const val DATABASE_NAME = "veil_vault.db"
    }
}
