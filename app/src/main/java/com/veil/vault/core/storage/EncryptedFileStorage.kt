package com.veil.vault.core.storage

import android.content.Context
import com.veil.vault.core.crypto.AesGcmCipher
import com.veil.vault.core.crypto.CryptoConstants
import com.veil.vault.core.crypto.InvalidEnvelopeException
import com.veil.vault.core.crypto.MemoryCleaner
import com.veil.vault.core.crypto.VeilEncryptedEnvelope
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Encrypted file storage for vault payloads (notes & photos).
 *
 * Security invariants:
 * - Stored strictly under app-private `filesDir/vault_blobs` with opaque UUID filenames.
 * - Never writes plaintext bytes or thumbnails to disk or cache directories.
 * - Uses atomic write-sync-rename so interrupted writes do not leave corrupted final blobs.
 * - Best-effort overwrite before delete (flash wear-leveling caveat documented in SECURITY.md).
 */
@Singleton
class EncryptedFileStorage @Inject constructor(
    @ApplicationContext private val context: Context,
    private val aesGcmCipher: AesGcmCipher
) {
    private val blobsDir: File
        get() = File(context.filesDir, BLOBS_DIR_NAME)

    fun writeEncryptedBlob(
        itemId: String,
        itemType: String,
        encryptionVersion: Int,
        dek: ByteArray,
        plaintext: ByteArray
    ): ByteArray {
        if (!blobsDir.exists()) {
            blobsDir.mkdirs()
        }
        val aad = buildBlobAad(itemId, itemType, encryptionVersion)
        val envelope = aesGcmCipher.encrypt(dek, plaintext, aad)
        val encoded = envelope.toBytes()
        val targetFile = blobFile(itemId)
        val tmpFile = File(blobsDir, "$itemId.vblob.tmp")

        try {
            FileOutputStream(tmpFile).use { fos ->
                fos.write(encoded)
                fos.fd.sync()
            }
            if (targetFile.exists()) {
                targetFile.delete()
            }
            if (!tmpFile.renameTo(targetFile)) {
                tmpFile.copyTo(targetFile, overwrite = true)
                tmpFile.delete()
            }
            return envelope.nonce.copyOf()
        } catch (e: Exception) {
            if (tmpFile.exists()) {
                tmpFile.delete()
            }
            throw e
        } finally {
            MemoryCleaner.wipe(encoded)
        }
    }

    fun readDecryptedBlob(
        itemId: String,
        itemType: String,
        encryptionVersion: Int,
        dek: ByteArray
    ): ByteArray {
        val file = blobFile(itemId)
        if (!file.exists()) {
            throw InvalidEnvelopeException("Encrypted vault blob missing.")
        }
        val raw = file.readBytes()
        return try {
            val envelope = VeilEncryptedEnvelope.fromBytes(raw)
            val aad = buildBlobAad(itemId, itemType, encryptionVersion)
            aesGcmCipher.decrypt(dek, envelope, aad)
        } finally {
            MemoryCleaner.wipe(raw)
        }
    }

    fun deleteBlobSecurely(itemId: String) {
        val file = blobFile(itemId)
        if (file.exists()) {
            bestEffortOverwriteAndDelete(file)
        }
        val tmp = File(blobsDir, "$itemId.vblob.tmp")
        if (tmp.exists()) {
            bestEffortOverwriteAndDelete(tmp)
        }
    }

    fun blobExists(itemId: String): Boolean = blobFile(itemId).exists()

    fun wipeAllBlobs() {
        if (!blobsDir.exists()) return
        blobsDir.listFiles()?.forEach { file ->
            bestEffortOverwriteAndDelete(file)
        }
        blobsDir.deleteRecursively()
    }

    fun countStoredBlobs(): Int {
        if (!blobsDir.exists()) return 0
        return blobsDir.listFiles()?.count { it.name.endsWith(".vblob") } ?: 0
    }

    private fun blobFile(itemId: String): File {
        require(SAFE_ID_REGEX.matches(itemId)) { "Invalid opaque blob identifier." }
        return File(blobsDir, "$itemId.vblob")
    }

    private fun bestEffortOverwriteAndDelete(file: File) {
        try {
            val len = file.length()
            if (len > 0L) {
                RandomAccessFile(file, "rw").use { raf ->
                    val chunk = ByteArray(minOf(len, 8192L).toInt())
                    var remaining = len
                    raf.seek(0L)
                    while (remaining > 0L) {
                        val toWrite = minOf(remaining, chunk.size.toLong()).toInt()
                        raf.write(chunk, 0, toWrite)
                        remaining -= toWrite
                    }
                    raf.fd.sync()
                }
            }
        } catch (_: Exception) {
            // Best-effort overwrite; deletion must still proceed
        } finally {
            file.delete()
        }
    }

    private fun buildBlobAad(itemId: String, itemType: String, version: Int): ByteArray =
        "veil:blob:$itemId|$itemType|v$version".toByteArray(StandardCharsets.UTF_8)

    companion object {
        private const val BLOBS_DIR_NAME = "vault_blobs"
        private val SAFE_ID_REGEX = Regex("^[a-zA-Z0-9_-]{8,128}$")
    }
}
