package com.veil.vault.domain.repository

import com.veil.vault.domain.model.MotionSensitivity
import com.veil.vault.domain.model.SecuritySettings
import kotlinx.coroutines.flow.Flow

interface SecuritySettingsRepository {
    fun observeSettings(): Flow<SecuritySettings>
    suspend fun getSettings(): SecuritySettings
    suspend fun updateAutoLockTimeout(seconds: Long)
    suspend fun updateVaultLockOnBackground(enabled: Boolean)
    suspend fun updateThrottlingPolicy(maxFailedAttempts: Int, baseLockoutSeconds: Long)
    suspend fun updateMotionLock(enabled: Boolean, sensitivity: MotionSensitivity)
    suspend fun updateBrowserAutoClear(enabled: Boolean)
    suspend fun updateVpnPolicies(failClosed: Boolean, dnsProtection: Boolean)
}
