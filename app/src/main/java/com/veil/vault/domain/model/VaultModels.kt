package com.veil.vault.domain.model

data class VaultNoteSummary(
    val itemId: String,
    val title: String,
    val updatedAtEpochMs: Long
)

data class VaultNoteDetail(
    val itemId: String,
    val title: String,
    val content: String,
    val updatedAtEpochMs: Long
)

data class VaultPhotoSummary(
    val itemId: String,
    val displayLabel: String,
    val mimeType: String,
    val importedAtEpochMs: Long
)

class VaultPhotoContent(
    val itemId: String,
    val displayLabel: String,
    val mimeType: String,
    val imageBytes: ByteArray
)

enum class MotionSensitivity(
    val thresholdG: Float,
    val gyroThresholdRadPerSec: Float,
    val windowMs: Long,
    val minSamples: Int
) {
    LOW(thresholdG = 1.75f, gyroThresholdRadPerSec = 7.5f, windowMs = 500L, minSamples = 3),
    MEDIUM(thresholdG = 1.25f, gyroThresholdRadPerSec = 5.5f, windowMs = 550L, minSamples = 2),
    HIGH(thresholdG = 0.85f, gyroThresholdRadPerSec = 3.8f, windowMs = 600L, minSamples = 2);

    companion object {
        fun fromString(raw: String): MotionSensitivity {
            return entries.firstOrNull { it.name == raw } ?: MEDIUM
        }
    }
}

data class SecuritySettings(
    val autoLockTimeoutSeconds: Long = 120L,
    val vaultLockOnBackground: Boolean = true,
    val biometricUnlockEnabled: Boolean = false,
    val maxFailedAttempts: Int = 5,
    val baseLockoutSeconds: Long = 15L,
    val motionLockEnabled: Boolean = false,
    val motionSensitivity: MotionSensitivity = MotionSensitivity.MEDIUM,
    val browserAutoClearOnExit: Boolean = true,
    val vpnFailClosedEnabled: Boolean = false,
    val vpnDnsProtectionEnabled: Boolean = true
)
