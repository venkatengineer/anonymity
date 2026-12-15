package com.veil.vault.core.crypto

import java.nio.ByteBuffer

/**
 * Versioned binary envelope for AES-256-GCM authenticated ciphertexts.
 *
 * Wire format:
 * - 4 bytes: Magic ("VEIL")
 * - 1 byte : Encryption format version (1)
 * - 1 byte : Nonce length in bytes (12)
 * - N bytes: 96-bit nonce
 * - 4 bytes: Ciphertext + 16-byte GCM tag length (big-endian int)
 * - M bytes: Ciphertext || GCM tag
 */
class VeilEncryptedEnvelope(
    val version: Int,
    val nonce: ByteArray,
    val ciphertextWithTag: ByteArray
) {
    init {
        require(version == CryptoConstants.ENCRYPTION_VERSION_V1) {
            "Unsupported encryption version: $version"
        }
        require(nonce.size == CryptoConstants.GCM_NONCE_SIZE_BYTES) {
            "Invalid GCM nonce length: ${nonce.size}"
        }
        require(ciphertextWithTag.size >= CryptoConstants.GCM_TAG_SIZE_BYTES) {
            "Ciphertext shorter than GCM tag."
        }
    }

    fun toBytes(): ByteArray {
        val totalSize = MAGIC.size + 1 + 1 + nonce.size + 4 + ciphertextWithTag.size
        val buffer = ByteBuffer.allocate(totalSize)
        buffer.put(MAGIC)
        buffer.put(version.toByte())
        buffer.put(nonce.size.toByte())
        buffer.put(nonce)
        buffer.putInt(ciphertextWithTag.size)
        buffer.put(ciphertextWithTag)
        return buffer.array()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VeilEncryptedEnvelope) return false
        return version == other.version &&
            nonce.contentEquals(other.nonce) &&
            ciphertextWithTag.contentEquals(other.ciphertextWithTag)
    }

    override fun hashCode(): Int {
        var result = version
        result = 31 * result + nonce.contentHashCode()
        result = 31 * result + ciphertextWithTag.contentHashCode()
        return result
    }

    companion object {
        private val MAGIC = byteArrayOf('V'.code.toByte(), 'E'.code.toByte(), 'I'.code.toByte(), 'L'.code.toByte())
        private const val MIN_HEADER_BYTES = 4 + 1 + 1 + CryptoConstants.GCM_NONCE_SIZE_BYTES + 4

        fun fromBytes(raw: ByteArray): VeilEncryptedEnvelope {
            if (raw.size < MIN_HEADER_BYTES + CryptoConstants.GCM_TAG_SIZE_BYTES) {
                throw InvalidEnvelopeException("Encrypted envelope truncated or malformed.")
            }
            val buffer = ByteBuffer.wrap(raw)
            val magic = ByteArray(4)
            buffer.get(magic)
            if (!magic.contentEquals(MAGIC)) {
                throw InvalidEnvelopeException("Invalid encrypted envelope magic header.")
            }
            val version = buffer.get().toInt() and 0xFF
            if (version != CryptoConstants.ENCRYPTION_VERSION_V1) {
                throw InvalidEnvelopeException("Unsupported envelope version: $version")
            }
            val nonceLen = buffer.get().toInt() and 0xFF
            if (nonceLen != CryptoConstants.GCM_NONCE_SIZE_BYTES) {
                throw InvalidEnvelopeException("Invalid nonce length in envelope: $nonceLen")
            }
            val nonce = ByteArray(nonceLen)
            buffer.get(nonce)
            val cipherLen = buffer.getInt()
            if (cipherLen < CryptoConstants.GCM_TAG_SIZE_BYTES || cipherLen != buffer.remaining()) {
                throw InvalidEnvelopeException("Invalid ciphertext length in envelope.")
            }
            val cipher = ByteArray(cipherLen)
            buffer.get(cipher)
            return VeilEncryptedEnvelope(version = version, nonce = nonce, ciphertextWithTag = cipher)
        }
    }
}
