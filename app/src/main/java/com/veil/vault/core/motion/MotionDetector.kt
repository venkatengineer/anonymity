package com.veil.vault.core.motion

import com.veil.vault.domain.model.MotionSensitivity
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Deterministic sliding-window motion spike classifier designed to detect sudden
 * snatch/shake gestures while filtering normal phone handling, walking, and single bumps.
 */
class MotionDetector(
    private val cooldownMs: Long = 3_000L
) {
    private val accelSpikeTimestamps = ArrayDeque<Long>()
    private val gyroSpikeTimestamps = ArrayDeque<Long>()
    private var lastTriggerTimestampMs: Long = Long.MIN_VALUE

    var lastExcessG: Float = 0f
        private set
    var lastAngularVelocity: Float = 0f
        private set

    fun reset() {
        accelSpikeTimestamps.clear()
        gyroSpikeTimestamps.clear()
        lastTriggerTimestampMs = Long.MIN_VALUE
        lastExcessG = 0f
        lastAngularVelocity = 0f
    }

    fun onAccelerometerSample(
        x: Float,
        y: Float,
        z: Float,
        timestampMs: Long,
        sensitivity: MotionSensitivity
    ): Boolean {
        val totalMagnitude = sqrt(x * x + y * y + z * z)
        val excessG = abs(totalMagnitude - GRAVITY_MS2) / GRAVITY_MS2
        lastExcessG = excessG
        return evaluateMetric(
            queue = accelSpikeTimestamps,
            exceedsThreshold = excessG >= sensitivity.thresholdG,
            timestampMs = timestampMs,
            sensitivity = sensitivity
        )
    }

    fun onGyroscopeSample(
        rx: Float,
        ry: Float,
        rz: Float,
        timestampMs: Long,
        sensitivity: MotionSensitivity
    ): Boolean {
        val angularVelocity = sqrt(rx * rx + ry * ry + rz * rz)
        lastAngularVelocity = angularVelocity
        return evaluateMetric(
            queue = gyroSpikeTimestamps,
            exceedsThreshold = angularVelocity >= sensitivity.gyroThresholdRadPerSec,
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
    }
}
