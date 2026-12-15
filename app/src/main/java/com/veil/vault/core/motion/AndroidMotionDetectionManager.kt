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
import com.veil.vault.domain.repository.MotionSensorRepository
import com.veil.vault.domain.repository.MotionSensorStatus
import com.veil.vault.domain.repository.MotionSettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AndroidMotionDetectionManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val emergencyLockManager: EmergencyLockManager,
    private val motionSettingsRepository: MotionSettingsRepository,
    private val timeProvider: TimeProvider
) : MotionDetectionManager, MotionSensorRepository, SensorEventListener {

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        SecurityAuditLogger.error("MotionLock", "Motion scope error: ${throwable.javaClass.simpleName}")
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + exceptionHandler)
    private val detector = MotionDetector()

    private val _state = MutableStateFlow(
        MotionMonitorSnapshot(emergencyLockConnected = emergencyLockManager.isReady)
    )
    override val state: StateFlow<MotionMonitorSnapshot> = _state.asStateFlow()
    override val sensorState: StateFlow<MotionMonitorSnapshot> = state

    @Volatile
    private var currentSensitivity: MotionSensitivity = MotionSensitivity.MEDIUM

    @Volatile
    private var isEnabledInSettings: Boolean = false

    @Volatile
    private var isRegistered: Boolean = false

    @Volatile
    private var testModeActive: Boolean = false

    @Volatile
    private var useLinearSensor: Boolean = false

    private var lastDiagnosticLogMs: Long = 0L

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
            motionSettingsRepository.observeMotionSettings().collect { settings ->
                currentSensitivity = settings.sensitivity
                _state.value = _state.value.copy(currentSensitivity = settings.sensitivity)
                val wasEnabled = isEnabledInSettings
                isEnabledInSettings = settings.enabled
                if (settings.enabled && (!wasEnabled || !isRegistered)) {
                    startMonitoring(forceEnable = true)
                } else if (!settings.enabled && (wasEnabled || isRegistered) && !testModeActive) {
                    stopMonitoring()
                }
            }
        }
    }

    override fun refreshSensorAvailability() {
        val sm = sensorManager
        val hasAccel = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null
        val hasGyro = sm?.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null
        val hasLinear = sm?.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION) != null
        useLinearSensor = hasLinear

        _state.value = _state.value.copy(
            hasAccelerometer = hasAccel,
            hasGyroscope = hasGyro,
            hasLinearAcceleration = hasLinear,
            isRegistered = isRegistered,
            emergencyLockConnected = emergencyLockManager.isReady,
            status = when {
                !hasAccel && !hasGyro && !hasLinear -> MotionSensorStatus.SENSOR_UNAVAILABLE
                isRegistered -> MotionSensorStatus.MONITORING
                else -> MotionSensorStatus.DISABLED
            }
        )
        SecurityAuditLogger.event(
            "MotionLock",
            "Sensor availability accel=$hasAccel gyro=$hasGyro linear=$hasLinear"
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
        val linear = sm?.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        useLinearSensor = linear != null

        if (sm == null || (accel == null && gyro == null && linear == null)) {
            _state.value = _state.value.copy(
                status = MotionSensorStatus.SENSOR_UNAVAILABLE,
                hasAccelerometer = accel != null,
                hasGyroscope = gyro != null,
                hasLinearAcceleration = linear != null,
                isRegistered = false
            )
            SecurityAuditLogger.warn("MotionLock", "No motion sensors available on device")
            return
        }
        if (!isRegistered) {
            detector.reset()
            val handler = mainHandler
            val accelOk = registerSensor(sm, accel, handler)
            val gyroOk = registerSensor(sm, gyro, handler)
            val linearOk = registerSensor(sm, linear, handler)

            isRegistered = accelOk || gyroOk || linearOk
            _state.value = _state.value.copy(
                status = if (isRegistered) MotionSensorStatus.MONITORING else MotionSensorStatus.SENSOR_UNAVAILABLE,
                hasAccelerometer = accel != null,
                hasGyroscope = gyro != null,
                hasLinearAcceleration = linear != null,
                isRegistered = isRegistered,
                emergencyLockConnected = emergencyLockManager.isReady
            )
            if (isRegistered) {
                SecurityAuditLogger.event(
                    "MotionLock",
                    "Registered listeners accel=$accelOk gyro=$gyroOk linear=$linearOk sensitivity=$currentSensitivity"
                )
            } else {
                SecurityAuditLogger.error("MotionLock", "SensorManager.registerListener failed for all sensors")
            }
        }
    }

    private fun registerSensor(sm: SensorManager, sensor: Sensor?, handler: Handler?): Boolean {
        if (sensor == null) return false
        return try {
            if (handler != null) {
                sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME, handler)
            } else {
                sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
            }
        } catch (e: Exception) {
            SecurityAuditLogger.error("MotionLock", "Sensor registration error: ${e.javaClass.simpleName}")
            false
        }
    }

    @Synchronized
    override fun stopMonitoring() {
        if (isRegistered) {
            try {
                sensorManager?.unregisterListener(this)
            } catch (_: Exception) {
            }
            isRegistered = false
            detector.reset()
            SecurityAuditLogger.event("MotionLock", "Sensor listeners unregistered")
        }
        testModeActive = false
        _state.value = _state.value.copy(
            testModeActive = false,
            isRegistered = false,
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
        val prevCount = _state.value.callbacksReceivedCount
        if (prevCount == 0L) {
            SecurityAuditLogger.event("MotionLock", "First SensorEvent callback received (${event.sensor.type})")
        }

        var triggered = false
        var current = _state.value

        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                val ax = event.values[0]
                val ay = event.values[1]
                val az = event.values[2]
                triggered = detector.onAccelerometerSample(
                    x = ax,
                    y = ay,
                    z = az,
                    timestampMs = nowMs,
                    sensitivity = currentSensitivity,
                    preferLinearSensor = useLinearSensor
                )
                current = current.copy(rawAccelX = ax, rawAccelY = ay, rawAccelZ = az)
            }
            Sensor.TYPE_LINEAR_ACCELERATION -> {
                val lx = event.values[0]
                val ly = event.values[1]
                val lz = event.values[2]
                triggered = detector.onLinearAccelerationSample(
                    lx = lx,
                    ly = ly,
                    lz = lz,
                    timestampMs = nowMs,
                    sensitivity = currentSensitivity
                )
                current = current.copy(linearAccelX = lx, linearAccelY = ly, linearAccelZ = lz)
            }
            Sensor.TYPE_GYROSCOPE -> {
                val gx = event.values[0]
                val gy = event.values[1]
                val gz = event.values[2]
                triggered = detector.onGyroscopeSample(
                    rx = gx,
                    ry = gy,
                    rz = gz,
                    timestampMs = nowMs,
                    sensitivity = currentSensitivity
                )
                current = current.copy(rawGyroX = gx, rawGyroY = gy, rawGyroZ = gz)
            }
        }

        val updated = current.copy(
            callbacksReceivedCount = prevCount + 1L,
            liveExcessG = detector.lastExcessG,
            liveAngularVelocity = detector.lastAngularVelocity,
            linearAccelX = detector.lastLinearX,
            linearAccelY = detector.lastLinearY,
            linearAccelZ = detector.lastLinearZ
        )

        if (nowMs - lastDiagnosticLogMs > 1_500L && (detector.lastExcessG > 0.3f || detector.lastAngularVelocity > 1.5f)) {
            lastDiagnosticLogMs = nowMs
            SecurityAuditLogger.event(
                "MotionLock",
                String.format(
                    Locale.US,
                    "Filtered motion excessG=%.2fg gyro=%.2frad/s sensitivity=%s",
                    detector.lastExcessG,
                    detector.lastAngularVelocity,
                    currentSensitivity.name
                )
            )
        }

        if (triggered) {
            val summary = String.format(
                Locale.US,
                "Triggered (%s): %.2fg / %.2f rad/s",
                currentSensitivity.name,
                detector.lastExcessG,
                detector.lastAngularVelocity
            )
            _state.value = updated.copy(
                lastTriggerEpochMs = timeProvider.wallClockEpochMs(),
                triggerCount = updated.triggerCount + 1,
                lastDetectedEventSummary = summary,
                lastTestTriggered = if (testModeActive) true else updated.lastTestTriggered
            )
            SecurityAuditLogger.warn("MotionLock", "Detection decision=TRIGGERED ($summary)")
            if (!testModeActive && isEnabledInSettings) {
                emergencyLockManager.triggerEmergencyLock("motion_gesture_detected")
            }
        } else {
            _state.value = updated
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // No-op
    }
}
