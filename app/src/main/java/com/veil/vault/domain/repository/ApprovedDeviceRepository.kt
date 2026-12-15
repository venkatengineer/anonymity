package com.veil.vault.domain.repository

import kotlinx.coroutines.flow.Flow

enum class DeviceConnectionType {
    BLUETOOTH,
    WIFI_DIRECT,
    LOCAL_PEER
}

enum class DeviceApprovalStatus {
    PENDING,
    APPROVED,
    REVOKED
}

data class ApprovedDevice(
    val deviceId: String,
    val displayName: String,
    val publicKeyIdentity: String,
    val connectionType: DeviceConnectionType,
    val approvalStatus: DeviceApprovalStatus,
    val approvedAtEpochMs: Long,
    val lastAuthenticatedEpochMs: Long,
    val connectionHistorySummary: String
)

interface ApprovedDeviceRepository {
    fun observeDevices(): Flow<List<ApprovedDevice>>
    suspend fun registerPendingOrApproveDevice(
        displayName: String,
        publicKeyIdentity: String,
        connectionType: DeviceConnectionType,
        approveImmediately: Boolean
    ): Result<ApprovedDevice>
    suspend fun approveDevice(deviceId: String): Result<Unit>
    suspend fun revokeDevice(deviceId: String)
    suspend fun removeDevice(deviceId: String)
    suspend fun authenticateDeviceChallenge(
        deviceId: String,
        challenge: ByteArray,
        signatureBytes: ByteArray
    ): Boolean
}
