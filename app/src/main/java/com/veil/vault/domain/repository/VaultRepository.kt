package com.veil.vault.domain.repository

import com.veil.vault.core.session.VaultAccessCapability
import com.veil.vault.domain.model.VaultNoteDetail
import com.veil.vault.domain.model.VaultNoteSummary
import com.veil.vault.domain.model.VaultPhotoContent
import com.veil.vault.domain.model.VaultPhotoSummary
import kotlinx.coroutines.flow.Flow

interface VaultRepository {
    fun observeNoteCount(): Flow<Int>
    fun observePhotoCount(): Flow<Int>

    suspend fun listNotes(capability: VaultAccessCapability): List<VaultNoteSummary>
    suspend fun createNote(
        capability: VaultAccessCapability,
        title: String,
        content: String
    ): VaultNoteDetail
    suspend fun readNote(capability: VaultAccessCapability, itemId: String): VaultNoteDetail
    suspend fun updateNote(
        capability: VaultAccessCapability,
        itemId: String,
        title: String,
        content: String
    ): VaultNoteDetail
    suspend fun deleteNote(capability: VaultAccessCapability, itemId: String)

    suspend fun listPhotos(capability: VaultAccessCapability): List<VaultPhotoSummary>
    suspend fun importPhoto(
        capability: VaultAccessCapability,
        displayLabel: String,
        mimeType: String,
        imageBytes: ByteArray
    ): VaultPhotoSummary
    suspend fun readPhoto(capability: VaultAccessCapability, itemId: String): VaultPhotoContent
    suspend fun deletePhoto(capability: VaultAccessCapability, itemId: String)

    suspend fun rotateItemDek(capability: VaultAccessCapability, itemId: String)
}
