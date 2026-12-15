package com.veil.vault.domain.repository

import com.veil.vault.domain.model.MotionSensitivity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

interface EmergencyLockManager {
    val lockEvents: SharedFlow<String>
    val isReady: Boolean
    fun triggerEmergencyLock(reason: String)
}

enum class MotionSensorStatus {
    MONITORING,
    DISABLED,
    SENSOR_UNAVAILABLE
}

data class MotionSettings(
    val enabled: Boolean = false,
    val sensitivity: MotionSensitivity = MotionSensitivity.MEDIUM
)

data class MotionMonitorSnapshot(
    val status: MotionSensorStatus = MotionSensorStatus.DISABLED,
    val hasAccelerometer: Boolean = false,
    val hasGyroscope: Boolean = false,
    val hasLinearAcceleration: Boolean = false,
    val isRegistered: Boolean = false,
    val callbacksReceivedCount: Long = 0L,
    val rawAccelX: Float = 0f,
    val rawAccelY: Float = 0f,
    val rawAccelZ: Float = 0f,
    val rawGyroX: Float = 0f,
    val rawGyroY: Float = 0f,
    val rawGyroZ: Float = 0f,
    val linearAccelX: Float = 0f,
    val linearAccelY: Float = 0f,
    val linearAccelZ: Float = 0f,
    val liveExcessG: Float = 0f,
    val liveAngularVelocity: Float = 0f,
    val currentSensitivity: MotionSensitivity = MotionSensitivity.MEDIUM,
    val testModeActive: Boolean = false,
    val lastTestTriggered: Boolean = false,
    val lastDetectedEventSummary: String = "None",
    val lastTriggerEpochMs: Long? = null,
    val triggerCount: Int = 0,
    val emergencyLockConnected: Boolean = true
)

interface MotionSensorRepository {
    val sensorState: StateFlow<MotionMonitorSnapshot>
    fun refreshSensorAvailability()
}

interface MotionSettingsRepository {
    fun observeMotionSettings(): Flow<MotionSettings>
    suspend fun getMotionSettings(): MotionSettings
    suspend fun updateMotionSettings(enabled: Boolean, sensitivity: MotionSensitivity)
}

interface MotionDetectionManager {
    val state: StateFlow<MotionMonitorSnapshot>
    fun refreshSensorAvailability()
    fun startMonitoring(forceEnable: Boolean = false)
    fun stopMonitoring()
    fun setTestMode(enabled: Boolean)
    fun resetTestTriggerFlag()
}
