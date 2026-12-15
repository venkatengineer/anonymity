package com.veil.vault.data.repository

import com.veil.vault.core.database.dao.SecurityConfigDao
import com.veil.vault.core.database.entities.SecurityConfigEntity
import com.veil.vault.core.session.SessionManager
import com.veil.vault.domain.model.MotionSensitivity
import com.veil.vault.domain.model.SecuritySettings
import com.veil.vault.domain.repository.SecuritySettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

@Singleton
class SecuritySettingsRepositoryImpl @Inject constructor(
    private val securityConfigDaoProvider: Provider<SecurityConfigDao>,
    private val sessionManager: SessionManager
) : SecuritySettingsRepository {

    private val securityConfigDao: SecurityConfigDao
        get() = securityConfigDaoProvider.get()

    override fun observeSettings(): Flow<SecuritySettings> {
        return securityConfigDao.observe().map { entity ->
            (entity ?: SecurityConfigEntity()).toDomain()
        }
    }

    override suspend fun getSettings(): SecuritySettings {
        val entity = securityConfigDao.get() ?: SecurityConfigEntity().also {
            securityConfigDao.upsert(it)
        }
        return entity.toDomain()
    }

    override suspend fun updateAutoLockTimeout(seconds: Long) {
        val clamped = seconds.coerceIn(15L, 3600L)
        val current = securityConfigDao.get() ?: SecurityConfigEntity()
        securityConfigDao.upsert(current.copy(autoLockTimeoutSeconds = clamped))
        sessionManager.updateTimeoutSeconds(clamped)
    }

    override suspend fun updateVaultLockOnBackground(enabled: Boolean) {
        val current = securityConfigDao.get() ?: SecurityConfigEntity()
        securityConfigDao.upsert(current.copy(vaultLockOnBackground = enabled))
    }

    override suspend fun updateThrottlingPolicy(maxFailedAttempts: Int, baseLockoutSeconds: Long) {
        val current = securityConfigDao.get() ?: SecurityConfigEntity()
        securityConfigDao.upsert(
            current.copy(
                maxFailedAttempts = maxFailedAttempts.coerceIn(2, 20),
                baseLockoutSeconds = baseLockoutSeconds.coerceIn(5L, 300L)
            )
        )
    }

    override suspend fun updateMotionLock(enabled: Boolean, sensitivity: MotionSensitivity) {
        val current = securityConfigDao.get() ?: SecurityConfigEntity()
        securityConfigDao.upsert(
            current.copy(
                motionLockEnabled = enabled,
                motionSensitivity = sensitivity.name
            )
        )
    }

    override suspend fun updateBrowserAutoClear(enabled: Boolean) {
        val current = securityConfigDao.get() ?: SecurityConfigEntity()
        securityConfigDao.upsert(current.copy(browserAutoClearOnExit = enabled))
    }

    override suspend fun updateVpnPolicies(failClosed: Boolean, dnsProtection: Boolean) {
        val current = securityConfigDao.get() ?: SecurityConfigEntity()
        securityConfigDao.upsert(
            current.copy(
                vpnFailClosedEnabled = failClosed,
                vpnDnsProtectionEnabled = dnsProtection
            )
        )
    }

    private fun SecurityConfigEntity.toDomain(): SecuritySettings {
        return SecuritySettings(
            autoLockTimeoutSeconds = autoLockTimeoutSeconds,
            vaultLockOnBackground = vaultLockOnBackground,
            biometricUnlockEnabled = biometricUnlockEnabled,
            maxFailedAttempts = maxFailedAttempts,
            baseLockoutSeconds = baseLockoutSeconds,
            motionLockEnabled = motionLockEnabled,
            motionSensitivity = MotionSensitivity.fromString(motionSensitivity),
            browserAutoClearOnExit = browserAutoClearOnExit,
            vpnFailClosedEnabled = vpnFailClosedEnabled,
            vpnDnsProtectionEnabled = vpnDnsProtectionEnabled
        )
    }
}
