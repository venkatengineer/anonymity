package com.veil.vault.domain.repository

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

interface EmergencyLockManager {
    val lockEvents: SharedFlow<String>
    fun triggerEmergencyLock(reason: String)
}

enum class MotionSensorStatus {
    MONITORING,
    DISABLED,
    SENSOR_UNAVAILABLE
}

data class MotionMonitorSnapshot(
    val status: MotionSensorStatus = MotionSensorStatus.DISABLED,
    val hasAccelerometer: Boolean = false,
    val hasGyroscope: Boolean = false,
    val liveExcessG: Float = 0f,
    val liveAngularVelocity: Float = 0f,
    val testModeActive: Boolean = false,
    val lastTestTriggered: Boolean = false,
    val lastTriggerEpochMs: Long? = null,
    val triggerCount: Int = 0
)

interface MotionDetectionManager {
    val state: StateFlow<MotionMonitorSnapshot>
    fun refreshSensorAvailability()
    fun startMonitoring(forceEnable: Boolean = false)
    fun stopMonitoring()
    fun setTestMode(enabled: Boolean)
    fun resetTestTriggerFlag()
}
