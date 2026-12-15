package com.veil.vault.core.crypto

import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Authenticated AES-256-GCM encryption primitive.
 *
 * Guarantees a fresh cryptographically random 96-bit nonce for every encryption
 * operation and authenticates optional Associated Authenticated Data (AAD).
 */
@Singleton
class AesGcmCipher @Inject constructor() {

    private val secureRandom = SecureRandom()

    fun generateRandomKey256(): ByteArray {
        return generateRandomBytes(CryptoConstants.AES_KEY_SIZE_BYTES)
    }

    fun generateRandomBytes(length: Int): ByteArray {
        require(length > 0) { "Random byte length must be positive." }
        return ByteArray(length).also { secureRandom.nextBytes(it) }
    }

    fun encrypt(
        key: ByteArray,
        plaintext: ByteArray,
        associatedData: ByteArray = ByteArray(0)
    ): VeilEncryptedEnvelope {
        require(key.size == CryptoConstants.AES_KEY_SIZE_BYTES) {
            "AES-256 key must be exactly 32 bytes."
        }
        val nonce = generateRandomBytes(CryptoConstants.GCM_NONCE_SIZE_BYTES)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val keySpec = SecretKeySpec(key, ALGORITHM_AES)
        val gcmSpec = GCMParameterSpec(CryptoConstants.GCM_TAG_SIZE_BITS, nonce)
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, gcmSpec)
        if (associatedData.isNotEmpty()) {
            cipher.updateAAD(associatedData)
        }
        val ciphertextWithTag = cipher.doFinal(plaintext)
        return VeilEncryptedEnvelope(
            version = CryptoConstants.ENCRYPTION_VERSION_V1,
            nonce = nonce,
            ciphertextWithTag = ciphertextWithTag
        )
    }

    fun decrypt(
        key: ByteArray,
        envelope: VeilEncryptedEnvelope,
        associatedData: ByteArray = ByteArray(0)
    ): ByteArray {
        require(key.size == CryptoConstants.AES_KEY_SIZE_BYTES) {
            "AES-256 key must be exactly 32 bytes."
        }
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val keySpec = SecretKeySpec(key, ALGORITHM_AES)
            val gcmSpec = GCMParameterSpec(CryptoConstants.GCM_TAG_SIZE_BITS, envelope.nonce)
            cipher.init(Cipher.DECRYPT_MODE, keySpec, gcmSpec)
            if (associatedData.isNotEmpty()) {
                cipher.updateAAD(associatedData)
            }
            cipher.doFinal(envelope.ciphertextWithTag)
        } catch (e: AEADBadTagException) {
            throw AuthenticationTagMismatchException(e)
        }
    }

    companion object {
        private const val ALGORITHM_AES = "AES"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
