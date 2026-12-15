package com.veil.vault.core.crypto

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Hardware-backed (StrongBox or TEE where available) AES-256-GCM Keystore wrapper.
 */
@Singleton
class AndroidKeystoreRootKeyStore @Inject constructor() : RootKeyStore {

    private fun loadKeyStore(): KeyStore {
        return try {
            KeyStore.getInstance(CryptoConstants.KEYSTORE_PROVIDER).apply { load(null) }
        } catch (e: Exception) {
            throw KeystoreUnavailableException("Unable to load AndroidKeyStore.", e)
        }
    }

    @Synchronized
    override fun ensureKey(alias: String): KeyHardwareBacking {
        val keyStore = loadKeyStore()
        if (!keyStore.containsAlias(alias)) {
            generateKeystoreAesKey(alias, tryStrongBox = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
        }
        return getHardwareBacking(alias)
    }

    override fun hasKey(alias: String): Boolean {
        val keyStore = loadKeyStore()
        return keyStore.containsAlias(alias)
    }

    override fun getHardwareBacking(alias: String): KeyHardwareBacking {
        val keyStore = loadKeyStore()
        val key = keyStore.getKey(alias, null) as? SecretKey
            ?: return KeyHardwareBacking.SOFTWARE_OR_UNKNOWN
        return try {
            val factory = SecretKeyFactory.getInstance(key.algorithm, CryptoConstants.KEYSTORE_PROVIDER)
            val info = factory.getKeySpec(key, KeyInfo::class.java) as KeyInfo
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                when (info.securityLevel) {
                    KeyProperties.SECURITY_LEVEL_STRONGBOX -> KeyHardwareBacking.STRONGBOX
                    KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> KeyHardwareBacking.TEE_OR_HARDWARE
                    else -> KeyHardwareBacking.SOFTWARE_OR_UNKNOWN
                }
            } else {
                @Suppress("DEPRECATION")
                if (info.isInsideSecureHardware) {
                    KeyHardwareBacking.TEE_OR_HARDWARE
                } else {
                    KeyHardwareBacking.SOFTWARE_OR_UNKNOWN
                }
            }
        } catch (_: Exception) {
            KeyHardwareBacking.SOFTWARE_OR_UNKNOWN
        }
    }

    override fun wrap(
        alias: String,
        plaintextKey: ByteArray,
        associatedData: ByteArray
    ): VeilEncryptedEnvelope {
        ensureKey(alias)
        val key = getSecretKey(alias)
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            if (associatedData.isNotEmpty()) {
                cipher.updateAAD(associatedData)
            }
            val ciphertext = cipher.doFinal(plaintextKey)
            val iv = cipher.iv
            VeilEncryptedEnvelope(
                version = CryptoConstants.ENCRYPTION_VERSION_V1,
                nonce = iv,
                ciphertextWithTag = ciphertext
            )
        } catch (e: Exception) {
            throw KeyWrappingException("Failed to wrap key with AndroidKeyStore alias.", e)
        }
    }

    override fun unwrap(
        alias: String,
        envelope: VeilEncryptedEnvelope,
        associatedData: ByteArray
    ): ByteArray {
        if (!hasKey(alias)) {
            throw KeyDestroyedException("AndroidKeyStore alias is absent or destroyed.")
        }
        val key = getSecretKey(alias)
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val gcmSpec = GCMParameterSpec(CryptoConstants.GCM_TAG_SIZE_BITS, envelope.nonce)
            cipher.init(Cipher.DECRYPT_MODE, key, gcmSpec)
            if (associatedData.isNotEmpty()) {
                cipher.updateAAD(associatedData)
            }
            cipher.doFinal(envelope.ciphertextWithTag)
        } catch (e: AEADBadTagException) {
            throw AuthenticationTagMismatchException(e)
        } catch (e: VeilCryptoException) {
            throw e
        } catch (e: Exception) {
            throw KeyWrappingException("Failed to unwrap key with AndroidKeyStore alias.", e)
        }
    }

    @Synchronized
    override fun deleteKey(alias: String) {
        val keyStore = loadKeyStore()
        if (keyStore.containsAlias(alias)) {
            keyStore.deleteEntry(alias)
        }
    }

    private fun getSecretKey(alias: String): SecretKey {
        val keyStore = loadKeyStore()
        return (keyStore.getKey(alias, null) as? SecretKey)
            ?: throw KeyDestroyedException("Keystore key missing.")
    }

    private fun generateKeystoreAesKey(alias: String, tryStrongBox: Boolean) {
        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            CryptoConstants.KEYSTORE_PROVIDER
        )
        val builder = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(CryptoConstants.AES_KEY_SIZE_BITS)
            .setRandomizedEncryptionRequired(true)

        if (tryStrongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            builder.setIsStrongBoxBacked(true)
        }

        try {
            keyGenerator.init(builder.build())
            keyGenerator.generateKey()
        } catch (e: Exception) {
            if (tryStrongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                e is StrongBoxUnavailableException
            ) {
                generateKeystoreAesKey(alias, tryStrongBox = false)
            } else {
                throw KeystoreUnavailableException("Failed to generate AndroidKeyStore key.", e)
            }
        }
    }

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
