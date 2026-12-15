package com.veil.vault.data.repository

import com.veil.vault.domain.model.MotionSensitivity
import com.veil.vault.domain.repository.MotionSettings
import com.veil.vault.domain.repository.MotionSettingsRepository
import com.veil.vault.domain.repository.SecuritySettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MotionSettingsRepositoryImpl @Inject constructor(
    private val securitySettingsRepository: SecuritySettingsRepository
) : MotionSettingsRepository {

    override fun observeMotionSettings(): Flow<MotionSettings> {
        return securitySettingsRepository.observeSettings().map {
            MotionSettings(enabled = it.motionLockEnabled, sensitivity = it.motionSensitivity)
        }
    }

    override suspend fun getMotionSettings(): MotionSettings {
        val s = securitySettingsRepository.getSettings()
        return MotionSettings(enabled = s.motionLockEnabled, sensitivity = s.motionSensitivity)
    }

    override suspend fun updateMotionSettings(enabled: Boolean, sensitivity: MotionSensitivity) {
        securitySettingsRepository.updateMotionLock(enabled, sensitivity)
    }
}
