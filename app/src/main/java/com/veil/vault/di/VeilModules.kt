package com.veil.vault.di

import com.veil.vault.core.browser.GeckoBrowserSessionManager
import com.veil.vault.core.crypto.AndroidKeystoreRootKeyStore
import com.veil.vault.core.crypto.BouncyCastleArgon2KeyDerivator
import com.veil.vault.core.crypto.PasswordKeyDerivator
import com.veil.vault.core.crypto.RootKeyStore
import com.veil.vault.core.database.VeilDatabase
import com.veil.vault.core.database.VeilDatabaseManager
import com.veil.vault.core.database.dao.ApprovedDeviceDao
import com.veil.vault.core.database.dao.CredentialDao
import com.veil.vault.core.database.dao.KeyRegistryDao
import com.veil.vault.core.database.dao.SecurityConfigDao
import com.veil.vault.core.database.dao.VaultItemDao
import com.veil.vault.core.database.dao.VpnConfigDao
import com.veil.vault.core.motion.AndroidMotionDetectionManager
import com.veil.vault.core.motion.VeilEmergencyLockManager
import com.veil.vault.core.network.AndroidNetworkSecurityManager
import com.veil.vault.core.security.SystemTimeProvider
import com.veil.vault.core.security.TimeProvider
import com.veil.vault.core.vpn.AndroidWireGuardBackendAdapter
import com.veil.vault.core.vpn.VpnBackendAdapter
import com.veil.vault.core.vpn.WireGuardVpnManager
import com.veil.vault.core.wipe.VeilWipeManager
import com.veil.vault.data.repository.ApprovedDeviceRepositoryImpl
import com.veil.vault.data.repository.SecuritySettingsRepositoryImpl
import com.veil.vault.data.repository.VaultRepositoryImpl
import com.veil.vault.domain.repository.ApprovedDeviceRepository
import com.veil.vault.domain.repository.BrowserSessionManager
import com.veil.vault.domain.repository.EmergencyLockManager
import com.veil.vault.domain.repository.MotionDetectionManager
import com.veil.vault.domain.repository.NetworkSecurityManager
import com.veil.vault.domain.repository.SecuritySettingsRepository
import com.veil.vault.domain.repository.VaultRepository
import com.veil.vault.domain.repository.VpnManager
import com.veil.vault.domain.repository.WipeManager
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class VeilBindingsModule {

    @Binds
    @Singleton
    abstract fun bindRootKeyStore(impl: AndroidKeystoreRootKeyStore): RootKeyStore

    @Binds
    @Singleton
    abstract fun bindPasswordKeyDerivator(impl: BouncyCastleArgon2KeyDerivator): PasswordKeyDerivator

    @Binds
    @Singleton
    abstract fun bindTimeProvider(impl: SystemTimeProvider): TimeProvider

    @Binds
    @Singleton
    abstract fun bindVaultRepository(impl: VaultRepositoryImpl): VaultRepository

    @Binds
    @Singleton
    abstract fun bindSecuritySettingsRepository(impl: SecuritySettingsRepositoryImpl): SecuritySettingsRepository

    @Binds
    @Singleton
    abstract fun bindApprovedDeviceRepository(impl: ApprovedDeviceRepositoryImpl): ApprovedDeviceRepository

    @Binds
    @Singleton
    abstract fun bindBrowserSessionManager(impl: GeckoBrowserSessionManager): BrowserSessionManager

    @Binds
    @Singleton
    abstract fun bindVpnBackendAdapter(impl: AndroidWireGuardBackendAdapter): VpnBackendAdapter

    @Binds
    @Singleton
    abstract fun bindVpnManager(impl: WireGuardVpnManager): VpnManager

    @Binds
    @Singleton
    abstract fun bindNetworkSecurityManager(impl: AndroidNetworkSecurityManager): NetworkSecurityManager

    @Binds
    @Singleton
    abstract fun bindEmergencyLockManager(impl: VeilEmergencyLockManager): EmergencyLockManager

    @Binds
    @Singleton
    abstract fun bindMotionDetectionManager(impl: AndroidMotionDetectionManager): MotionDetectionManager

    @Binds
    @Singleton
    abstract fun bindWipeManager(impl: VeilWipeManager): WipeManager
}

/**
 * Provides DAO delegates backed by [VeilDatabaseManager] so that closing and
 * deleting the encrypted database during Emergency Wipe never leaves stale DAO references.
 */
@Module
@InstallIn(SingletonComponent::class)
object VeilDatabaseModule {

    @Provides
    fun provideVeilDatabase(manager: VeilDatabaseManager): VeilDatabase = manager.getDatabase()

    @Provides
    fun provideCredentialDao(manager: VeilDatabaseManager): CredentialDao = manager.credentialDao()

    @Provides
    fun provideVaultItemDao(manager: VeilDatabaseManager): VaultItemDao = manager.vaultItemDao()

    @Provides
    fun provideKeyRegistryDao(manager: VeilDatabaseManager): KeyRegistryDao = manager.keyRegistryDao()

    @Provides
    fun provideSecurityConfigDao(manager: VeilDatabaseManager): SecurityConfigDao = manager.securityConfigDao()

    @Provides
    fun provideApprovedDeviceDao(manager: VeilDatabaseManager): ApprovedDeviceDao = manager.approvedDeviceDao()

    @Provides
    fun provideVpnConfigDao(manager: VeilDatabaseManager): VpnConfigDao = manager.vpnConfigDao()
}
