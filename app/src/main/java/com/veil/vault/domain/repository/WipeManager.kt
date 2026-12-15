package com.veil.vault.domain.repository

import com.veil.vault.core.wipe.WipeStage
import kotlinx.coroutines.flow.StateFlow

sealed class WipeStatus {
    data object Idle : WipeStatus()
    data class InProgress(val stage: WipeStage) : WipeStatus()
    data class CompletedReset(val verifiedClean: Boolean) : WipeStatus()
    data class FailedVerification(val remainingArtifacts: List<String>) : WipeStatus()
}

interface WipeManager {
    val status: StateFlow<WipeStatus>

    fun isWipePending(): Boolean
    fun isPostWipeGalleryActive(): Boolean
    suspend fun executeEmergencyWipe(): WipeStatus
    suspend fun resumeWipeIfPending(): WipeStatus
    fun acknowledgeWipeCompletion()
}
