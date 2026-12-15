package com.veil.vault.core.database.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "security_config")
data class SecurityConfigEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: Int = SINGLETON_ID,

    @ColumnInfo(name = "autoLockTimeoutSeconds")
    val autoLockTimeoutSeconds: Long = 120L,

    @ColumnInfo(name = "vaultLockOnBackground")
    val vaultLockOnBackground: Boolean = true,

    // Biometric unlock disabled by default in Phase 1; cannot bypass Vault key hierarchy
    @ColumnInfo(name = "biometricUnlockEnabled")
    val biometricUnlockEnabled: Boolean = false,

    @ColumnInfo(name = "maxFailedAttempts")
    val maxFailedAttempts: Int = 5,

    @ColumnInfo(name = "baseLockoutSeconds")
    val baseLockoutSeconds: Long = 15L,

    @ColumnInfo(name = "failedAttemptsCount")
    val failedAttemptsCount: Int = 0,

    @ColumnInfo(name = "lockoutUntilEpochMs")
    val lockoutUntilEpochMs: Long = 0L,

    @ColumnInfo(name = "vaultFailedAttemptsCount")
    val vaultFailedAttemptsCount: Int = 0,

    @ColumnInfo(name = "vaultLockoutUntilEpochMs")
    val vaultLockoutUntilEpochMs: Long = 0L,

    @ColumnInfo(name = "motionLockEnabled")
    val motionLockEnabled: Boolean = false,

    @ColumnInfo(name = "motionSensitivity")
    val motionSensitivity: String = "MEDIUM",

    @ColumnInfo(name = "browserAutoClearOnExit")
    val browserAutoClearOnExit: Boolean = true,

    @ColumnInfo(name = "vpnFailClosedEnabled")
    val vpnFailClosedEnabled: Boolean = false,

    @ColumnInfo(name = "vpnDnsProtectionEnabled")
    val vpnDnsProtectionEnabled: Boolean = true
) {
    companion object {
        const val SINGLETON_ID = 1
    }
}
