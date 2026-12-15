package com.veil.vault.data.repository

import com.veil.vault.core.crypto.AesGcmCipher
import com.veil.vault.core.crypto.CryptoConstants
import com.veil.vault.core.crypto.KeyHierarchyManager
import com.veil.vault.core.crypto.MemoryCleaner
import com.veil.vault.core.crypto.VeilEncryptedEnvelope
import com.veil.vault.core.database.dao.VaultItemDao
import com.veil.vault.core.database.entities.VaultItemEntity
import com.veil.vault.core.database.entities.VaultItemType
import com.veil.vault.core.security.TimeProvider
import com.veil.vault.core.session.SessionManager
import com.veil.vault.core.session.VaultAccessCapability
import com.veil.vault.core.storage.EncryptedFileStorage
import com.veil.vault.domain.model.VaultNoteDetail
import com.veil.vault.domain.model.VaultNoteSummary
import com.veil.vault.domain.model.VaultPhotoContent
import com.veil.vault.domain.model.VaultPhotoSummary
import com.veil.vault.domain.repository.VaultRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.util.UUID
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

@Singleton
class VaultRepositoryImpl(
    private val vaultItemDaoProvider: Provider<VaultItemDao>,
    private val keyHierarchyManager: KeyHierarchyManager,
    private val aesGcmCipher: AesGcmCipher,
    private val encryptedFileStorage: EncryptedFileStorage,
    private val sessionManager: SessionManager,
    private val timeProvider: TimeProvider,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : VaultRepository {

    @Inject
    constructor(
        vaultItemDaoProvider: Provider<VaultItemDao>,
        keyHierarchyManager: KeyHierarchyManager,
        aesGcmCipher: AesGcmCipher,
        encryptedFileStorage: EncryptedFileStorage,
        sessionManager: SessionManager,
        timeProvider: TimeProvider
    ) : this(
        vaultItemDaoProvider = vaultItemDaoProvider,
        keyHierarchyManager = keyHierarchyManager,
        aesGcmCipher = aesGcmCipher,
        encryptedFileStorage = encryptedFileStorage,
        sessionManager = sessionManager,
        timeProvider = timeProvider,
        ioDispatcher = Dispatchers.IO
    )

    private val vaultItemDao: VaultItemDao
        get() = vaultItemDaoProvider.get()

    override fun observeNoteCount(): Flow<Int> = vaultItemDao.observeCountByType(VaultItemType.NOTE)

    override fun observePhotoCount(): Flow<Int> = vaultItemDao.observeCountByType(VaultItemType.PHOTO)

    override suspend fun listNotes(capability: VaultAccessCapability): List<VaultNoteSummary> =
        withContext(ioDispatcher) {
            val entities = vaultItemDao.getByType(VaultItemType.NOTE)
            sessionManager.withAuthorizedVaultKey(capability) { vmk ->
                entities.map { entity ->
                    val dek = keyHierarchyManager.unwrapDek(
                        vaultMasterKey = vmk,
                        wrappedDekBytes = entity.wrappedDEK,
                        itemId = entity.itemId,
                        itemType = entity.itemType.name,
                        encryptionVersion = entity.encryptionVersion
                    )
                    try {
                        val title = decryptStringField(dek, entity.encryptedFilename, entity.itemId, "filename")
                        val meta = decryptMetadata(dek, entity.encryptedMetadata, entity.itemId)
                        VaultNoteSummary(
                            itemId = entity.itemId,
                            title = title,
                            updatedAtEpochMs = meta.optLong("ts", entity.createdAt)
                        )
                    } finally {
                        MemoryCleaner.wipe(dek)
                    }
                }
            }
        }

    override suspend fun createNote(
        capability: VaultAccessCapability,
        title: String,
        content: String
    ): VaultNoteDetail = withContext(ioDispatcher) {
        val itemId = "note_${UUID.randomUUID().toString().replace("-", "")}"
        val now = timeProvider.wallClockEpochMs()
        val cleanTitle = title.ifBlank { "Untitled Note" }

        val entity = sessionManager.withAuthorizedVaultKey(capability) { vmk ->
            val wrapped = keyHierarchyManager.generateAndWrapDek(
                vaultMasterKey = vmk,
                itemId = itemId,
                itemType = VaultItemType.NOTE.name
            )
            try {
                val encTitle = encryptStringField(wrapped.plaintextDek, cleanTitle, itemId, "filename")
                val metaJson = JSONObject().apply {
                    put("ts", now)
                    put("kind", "note")
                }.toString()
                val encMeta = encryptStringField(wrapped.plaintextDek, metaJson, itemId, "metadata")
                val contentBytes = content.toByteArray(StandardCharsets.UTF_8)
                val blobNonce = try {
                    encryptedFileStorage.writeEncryptedBlob(
                        itemId = itemId,
                        itemType = VaultItemType.NOTE.name,
                        encryptionVersion = CryptoConstants.ENCRYPTION_VERSION_V1,
                        dek = wrapped.plaintextDek,
                        plaintext = contentBytes
                    )
                } finally {
                    MemoryCleaner.wipe(contentBytes)
                }
                VaultItemEntity(
                    itemId = itemId,
                    itemType = VaultItemType.NOTE,
                    encryptedFilename = encTitle,
                    encryptedMetadata = encMeta,
                    wrappedDEK = wrapped.wrappedDekBytes,
                    nonce = blobNonce,
                    encryptionVersion = wrapped.encryptionVersion,
                    createdAt = bucketTimestampToDay(now)
                )
            } finally {
                MemoryCleaner.wipe(wrapped.plaintextDek)
            }
        }

        vaultItemDao.upsert(entity)
        VaultNoteDetail(itemId = itemId, title = cleanTitle, content = content, updatedAtEpochMs = now)
    }

    override suspend fun readNote(
        capability: VaultAccessCapability,
        itemId: String
    ): VaultNoteDetail = withContext(ioDispatcher) {
        val entity = vaultItemDao.getById(itemId)
            ?: throw NoSuchElementException("Note not found.")
        require(entity.itemType == VaultItemType.NOTE) { "Item is not a note." }

        sessionManager.withAuthorizedVaultKey(capability) { vmk ->
            val dek = keyHierarchyManager.unwrapDek(
                vaultMasterKey = vmk,
                wrappedDekBytes = entity.wrappedDEK,
                itemId = entity.itemId,
                itemType = entity.itemType.name,
                encryptionVersion = entity.encryptionVersion
            )
            var contentBytes: ByteArray? = null
            try {
                val title = decryptStringField(dek, entity.encryptedFilename, entity.itemId, "filename")
                val meta = decryptMetadata(dek, entity.encryptedMetadata, entity.itemId)
                contentBytes = encryptedFileStorage.readDecryptedBlob(
                    itemId = entity.itemId,
                    itemType = entity.itemType.name,
                    encryptionVersion = entity.encryptionVersion,
                    dek = dek
                )
                val content = String(contentBytes, StandardCharsets.UTF_8)
                VaultNoteDetail(
                    itemId = entity.itemId,
                    title = title,
                    content = content,
                    updatedAtEpochMs = meta.optLong("ts", entity.createdAt)
                )
            } finally {
                MemoryCleaner.wipe(dek, contentBytes)
            }
        }
    }

    override suspend fun updateNote(
        capability: VaultAccessCapability,
        itemId: String,
        title: String,
        content: String
    ): VaultNoteDetail = withContext(ioDispatcher) {
        val existing = vaultItemDao.getById(itemId)
            ?: throw NoSuchElementException("Note not found.")
        require(existing.itemType == VaultItemType.NOTE) { "Item is not a note." }

        val now = timeProvider.wallClockEpochMs()
        val cleanTitle = title.ifBlank { "Untitled Note" }

        val updated = sessionManager.withAuthorizedVaultKey(capability) { vmk ->
            val dek = keyHierarchyManager.unwrapDek(
                vaultMasterKey = vmk,
                wrappedDekBytes = existing.wrappedDEK,
                itemId = existing.itemId,
                itemType = existing.itemType.name,
                encryptionVersion = existing.encryptionVersion
            )
            try {
                val encTitle = encryptStringField(dek, cleanTitle, itemId, "filename")
                val metaJson = JSONObject().apply {
                    put("ts", now)
                    put("kind", "note")
                }.toString()
                val encMeta = encryptStringField(dek, metaJson, itemId, "metadata")
                val contentBytes = content.toByteArray(StandardCharsets.UTF_8)
                val freshBlobNonce = try {
                    encryptedFileStorage.writeEncryptedBlob(
                        itemId = itemId,
                        itemType = VaultItemType.NOTE.name,
                        encryptionVersion = existing.encryptionVersion,
                        dek = dek,
                        plaintext = contentBytes
                    )
                } finally {
                    MemoryCleaner.wipe(contentBytes)
                }
                existing.copy(
                    encryptedFilename = encTitle,
                    encryptedMetadata = encMeta,
                    nonce = freshBlobNonce
                )
            } finally {
                MemoryCleaner.wipe(dek)
            }
        }

        vaultItemDao.upsert(updated)
        VaultNoteDetail(itemId = itemId, title = cleanTitle, content = content, updatedAtEpochMs = now)
    }

    override suspend fun deleteNote(capability: VaultAccessCapability, itemId: String) =
        withContext(ioDispatcher) {
            sessionManager.withAuthorizedVaultKey(capability) { _ ->
                encryptedFileStorage.deleteBlobSecurely(itemId)
            }
            vaultItemDao.deleteById(itemId)
        }

    override suspend fun listPhotos(capability: VaultAccessCapability): List<VaultPhotoSummary> =
        withContext(ioDispatcher) {
            val entities = vaultItemDao.getByType(VaultItemType.PHOTO)
            sessionManager.withAuthorizedVaultKey(capability) { vmk ->
                entities.map { entity ->
                    val dek = keyHierarchyManager.unwrapDek(
                        vaultMasterKey = vmk,
                        wrappedDekBytes = entity.wrappedDEK,
                        itemId = entity.itemId,
                        itemType = entity.itemType.name,
                        encryptionVersion = entity.encryptionVersion
                    )
                    try {
                        val label = decryptStringField(dek, entity.encryptedFilename, entity.itemId, "filename")
                        val meta = decryptMetadata(dek, entity.encryptedMetadata, entity.itemId)
                        VaultPhotoSummary(
                            itemId = entity.itemId,
                            displayLabel = label,
                            mimeType = meta.optString("mime", "image/jpeg"),
                            importedAtEpochMs = meta.optLong("ts", entity.createdAt)
                        )
                    } finally {
                        MemoryCleaner.wipe(dek)
                    }
                }
            }
        }

    override suspend fun importPhoto(
        capability: VaultAccessCapability,
        displayLabel: String,
        mimeType: String,
        imageBytes: ByteArray
    ): VaultPhotoSummary = withContext(ioDispatcher) {
        require(imageBytes.isNotEmpty()) { "Imported photo has no content." }
        val itemId = "photo_${UUID.randomUUID().toString().replace("-", "")}"
        val now = timeProvider.wallClockEpochMs()
        val safeLabel = displayLabel.ifBlank { "Private Photo" }
        val safeMime = mimeType.ifBlank { "image/jpeg" }

        val entity = sessionManager.withAuthorizedVaultKey(capability) { vmk ->
            val wrapped = keyHierarchyManager.generateAndWrapDek(
                vaultMasterKey = vmk,
                itemId = itemId,
                itemType = VaultItemType.PHOTO.name
            )
            try {
                val encLabel = encryptStringField(wrapped.plaintextDek, safeLabel, itemId, "filename")
                val metaJson = JSONObject().apply {
                    put("ts", now)
                    put("mime", safeMime)
                }.toString()
                val encMeta = encryptStringField(wrapped.plaintextDek, metaJson, itemId, "metadata")
                val blobNonce = encryptedFileStorage.writeEncryptedBlob(
                    itemId = itemId,
                    itemType = VaultItemType.PHOTO.name,
                    encryptionVersion = CryptoConstants.ENCRYPTION_VERSION_V1,
                    dek = wrapped.plaintextDek,
                    plaintext = imageBytes
                )
                VaultItemEntity(
                    itemId = itemId,
                    itemType = VaultItemType.PHOTO,
                    encryptedFilename = encLabel,
                    encryptedMetadata = encMeta,
                    wrappedDEK = wrapped.wrappedDekBytes,
                    nonce = blobNonce,
                    encryptionVersion = wrapped.encryptionVersion,
                    createdAt = bucketTimestampToDay(now)
                )
            } finally {
                MemoryCleaner.wipe(wrapped.plaintextDek)
                MemoryCleaner.wipe(imageBytes)
            }
        }

        vaultItemDao.upsert(entity)
        VaultPhotoSummary(
            itemId = itemId,
            displayLabel = safeLabel,
            mimeType = safeMime,
            importedAtEpochMs = now
        )
    }

    override suspend fun readPhoto(
        capability: VaultAccessCapability,
        itemId: String
    ): VaultPhotoContent = withContext(ioDispatcher) {
        val entity = vaultItemDao.getById(itemId)
            ?: throw NoSuchElementException("Photo not found.")
        require(entity.itemType == VaultItemType.PHOTO) { "Item is not a photo." }

        sessionManager.withAuthorizedVaultKey(capability) { vmk ->
            val dek = keyHierarchyManager.unwrapDek(
                vaultMasterKey = vmk,
                wrappedDekBytes = entity.wrappedDEK,
                itemId = entity.itemId,
                itemType = entity.itemType.name,
                encryptionVersion = entity.encryptionVersion
            )
            try {
                val label = decryptStringField(dek, entity.encryptedFilename, entity.itemId, "filename")
                val meta = decryptMetadata(dek, entity.encryptedMetadata, entity.itemId)
                val bytes = encryptedFileStorage.readDecryptedBlob(
                    itemId = entity.itemId,
                    itemType = entity.itemType.name,
                    encryptionVersion = entity.encryptionVersion,
                    dek = dek
                )
                VaultPhotoContent(
                    itemId = entity.itemId,
                    displayLabel = label,
                    mimeType = meta.optString("mime", "image/jpeg"),
                    imageBytes = bytes
                )
            } finally {
                MemoryCleaner.wipe(dek)
            }
        }
    }

    override suspend fun deletePhoto(capability: VaultAccessCapability, itemId: String) =
        withContext(ioDispatcher) {
            sessionManager.withAuthorizedVaultKey(capability) { _ ->
                encryptedFileStorage.deleteBlobSecurely(itemId)
            }
            vaultItemDao.deleteById(itemId)
        }

    override suspend fun rotateItemDek(capability: VaultAccessCapability, itemId: String) =
        withContext(ioDispatcher) {
            val entity = vaultItemDao.getById(itemId)
                ?: throw NoSuchElementException("Vault item not found.")

            val updated = sessionManager.withAuthorizedVaultKey(capability) { vmk ->
                val oldDek = keyHierarchyManager.unwrapDek(
                    vaultMasterKey = vmk,
                    wrappedDekBytes = entity.wrappedDEK,
                    itemId = entity.itemId,
                    itemType = entity.itemType.name,
                    encryptionVersion = entity.encryptionVersion
                )
                val newWrapped = keyHierarchyManager.generateAndWrapDek(
                    vaultMasterKey = vmk,
                    itemId = entity.itemId,
                    itemType = entity.itemType.name,
                    encryptionVersion = entity.encryptionVersion
                )
                var oldFilenameBytes: ByteArray? = null
                var oldMetaBytes: ByteArray? = null
                var oldBlobBytes: ByteArray? = null
                try {
                    oldFilenameBytes = aesGcmCipher.decrypt(
                        oldDek,
                        VeilEncryptedEnvelope.fromBytes(entity.encryptedFilename),
                        fieldAad(entity.itemId, "filename")
                    )
                    oldMetaBytes = aesGcmCipher.decrypt(
                        oldDek,
                        VeilEncryptedEnvelope.fromBytes(entity.encryptedMetadata),
                        fieldAad(entity.itemId, "metadata")
                    )
                    oldBlobBytes = encryptedFileStorage.readDecryptedBlob(
                        entity.itemId,
                        entity.itemType.name,
                        entity.encryptionVersion,
                        oldDek
                    )
                    val newEncFilename = aesGcmCipher.encrypt(
                        newWrapped.plaintextDek,
                        oldFilenameBytes,
                        fieldAad(entity.itemId, "filename")
                    ).toBytes()
                    val newEncMeta = aesGcmCipher.encrypt(
                        newWrapped.plaintextDek,
                        oldMetaBytes,
                        fieldAad(entity.itemId, "metadata")
                    ).toBytes()
                    val newNonce = encryptedFileStorage.writeEncryptedBlob(
                        entity.itemId,
                        entity.itemType.name,
                        newWrapped.encryptionVersion,
                        newWrapped.plaintextDek,
                        oldBlobBytes
                    )
                    entity.copy(
                        encryptedFilename = newEncFilename,
                        encryptedMetadata = newEncMeta,
                        wrappedDEK = newWrapped.wrappedDekBytes,
                        nonce = newNonce
                    )
                } finally {
                    MemoryCleaner.wipe(oldDek, newWrapped.plaintextDek, oldFilenameBytes, oldMetaBytes, oldBlobBytes)
                }
            }
            vaultItemDao.upsert(updated)
        }

    private fun encryptStringField(dek: ByteArray, value: String, itemId: String, field: String): ByteArray {
        val raw = value.toByteArray(StandardCharsets.UTF_8)
        return try {
            aesGcmCipher.encrypt(dek, raw, fieldAad(itemId, field)).toBytes()
        } finally {
            MemoryCleaner.wipe(raw)
        }
    }

    private fun decryptStringField(dek: ByteArray, encrypted: ByteArray, itemId: String, field: String): String {
        val envelope = VeilEncryptedEnvelope.fromBytes(encrypted)
        val raw = aesGcmCipher.decrypt(dek, envelope, fieldAad(itemId, field))
        return try {
            String(raw, StandardCharsets.UTF_8)
        } finally {
            MemoryCleaner.wipe(raw)
        }
    }

    private fun decryptMetadata(dek: ByteArray, encrypted: ByteArray, itemId: String): JSONObject {
        val jsonStr = decryptStringField(dek, encrypted, itemId, "metadata")
        return JSONObject(jsonStr)
    }

    private fun fieldAad(itemId: String, field: String): ByteArray =
        "veil:field:$itemId|$field".toByteArray(StandardCharsets.UTF_8)

    private fun bucketTimestampToDay(epochMs: Long): Long {
        val dayMs = 86_400_000L
        return epochMs - (epochMs % dayMs)
    }
}
