package com.veil.vault.core.database

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteOpenHelper
import com.veil.vault.core.crypto.MemoryCleaner
import com.veil.vault.core.database.dao.ApprovedDeviceDao
import com.veil.vault.core.database.dao.CredentialDao
import com.veil.vault.core.database.dao.KeyRegistryDao
import com.veil.vault.core.database.dao.NetworkGuardianDao
import com.veil.vault.core.database.dao.SecurityConfigDao
import com.veil.vault.core.database.dao.VaultItemDao
import com.veil.vault.core.database.dao.VpnConfigDao
import dagger.hilt.android.qualifiers.ApplicationContext
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Owns the lifecycle of the SQLCipher-encrypted [VeilDatabase] instance so that
 * Emergency Wipe can safely close open SQLite handles, delete database files, and
 * reopen a fresh encrypted database upon reset.
 */
@Singleton
class VeilDatabaseManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val passphraseProvider: DatabasePassphraseProvider
) {
    private val lock = Any()
    @Volatile
    private var instance: VeilDatabase? = null

    fun getDatabase(): VeilDatabase {
        instance?.let { if (it.isOpen) return it }
        synchronized(lock) {
            instance?.let { if (it.isOpen) return it }
            System.loadLibrary("sqlcipher")
            val passphrase = passphraseProvider.obtainPassphraseBytes()
            val factory: SupportSQLiteOpenHelper.Factory = SupportOpenHelperFactory(passphrase)
            val db = Room.databaseBuilder(
                context.applicationContext,
                VeilDatabase::class.java,
                VeilDatabase.DATABASE_NAME
            )
                .openHelperFactory(factory)
                .addMigrations(*VeilDatabaseMigrations.ALL_MIGRATIONS)
                .fallbackToDestructiveMigration(false)
                .build()
            MemoryCleaner.wipe(passphrase)
            instance = db
            return db
        }
    }

    fun closeAndDeleteDatabaseFiles() {
        synchronized(lock) {
            try {
                instance?.close()
            } catch (_: Exception) {
                // Continue cleanup even if close encounters an error
            } finally {
                instance = null
            }
            context.deleteDatabase(VeilDatabase.DATABASE_NAME)
            val dbFile = context.getDatabasePath(VeilDatabase.DATABASE_NAME)
            listOf("", "-wal", "-shm", "-journal").forEach { suffix ->
                val f = java.io.File("${dbFile.absolutePath}$suffix")
                if (f.exists()) f.delete()
            }
            passphraseProvider.destroyDbKeyMaterial()
        }
    }

    fun credentialDao(): CredentialDao = getDatabase().credentialDao()
    fun vaultItemDao(): VaultItemDao = getDatabase().vaultItemDao()
    fun keyRegistryDao(): KeyRegistryDao = getDatabase().keyRegistryDao()
    fun securityConfigDao(): SecurityConfigDao = getDatabase().securityConfigDao()
    fun approvedDeviceDao(): ApprovedDeviceDao = getDatabase().approvedDeviceDao()
    fun vpnConfigDao(): VpnConfigDao = getDatabase().vpnConfigDao()
    fun networkGuardianDao(): NetworkGuardianDao = getDatabase().networkGuardianDao()
}
