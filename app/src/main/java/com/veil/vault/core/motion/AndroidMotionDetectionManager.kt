package com.veil.vault.core.motion

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.veil.vault.core.security.SecurityAuditLogger
import com.veil.vault.core.security.TimeProvider
import com.veil.vault.domain.model.MotionSensitivity
import com.veil.vault.domain.repository.EmergencyLockManager
import com.veil.vault.domain.repository.MotionDetectionManager
import com.veil.vault.domain.repository.MotionMonitorSnapshot
import com.veil.vault.domain.repository.MotionSensorStatus
import com.veil.vault.domain.repository.SecuritySettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AndroidMotionDetectionManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val emergencyLockManager: EmergencyLockManager,
    private val settingsRepository: SecuritySettingsRepository,
    private val timeProvider: TimeProvider
) : MotionDetectionManager, SensorEventListener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val detector = MotionDetector()

    private val _state = MutableStateFlow(MotionMonitorSnapshot())
    override val state: StateFlow<MotionMonitorSnapshot> = _state.asStateFlow()

    @Volatile
    private var currentSensitivity: MotionSensitivity = MotionSensitivity.MEDIUM

    @Volatile
    private var isEnabledInSettings: Boolean = false

    @Volatile
    private var isRegistered: Boolean = false

    private val sensorManager: SensorManager?
        get() = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    init {
        refreshSensorAvailability()
        scope.launch {
            settingsRepository.observeSettings().collect { settings ->
                currentSensitivity = settings.motionSensitivity
                val wasEnabled = isEnabledInSettings
                isEnabledInSettings = settings.motionLockEnabled
                if (settings.motionLockEnabled && !wasEnabled) {
                    startMonitoring()
                } else if (!settings.motionLockEnabled && wasEnabled) {
                    stopMonitoring()
                }
            }
        }
    }

    override fun refreshSensorAvailability() {
        val sm = sensorManager
        val hasAccel = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null
        val hasGyro = sm?.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null
        _state.value = _state.value.copy(
            hasAccelerometer = hasAccel,
            hasGyroscope = hasGyro,
            status = when {
                !hasAccel && !hasGyro -> MotionSensorStatus.SENSOR_UNAVAILABLE
                isRegistered -> MotionSensorStatus.MONITORING
                else -> MotionSensorStatus.DISABLED
            }
        )
    }

    @Synchronized
    override fun startMonitoring() {
        if (!isEnabledInSettings) {
            stopMonitoring()
            return
        }
        val sm = sensorManager
        val accel = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val gyro = sm?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        if (sm == null || (accel == null && gyro == null)) {
            _state.value = _state.value.copy(
                status = MotionSensorStatus.SENSOR_UNAVAILABLE,
                hasAccelerometer = accel != null,
                hasGyroscope = gyro != null
            )
            return
        }
        if (!isRegistered) {
            detector.reset()
            accel?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
            gyro?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
            isRegistered = true
            _state.value = _state.value.copy(
                status = MotionSensorStatus.MONITORING,
                hasAccelerometer = accel != null,
                hasGyroscope = gyro != null
            )
            SecurityAuditLogger.event("MotionLock", "Motion sensor monitoring started")
        }
    }

    @Synchronized
    override fun stopMonitoring() {
        if (isRegistered) {
            sensorManager?.unregisterListener(this)
            isRegistered = false
            detector.reset()
        }
        refreshSensorAvailability()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!isEnabledInSettings) return
        val nowMs = timeProvider.elapsedRealtimeMs()
        val triggered = when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> detector.onAccelerometerSample(
                x = event.values[0],
                y = event.values[1],
                z = event.values[2],
                timestampMs = nowMs,
                sensitivity = currentSensitivity
            )
            Sensor.TYPE_GYROSCOPE -> detector.onGyroscopeSample(
                rx = event.values[0],
                ry = event.values[1],
                rz = event.values[2],
                timestampMs = nowMs,
                sensitivity = currentSensitivity
            )
            else -> false
        }

        if (triggered) {
            _state.value = _state.value.copy(
                lastTriggerEpochMs = timeProvider.wallClockEpochMs(),
                triggerCount = _state.value.triggerCount + 1
            )
            emergencyLockManager.triggerEmergencyLock("motion_gesture_detected")
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // No-op
    }
}
