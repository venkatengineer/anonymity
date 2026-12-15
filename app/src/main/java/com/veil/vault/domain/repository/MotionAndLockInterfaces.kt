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
    val lastTriggerEpochMs: Long? = null,
    val triggerCount: Int = 0
)

interface MotionDetectionManager {
    val state: StateFlow<MotionMonitorSnapshot>
    fun refreshSensorAvailability()
    fun startMonitoring()
    fun stopMonitoring()
}
