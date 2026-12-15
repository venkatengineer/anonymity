package com.veil.vault.core.motion

import com.veil.vault.domain.model.MotionSensitivity
import kotlin.math.sqrt

/**
 * Motion detection signal processor.
 *
 * - Prefers Android's fused [Sensor.TYPE_LINEAR_ACCELERATION] when available.
 * - Otherwise applies an adaptive exponential high-pass gravity filter
 *   (`gravity = alpha * gravity + (1 - alpha) * raw`) to isolate dynamic motion
 *   from static orientation and device accelerometer bias.
 * - Applies smoothing (`EMA`) and requires sustained spikes within a time window
 *   plus a cooldown period to avoid false positives from walking or table placement.
 */
class MotionDetector(
    private val cooldownMs: Long = 3_000L
) {
    private val accelSpikeTimestamps = ArrayDeque<Long>()
    private val gyroSpikeTimestamps = ArrayDeque<Long>()
    private var lastTriggerTimestampMs: Long = Long.MIN_VALUE

    private var gravityInitialized = false
    private val gravity = FloatArray(3)
    private var smoothedLinearG = 0f
    private var smoothedGyroRad = 0f

    var lastExcessG: Float = 0f
        private set
    var lastAngularVelocity: Float = 0f
        private set
    var lastLinearX: Float = 0f
        private set
    var lastLinearY: Float = 0f
        private set
    var lastLinearZ: Float = 0f
        private set

    fun reset() {
        accelSpikeTimestamps.clear()
        gyroSpikeTimestamps.clear()
        lastTriggerTimestampMs = Long.MIN_VALUE
        gravityInitialized = false
        gravity.fill(0f)
        smoothedLinearG = 0f
        smoothedGyroRad = 0f
        lastExcessG = 0f
        lastAngularVelocity = 0f
        lastLinearX = 0f
        lastLinearY = 0f
        lastLinearZ = 0f
    }

    /**
     * Evaluates raw `TYPE_ACCELEROMETER` samples (`m/s^2` including gravity).
     * When [preferLinearSensor] is true, gravity filtering updates diagnostics only
     * while trigger evaluation uses `TYPE_LINEAR_ACCELERATION` to avoid double-counting.
     */
    fun onAccelerometerSample(
        x: Float,
        y: Float,
        z: Float,
        timestampMs: Long,
        sensitivity: MotionSensitivity,
        preferLinearSensor: Boolean = false
    ): Boolean {
        if (!gravityInitialized) {
            gravity[0] = x
            gravity[1] = y
            gravity[2] = z
            gravityInitialized = true
        } else {
            gravity[0] = GRAVITY_ALPHA * gravity[0] + (1f - GRAVITY_ALPHA) * x
            gravity[1] = GRAVITY_ALPHA * gravity[1] + (1f - GRAVITY_ALPHA) * y
            gravity[2] = GRAVITY_ALPHA * gravity[2] + (1f - GRAVITY_ALPHA) * z
        }

        val lx = x - gravity[0]
        val ly = y - gravity[1]
        val lz = z - gravity[2]

        if (preferLinearSensor) {
            return false
        }

        return processLinearVector(lx, ly, lz, timestampMs, sensitivity)
    }

    /**
     * Evaluates gravity-free `TYPE_LINEAR_ACCELERATION` samples (`m/s^2`).
     */
    fun onLinearAccelerationSample(
        lx: Float,
        ly: Float,
        lz: Float,
        timestampMs: Long,
        sensitivity: MotionSensitivity
    ): Boolean {
        return processLinearVector(lx, ly, lz, timestampMs, sensitivity)
    }

    fun onGyroscopeSample(
        rx: Float,
        ry: Float,
        rz: Float,
        timestampMs: Long,
        sensitivity: MotionSensitivity
    ): Boolean {
        val rawAngularVelocity = sqrt(rx * rx + ry * ry + rz * rz)
        smoothedGyroRad = SMOOTH_ALPHA * rawAngularVelocity + (1f - SMOOTH_ALPHA) * smoothedGyroRad
        lastAngularVelocity = smoothedGyroRad
        return evaluateMetric(
            queue = gyroSpikeTimestamps,
            exceedsThreshold = smoothedGyroRad >= sensitivity.gyroThresholdRadPerSec,
            timestampMs = timestampMs,
            sensitivity = sensitivity
        )
    }

    private fun processLinearVector(
        lx: Float,
        ly: Float,
        lz: Float,
        timestampMs: Long,
        sensitivity: MotionSensitivity
    ): Boolean {
        lastLinearX = lx
        lastLinearY = ly
        lastLinearZ = lz
        val linearG = sqrt(lx * lx + ly * ly + lz * lz) / GRAVITY_MS2
        smoothedLinearG = SMOOTH_ALPHA * linearG + (1f - SMOOTH_ALPHA) * smoothedLinearG
        lastExcessG = smoothedLinearG
        return evaluateMetric(
            queue = accelSpikeTimestamps,
            exceedsThreshold = smoothedLinearG >= sensitivity.thresholdG,
            timestampMs = timestampMs,
            sensitivity = sensitivity
        )
    }

    private fun evaluateMetric(
        queue: ArrayDeque<Long>,
        exceedsThreshold: Boolean,
        timestampMs: Long,
        sensitivity: MotionSensitivity
    ): Boolean {
        if (lastTriggerTimestampMs != Long.MIN_VALUE &&
            timestampMs - lastTriggerTimestampMs < cooldownMs
        ) {
            return false
        }

        while (queue.isNotEmpty() &&
            timestampMs - queue.first() > sensitivity.windowMs
        ) {
            queue.removeFirst()
        }

        if (!exceedsThreshold) {
            return false
        }

        queue.addLast(timestampMs)
        if (queue.size >= sensitivity.minSamples) {
            accelSpikeTimestamps.clear()
            gyroSpikeTimestamps.clear()
            lastTriggerTimestampMs = timestampMs
            return true
        }
        return false
    }

    companion object {
        private const val GRAVITY_MS2 = 9.80665f
        private const val GRAVITY_ALPHA = 0.8f
        private const val SMOOTH_ALPHA = 0.7f
    }
}
