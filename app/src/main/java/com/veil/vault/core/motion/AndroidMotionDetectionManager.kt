package com.veil.vault.core.motion

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import com.veil.vault.core.security.SecurityAuditLogger
import com.veil.vault.core.security.TimeProvider
import com.veil.vault.domain.model.MotionSensitivity
import com.veil.vault.domain.repository.EmergencyLockManager
import com.veil.vault.domain.repository.MotionDetectionManager
import com.veil.vault.domain.repository.MotionMonitorSnapshot
import com.veil.vault.domain.repository.MotionSensorStatus
import com.veil.vault.domain.repository.SecuritySettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineExceptionHandler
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

    private val exceptionHandler = CoroutineExceptionHandler { _, _ -> }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + exceptionHandler)
    private val detector = MotionDetector()

    private val _state = MutableStateFlow(MotionMonitorSnapshot())
    override val state: StateFlow<MotionMonitorSnapshot> = _state.asStateFlow()

    @Volatile
    private var currentSensitivity: MotionSensitivity = MotionSensitivity.MEDIUM

    @Volatile
    private var isEnabledInSettings: Boolean = false

    @Volatile
    private var isRegistered: Boolean = false

    @Volatile
    private var testModeActive: Boolean = false

    private val sensorManager: SensorManager?
        get() = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    private val mainHandler: Handler? by lazy {
        try {
            Handler(Looper.getMainLooper())
        } catch (_: Exception) {
            null
        }
    }

    init {
        refreshSensorAvailability()
        scope.launch {
            settingsRepository.observeSettings().collect { settings ->
                currentSensitivity = settings.motionSensitivity
                val wasEnabled = isEnabledInSettings
                isEnabledInSettings = settings.motionLockEnabled
                if (settings.motionLockEnabled && (!wasEnabled || !isRegistered)) {
                    startMonitoring(forceEnable = true)
                } else if (!settings.motionLockEnabled && (wasEnabled || isRegistered) && !testModeActive) {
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
    override fun startMonitoring(forceEnable: Boolean) {
        if (forceEnable) {
            isEnabledInSettings = true
        }
        if (!isEnabledInSettings && !testModeActive) {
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
            val handler = mainHandler
            val accelOk = accel?.let {
                if (handler != null) sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME, handler)
                else sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
            } ?: false
            val gyroOk = gyro?.let {
                if (handler != null) sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME, handler)
                else sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
            } ?: false

            isRegistered = accelOk || gyroOk
            _state.value = _state.value.copy(
                status = if (isRegistered) MotionSensorStatus.MONITORING else MotionSensorStatus.SENSOR_UNAVAILABLE,
                hasAccelerometer = accel != null,
                hasGyroscope = gyro != null
            )
            if (isRegistered) {
                SecurityAuditLogger.event("MotionLock", "Motion sensor monitoring started (accel=$accelOk, gyro=$gyroOk)")
            }
        }
    }

    @Synchronized
    override fun stopMonitoring() {
        if (isRegistered) {
            sensorManager?.unregisterListener(this)
            isRegistered = false
            detector.reset()
        }
        testModeActive = false
        _state.value = _state.value.copy(
            testModeActive = false,
            liveExcessG = 0f,
            liveAngularVelocity = 0f
        )
        refreshSensorAvailability()
    }

    @Synchronized
    override fun setTestMode(enabled: Boolean) {
        testModeActive = enabled
        _state.value = _state.value.copy(
            testModeActive = enabled,
            lastTestTriggered = if (enabled) false else _state.value.lastTestTriggered
        )
        if (enabled) {
            startMonitoring(forceEnable = false)
        } else if (!isEnabledInSettings) {
            stopMonitoring()
        }
    }

    override fun resetTestTriggerFlag() {
        _state.value = _state.value.copy(lastTestTriggered = false)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!isEnabledInSettings && !testModeActive) return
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

        _state.value = _state.value.copy(
            liveExcessG = detector.lastExcessG,
            liveAngularVelocity = detector.lastAngularVelocity
        )

        if (triggered) {
            _state.value = _state.value.copy(
                lastTriggerEpochMs = timeProvider.wallClockEpochMs(),
                triggerCount = _state.value.triggerCount + 1,
                lastTestTriggered = if (testModeActive) true else _state.value.lastTestTriggered
            )
            if (!testModeActive && isEnabledInSettings) {
                emergencyLockManager.triggerEmergencyLock("motion_gesture_detected")
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // No-op
    }
}
