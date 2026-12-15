package com.veil.vault.core.motion

import com.veil.vault.domain.model.MotionSensitivity
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Deterministic sliding-window motion spike classifier designed to detect sudden
 * snatch/shake gestures while filtering normal phone handling and single bumps.
 */
class MotionDetector(
    private val cooldownMs: Long = 3_000L
) {
    private val recentSpikeTimestamps = ArrayDeque<Long>()
    private var lastTriggerTimestampMs: Long = Long.MIN_VALUE

    fun reset() {
        recentSpikeTimestamps.clear()
        lastTriggerTimestampMs = Long.MIN_VALUE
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
        return evaluateMetric(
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
        val gyroThresholdRadPerSec = when (sensitivity) {
            MotionSensitivity.LOW -> 9.5f
            MotionSensitivity.MEDIUM -> 7.0f
            MotionSensitivity.HIGH -> 5.0f
        }
        return evaluateMetric(
            exceedsThreshold = angularVelocity >= gyroThresholdRadPerSec,
            timestampMs = timestampMs,
            sensitivity = sensitivity
        )
    }

    private fun evaluateMetric(
        exceedsThreshold: Boolean,
        timestampMs: Long,
        sensitivity: MotionSensitivity
    ): Boolean {
        if (lastTriggerTimestampMs != Long.MIN_VALUE &&
            timestampMs - lastTriggerTimestampMs < cooldownMs
        ) {
            return false
        }

        while (recentSpikeTimestamps.isNotEmpty() &&
            timestampMs - recentSpikeTimestamps.first() > sensitivity.windowMs
        ) {
            recentSpikeTimestamps.removeFirst()
        }

        if (!exceedsThreshold) {
            return false
        }

        recentSpikeTimestamps.addLast(timestampMs)
        if (recentSpikeTimestamps.size >= sensitivity.minSamples) {
            recentSpikeTimestamps.clear()
            lastTriggerTimestampMs = timestampMs
            return true
        }
        return false
    }

    companion object {
        private const val GRAVITY_MS2 = 9.80665f
    }
}
