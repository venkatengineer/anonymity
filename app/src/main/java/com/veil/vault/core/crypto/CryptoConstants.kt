package com.veil.vault.core.crypto

/**
 * Cryptographic parameters, envelope format versions, and Keystore identifiers
 * used across PROJECT VEIL.
 */
object CryptoConstants {
    const val ENCRYPTION_VERSION_V1: Int = 1

    const val AES_KEY_SIZE_BITS: Int = 256
    const val AES_KEY_SIZE_BYTES: Int = 32
    const val GCM_NONCE_SIZE_BYTES: Int = 12
    const val GCM_TAG_SIZE_BITS: Int = 128
    const val GCM_TAG_SIZE_BYTES: Int = 16

    const val SALT_SIZE_BYTES: Int = 32

    // Production Argon2id parameters (RFC 9106 balanced for mobile hardware)
    const val ARGON2_DEFAULT_MEMORY_KIB: Int = 32 * 1024 // 32 MiB
    const val ARGON2_DEFAULT_ITERATIONS: Int = 3
    const val ARGON2_DEFAULT_PARALLELISM: Int = 1
    const val ARGON2_DEFAULT_HASH_LENGTH: Int = 32
    const val ARGON2_VERSION_13: Int = 0x13

    const val KEYSTORE_PROVIDER: String = "AndroidKeyStore"
    const val KEYSTORE_ROOT_ALIAS: String = "veil_keystore_root_wrapping_key_v1"
    const val KEYSTORE_DB_ALIAS: String = "veil_keystore_db_wrapping_key_v1"

    const val KEY_TYPE_APPLICATION_ROOT: String = "APPLICATION_ROOT_KEY"
    const val KEY_TYPE_VAULT_MASTER: String = "VAULT_MASTER_KEY"
}
