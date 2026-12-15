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

enum class MotionSensitivity(val thresholdG: Float, val windowMs: Long, val minSamples: Int) {
    LOW(thresholdG = 2.6f, windowMs = 600L, minSamples = 3),
    MEDIUM(thresholdG = 2.0f, windowMs = 500L, minSamples = 2),
    HIGH(thresholdG = 1.55f, windowMs = 450L, minSamples = 2);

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
