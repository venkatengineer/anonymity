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
import com.veil.vault.core.database.dao.NetworkGuardianDao
import com.veil.vault.core.database.dao.SecurityConfigDao
import com.veil.vault.core.database.dao.VaultItemDao
import com.veil.vault.core.database.dao.VpnConfigDao
import com.veil.vault.core.motion.AndroidMotionDetectionManager
import com.veil.vault.core.motion.VeilEmergencyLockManager
import com.veil.vault.core.network.AndroidNetworkSecurityManager
import com.veil.vault.core.network.discovery.BluetoothIntelligenceEngine
import com.veil.vault.core.network.discovery.WifiIntelligenceEngine
import com.veil.vault.core.network.permissions.NetworkPermissionManager
import com.veil.vault.core.network.security.AndroidRouterIntegrationAdapter
import com.veil.vault.core.security.SystemTimeProvider
import com.veil.vault.core.security.TimeProvider
import com.veil.vault.core.vpn.AndroidVpnPermissionManager
import com.veil.vault.core.vpn.AndroidWireGuardBackendAdapter
import com.veil.vault.core.vpn.VpnBackendAdapter
import com.veil.vault.core.vpn.WireGuardVpnManager
import com.veil.vault.core.wipe.VeilWipeManager
import com.veil.vault.data.repository.ApprovedDeviceRepositoryImpl
import com.veil.vault.data.repository.MotionSettingsRepositoryImpl
import com.veil.vault.data.repository.NetworkGuardianRepositoryImpl
import com.veil.vault.data.repository.SecuritySettingsRepositoryImpl
import com.veil.vault.data.repository.VaultRepositoryImpl
import com.veil.vault.domain.repository.ApprovedDeviceRepository
import com.veil.vault.domain.repository.BluetoothIntelligenceRepository
import com.veil.vault.domain.repository.BrowserSessionManager
import com.veil.vault.domain.repository.EmergencyLockManager
import com.veil.vault.domain.repository.MotionDetectionManager
import com.veil.vault.domain.repository.MotionSensorRepository
import com.veil.vault.domain.repository.MotionSettingsRepository
import com.veil.vault.domain.repository.NetworkGuardianRepository
import com.veil.vault.domain.repository.NetworkPermissionRepository
import com.veil.vault.domain.repository.NetworkSecurityManager
import com.veil.vault.domain.repository.RouterIntegrationAdapter
import com.veil.vault.domain.repository.SecuritySettingsRepository
import com.veil.vault.domain.repository.VaultRepository
import com.veil.vault.domain.repository.VpnConfigurationRepository
import com.veil.vault.domain.repository.VpnManager
import com.veil.vault.domain.repository.VpnPermissionManager
import com.veil.vault.domain.repository.VpnStateRepository
import com.veil.vault.domain.repository.WifiIntelligenceRepository
import com.veil.vault.domain.repository.WireGuardManager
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
    abstract fun bindVpnPermissionManager(impl: AndroidVpnPermissionManager): VpnPermissionManager

    @Binds
    @Singleton
    abstract fun bindVpnManager(impl: WireGuardVpnManager): VpnManager

    @Binds
    @Singleton
    abstract fun bindWireGuardManager(impl: WireGuardVpnManager): WireGuardManager

    @Binds
    @Singleton
    abstract fun bindVpnStateRepository(impl: WireGuardVpnManager): VpnStateRepository

    @Binds
    @Singleton
    abstract fun bindVpnConfigurationRepository(impl: WireGuardVpnManager): VpnConfigurationRepository

    @Binds
    @Singleton
    abstract fun bindNetworkSecurityManager(impl: AndroidNetworkSecurityManager): NetworkSecurityManager

    @Binds
    @Singleton
    abstract fun bindNetworkGuardianRepository(impl: NetworkGuardianRepositoryImpl): NetworkGuardianRepository

    @Binds
    @Singleton
    abstract fun bindNetworkPermissionRepository(impl: NetworkPermissionManager): NetworkPermissionRepository

    @Binds
    @Singleton
    abstract fun bindWifiIntelligenceRepository(impl: WifiIntelligenceEngine): WifiIntelligenceRepository

    @Binds
    @Singleton
    abstract fun bindBluetoothIntelligenceRepository(impl: BluetoothIntelligenceEngine): BluetoothIntelligenceRepository

    @Binds
    @Singleton
    abstract fun bindRouterIntegrationAdapter(impl: AndroidRouterIntegrationAdapter): RouterIntegrationAdapter

    @Binds
    @Singleton
    abstract fun bindEmergencyLockManager(impl: VeilEmergencyLockManager): EmergencyLockManager

    @Binds
    @Singleton
    abstract fun bindMotionDetectionManager(impl: AndroidMotionDetectionManager): MotionDetectionManager

    @Binds
    @Singleton
    abstract fun bindMotionSensorRepository(impl: AndroidMotionDetectionManager): MotionSensorRepository

    @Binds
    @Singleton
    abstract fun bindMotionSettingsRepository(impl: MotionSettingsRepositoryImpl): MotionSettingsRepository

    @Binds
    @Singleton
    abstract fun bindWipeManager(impl: VeilWipeManager): WipeManager
}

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

    @Provides
    fun provideNetworkGuardianDao(manager: VeilDatabaseManager): NetworkGuardianDao = manager.networkGuardianDao()
}
