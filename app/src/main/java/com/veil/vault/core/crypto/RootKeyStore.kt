package com.veil.vault.core.crypto

/**
 * Hardware-backing status reported by the underlying key store.
 */
enum class KeyHardwareBacking {
    STRONGBOX,
    TEE_OR_HARDWARE,
    SOFTWARE_OR_UNKNOWN
}

/**
 * Abstraction over Android Keystore wrapping keys so that cryptographic key
 * hierarchy tests can run in JVM environments while production enforces AndroidKeyStore.
 */
interface RootKeyStore {
    fun ensureKey(alias: String): KeyHardwareBacking
    fun getHardwareBacking(alias: String): KeyHardwareBacking
    fun hasKey(alias: String): Boolean
    fun wrap(alias: String, plaintextKey: ByteArray, associatedData: ByteArray = ByteArray(0)): VeilEncryptedEnvelope
    fun unwrap(alias: String, envelope: VeilEncryptedEnvelope, associatedData: ByteArray = ByteArray(0)): ByteArray
    fun deleteKey(alias: String)
}
