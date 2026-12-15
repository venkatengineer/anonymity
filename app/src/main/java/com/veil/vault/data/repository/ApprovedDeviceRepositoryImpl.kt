package com.veil.vault.data.repository

import com.veil.vault.core.database.dao.ApprovedDeviceDao
import com.veil.vault.core.database.entities.ApprovedDeviceEntity
import com.veil.vault.core.network.DeviceChallengeAuthenticator
import com.veil.vault.core.security.SecurityAuditLogger
import com.veil.vault.core.security.TimeProvider
import com.veil.vault.domain.repository.ApprovedDevice
import com.veil.vault.domain.repository.ApprovedDeviceRepository
import com.veil.vault.domain.repository.DeviceApprovalStatus
import com.veil.vault.domain.repository.DeviceConnectionType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

@Singleton
class ApprovedDeviceRepositoryImpl @Inject constructor(
    private val approvedDeviceDaoProvider: Provider<ApprovedDeviceDao>,
    private val authenticator: DeviceChallengeAuthenticator,
    private val timeProvider: TimeProvider
) : ApprovedDeviceRepository {

    private val approvedDeviceDao: ApprovedDeviceDao
        get() = approvedDeviceDaoProvider.get()

    override fun observeDevices(): Flow<List<ApprovedDevice>> {
        return approvedDeviceDao.observeAll().map { list -> list.map { it.toDomain() } }
    }

    override suspend fun registerPendingOrApproveDevice(
        displayName: String,
        publicKeyIdentity: String,
        connectionType: DeviceConnectionType,
        approveImmediately: Boolean
    ): Result<ApprovedDevice> {
        val cleanName = displayName.trim()
        val cleanKey = publicKeyIdentity.trim()
        if (cleanName.isBlank()) {
            return Result.failure(IllegalArgumentException("Device display name is required."))
        }
        if (!authenticator.isValidPublicKeyIdentity(cleanKey)) {
            return Result.failure(
                IllegalArgumentException("Valid Base64 X.509 Ed25519/ECDSA public key identity is required.")
            )
        }
        val now = timeProvider.wallClockEpochMs()
        val status = if (approveImmediately) DeviceApprovalStatus.APPROVED else DeviceApprovalStatus.PENDING
        val entity = ApprovedDeviceEntity(
            deviceId = "dev_${UUID.randomUUID().toString().take(12)}",
            displayName = cleanName,
            publicKeyIdentity = cleanKey,
            connectionType = connectionType.name,
            approvalStatus = status.name,
            approvedAtEpochMs = if (approveImmediately) now else 0L,
            lastAuthenticatedEpochMs = 0L,
            connectionHistorySummary = if (approveImmediately) "Approved at registration" else "Awaiting approval"
        )
        approvedDeviceDao.upsert(entity)
        SecurityAuditLogger.event("Device", "Registered peer device status=${status.name}")
        return Result.success(entity.toDomain())
    }

    override suspend fun approveDevice(deviceId: String): Result<Unit> {
        val existing = approvedDeviceDao.getById(deviceId)
            ?: return Result.failure(NoSuchElementException("Device not found."))
        if (!authenticator.isValidPublicKeyIdentity(existing.publicKeyIdentity)) {
            return Result.failure(IllegalStateException("Device lacks valid cryptographic identity."))
        }
        val now = timeProvider.wallClockEpochMs()
        approvedDeviceDao.upsert(
            existing.copy(
                approvalStatus = DeviceApprovalStatus.APPROVED.name,
                approvedAtEpochMs = now,
                connectionHistorySummary = "Manually approved"
            )
        )
        SecurityAuditLogger.event("Device", "Device approved")
        return Result.success(Unit)
    }

    override suspend fun revokeDevice(deviceId: String) {
        val existing = approvedDeviceDao.getById(deviceId) ?: return
        approvedDeviceDao.upsert(
            existing.copy(
                approvalStatus = DeviceApprovalStatus.REVOKED.name,
                connectionHistorySummary = "Authorization revoked"
            )
        )
        SecurityAuditLogger.event("Device", "Device authorization revoked")
    }

    override suspend fun removeDevice(deviceId: String) {
        approvedDeviceDao.deleteById(deviceId)
    }

    override suspend fun authenticateDeviceChallenge(
        deviceId: String,
        challenge: ByteArray,
        signatureBytes: ByteArray
    ): Boolean {
        val existing = approvedDeviceDao.getById(deviceId) ?: return false
        if (existing.approvalStatus != DeviceApprovalStatus.APPROVED.name) {
            return false
        }
        val verified = authenticator.verifyChallengeSignature(
            publicKeyBase64 = existing.publicKeyIdentity,
            challenge = challenge,
            signatureBytes = signatureBytes
        )
        val now = timeProvider.wallClockEpochMs()
        approvedDeviceDao.upsert(
            existing.copy(
                lastAuthenticatedEpochMs = if (verified) now else existing.lastAuthenticatedEpochMs,
                connectionHistorySummary = if (verified) {
                    "Cryptographic challenge verified"
                } else {
                    "Rejected invalid peer signature"
                }
            )
        )
        return verified
    }

    private fun ApprovedDeviceEntity.toDomain(): ApprovedDevice {
        return ApprovedDevice(
            deviceId = deviceId,
            displayName = displayName,
            publicKeyIdentity = publicKeyIdentity,
            connectionType = DeviceConnectionType.entries.firstOrNull { it.name == connectionType }
                ?: DeviceConnectionType.LOCAL_PEER,
            approvalStatus = DeviceApprovalStatus.entries.firstOrNull { it.name == approvalStatus }
                ?: DeviceApprovalStatus.PENDING,
            approvedAtEpochMs = approvedAtEpochMs,
            lastAuthenticatedEpochMs = lastAuthenticatedEpochMs,
            connectionHistorySummary = connectionHistorySummary
        )
    }
}
