package com.veil.vault.core.crypto

import com.veil.vault.core.database.dao.KeyRegistryDao
import com.veil.vault.core.database.entities.KeyRegistryEntity
import java.nio.charset.StandardCharsets
import java.util.UUID
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/**
 * Envelope encryption key hierarchy manager:
 *
 * Android Keystore (non-exportable AES-256-GCM key)
 *     -> Application Root Key (ARK, 256-bit random AES key)
 *         -> Vault Master Key (VMK, 256-bit random AES key, ALSO protected by Vault-KEK from Vault password)
 *             -> Individual Data Encryption Keys (DEKs, 256-bit random AES key per item)
 *
 * Neither ARK nor VMK nor any DEK is ever persisted in plaintext.
 */
@Singleton
class KeyHierarchyManager @Inject constructor(
    private val rootKeyStore: RootKeyStore,
    private val aesGcmCipher: AesGcmCipher,
    private val keyRegistryDaoProvider: Provider<KeyRegistryDao>
) {
    private val keyRegistryDao: KeyRegistryDao
        get() = keyRegistryDaoProvider.get()

    data class WrappedDek(
        val plaintextDek: ByteArray,
        val wrappedDekBytes: ByteArray,
        val primaryNonce: ByteArray,
        val encryptionVersion: Int
    )

    suspend fun ensureApplicationRootKey(): KeyRegistryEntity {
        val existing = keyRegistryDao.getLatestByType(CryptoConstants.KEY_TYPE_APPLICATION_ROOT)
        if (existing != null) {
            return existing
        }
        val keyId = "ark_${UUID.randomUUID()}"
        val keyVersion = 1
        val rawArk = aesGcmCipher.generateRandomKey256()
        return try {
            rootKeyStore.ensureKey(CryptoConstants.KEYSTORE_ROOT_ALIAS)
            val aad = buildKeyAad(keyId, CryptoConstants.KEY_TYPE_APPLICATION_ROOT, keyVersion)
            val envelope = rootKeyStore.wrap(
                alias = CryptoConstants.KEYSTORE_ROOT_ALIAS,
                plaintextKey = rawArk,
                associatedData = aad
            )
            val entity = KeyRegistryEntity(
                keyId = keyId,
                keyType = CryptoConstants.KEY_TYPE_APPLICATION_ROOT,
                wrappedKey = envelope.toBytes(),
                wrappingKeyId = CryptoConstants.KEYSTORE_ROOT_ALIAS,
                keyVersion = keyVersion,
                createdAt = System.currentTimeMillis()
            )
            keyRegistryDao.upsert(entity)
            entity
        } finally {
            MemoryCleaner.wipe(rawArk)
        }
    }

    /**
     * Wraps a secret payload directly under the Application Root Key (used for
     * non-vault configuration secrets such as WireGuard client private keys so they
     * stay isolated from the Vault Master Key).
     */
    suspend fun encryptWithApplicationRootKey(
        plaintext: ByteArray,
        contextAad: ByteArray
    ): ByteArray {
        val ark = unwrapApplicationRootKey()
        return try {
            aesGcmCipher.encrypt(ark, plaintext, contextAad).toBytes()
        } finally {
            MemoryCleaner.wipe(ark)
        }
    }

    suspend fun decryptWithApplicationRootKey(
        encryptedBytes: ByteArray,
        contextAad: ByteArray
    ): ByteArray {
        val ark = unwrapApplicationRootKey()
        return try {
            val envelope = VeilEncryptedEnvelope.fromBytes(encryptedBytes)
            aesGcmCipher.decrypt(ark, envelope, contextAad)
        } finally {
            MemoryCleaner.wipe(ark)
        }
    }

    /**
     * Generates a fresh Vault Master Key and wraps it under BOTH:
     * 1. Vault-KEK (derived from the independent Vault password via Argon2id + HKDF)
     * 2. Application Root Key (protected by Android Keystore)
     */
    suspend fun createVaultMasterKey(
        vaultKeyId: String,
        vaultKek: ByteArray
    ): KeyRegistryEntity {
        val arkEntity = ensureApplicationRootKey()
        val rawArk = unwrapApplicationRootKey(arkEntity)
        val rawVmk = aesGcmCipher.generateRandomKey256()
        val keyVersion = (keyRegistryDao.getLatestByType(CryptoConstants.KEY_TYPE_VAULT_MASTER)?.keyVersion ?: 0) + 1

        return try {
            val innerAad = buildKeyAad(vaultKeyId, CryptoConstants.KEY_TYPE_VAULT_MASTER, keyVersion)
            val innerEnvelope = aesGcmCipher.encrypt(
                key = vaultKek,
                plaintext = rawVmk,
                associatedData = innerAad
            )
            val outerAad = buildKeyAad(vaultKeyId, arkEntity.keyId, keyVersion)
            val outerEnvelope = aesGcmCipher.encrypt(
                key = rawArk,
                plaintext = innerEnvelope.toBytes(),
                associatedData = outerAad
            )
            val entity = KeyRegistryEntity(
                keyId = vaultKeyId,
                keyType = CryptoConstants.KEY_TYPE_VAULT_MASTER,
                wrappedKey = outerEnvelope.toBytes(),
                wrappingKeyId = arkEntity.keyId,
                keyVersion = keyVersion,
                createdAt = System.currentTimeMillis()
            )
            keyRegistryDao.upsert(entity)
            entity
        } finally {
            MemoryCleaner.wipe(rawArk, rawVmk)
        }
    }

    suspend fun getLatestVaultMasterKeyEntry(): KeyRegistryEntity? {
        return keyRegistryDao.getLatestByType(CryptoConstants.KEY_TYPE_VAULT_MASTER)
    }

    /**
     * Unwraps the Vault Master Key. Requires both valid AndroidKeyStore->ARK
     * AND the Vault-KEK derived from the Vault password.
     */
    suspend fun unlockVaultMasterKey(vaultKek: ByteArray): ByteArray {
        val vmkEntry = keyRegistryDao.getLatestByType(CryptoConstants.KEY_TYPE_VAULT_MASTER)
            ?: throw KeyDestroyedException("Vault master key not found.")
        val arkEntry = keyRegistryDao.getById(vmkEntry.wrappingKeyId)
            ?: throw KeyDestroyedException("Wrapping application root key not found.")

        val rawArk = unwrapApplicationRootKey(arkEntry)
        var innerBytes: ByteArray? = null
        return try {
            val outerEnvelope = VeilEncryptedEnvelope.fromBytes(vmkEntry.wrappedKey)
            val outerAad = buildKeyAad(vmkEntry.keyId, arkEntry.keyId, vmkEntry.keyVersion)
            innerBytes = aesGcmCipher.decrypt(rawArk, outerEnvelope, outerAad)

            val innerEnvelope = VeilEncryptedEnvelope.fromBytes(innerBytes)
            val innerAad = buildKeyAad(vmkEntry.keyId, CryptoConstants.KEY_TYPE_VAULT_MASTER, vmkEntry.keyVersion)
            aesGcmCipher.decrypt(vaultKek, innerEnvelope, innerAad)
        } finally {
            MemoryCleaner.wipe(rawArk, innerBytes)
        }
    }

    /**
     * Re-wraps the existing Vault Master Key under a newly derived Vault-KEK
     * (e.g. when changing the Vault password) without re-encrypting every DEK.
     */
    suspend fun rotateVaultPasswordWrapping(
        oldVaultKek: ByteArray,
        newVaultKeyId: String,
        newVaultKek: ByteArray
    ): KeyRegistryEntity {
        val existingVmk = unlockVaultMasterKey(oldVaultKek)
        val arkEntity = ensureApplicationRootKey()
        val rawArk = unwrapApplicationRootKey(arkEntity)
        val newVersion = (keyRegistryDao.getLatestByType(CryptoConstants.KEY_TYPE_VAULT_MASTER)?.keyVersion ?: 0) + 1

        return try {
            val innerAad = buildKeyAad(newVaultKeyId, CryptoConstants.KEY_TYPE_VAULT_MASTER, newVersion)
            val innerEnvelope = aesGcmCipher.encrypt(newVaultKek, existingVmk, innerAad)
            val outerAad = buildKeyAad(newVaultKeyId, arkEntity.keyId, newVersion)
            val outerEnvelope = aesGcmCipher.encrypt(rawArk, innerEnvelope.toBytes(), outerAad)

            val updated = KeyRegistryEntity(
                keyId = newVaultKeyId,
                keyType = CryptoConstants.KEY_TYPE_VAULT_MASTER,
                wrappedKey = outerEnvelope.toBytes(),
                wrappingKeyId = arkEntity.keyId,
                keyVersion = newVersion,
                createdAt = System.currentTimeMillis()
            )
            keyRegistryDao.upsert(updated)
            updated
        } finally {
            MemoryCleaner.wipe(existingVmk, rawArk)
        }
    }

    /**
     * Rotates the Application Root Key and re-wraps the Vault Master Key's outer layer.
     */
    suspend fun rotateApplicationRootKey(vaultKek: ByteArray): KeyRegistryEntity {
        val rawVmk = unlockVaultMasterKey(vaultKek)
        val existingVmkEntry = keyRegistryDao.getLatestByType(CryptoConstants.KEY_TYPE_VAULT_MASTER)
            ?: throw KeyDestroyedException("Vault master key missing during ARK rotation.")
        val prevArk = keyRegistryDao.getLatestByType(CryptoConstants.KEY_TYPE_APPLICATION_ROOT)

        val newArkId = "ark_${UUID.randomUUID()}"
        val newArkVersion = (prevArk?.keyVersion ?: 0) + 1
        val newRawArk = aesGcmCipher.generateRandomKey256()

        return try {
            rootKeyStore.ensureKey(CryptoConstants.KEYSTORE_ROOT_ALIAS)
            val arkAad = buildKeyAad(newArkId, CryptoConstants.KEY_TYPE_APPLICATION_ROOT, newArkVersion)
            val wrappedArk = rootKeyStore.wrap(CryptoConstants.KEYSTORE_ROOT_ALIAS, newRawArk, arkAad)
            val newArkEntity = KeyRegistryEntity(
                keyId = newArkId,
                keyType = CryptoConstants.KEY_TYPE_APPLICATION_ROOT,
                wrappedKey = wrappedArk.toBytes(),
                wrappingKeyId = CryptoConstants.KEYSTORE_ROOT_ALIAS,
                keyVersion = newArkVersion,
                createdAt = System.currentTimeMillis()
            )
            keyRegistryDao.upsert(newArkEntity)

            val newVmkVersion = existingVmkEntry.keyVersion + 1
            val innerAad = buildKeyAad(existingVmkEntry.keyId, CryptoConstants.KEY_TYPE_VAULT_MASTER, newVmkVersion)
            val innerEnvelope = aesGcmCipher.encrypt(vaultKek, rawVmk, innerAad)
            val outerAad = buildKeyAad(existingVmkEntry.keyId, newArkId, newVmkVersion)
            val outerEnvelope = aesGcmCipher.encrypt(newRawArk, innerEnvelope.toBytes(), outerAad)

            keyRegistryDao.upsert(
                existingVmkEntry.copy(
                    wrappedKey = outerEnvelope.toBytes(),
                    wrappingKeyId = newArkId,
                    keyVersion = newVmkVersion
                )
            )
            newArkEntity
        } finally {
            MemoryCleaner.wipe(rawVmk, newRawArk)
        }
    }

    fun generateAndWrapDek(
        vaultMasterKey: ByteArray,
        itemId: String,
        itemType: String,
        encryptionVersion: Int = CryptoConstants.ENCRYPTION_VERSION_V1
    ): WrappedDek {
        val dek = aesGcmCipher.generateRandomKey256()
        val aad = buildDekAad(itemId, itemType, encryptionVersion)
        val envelope = aesGcmCipher.encrypt(vaultMasterKey, dek, aad)
        return WrappedDek(
            plaintextDek = dek,
            wrappedDekBytes = envelope.toBytes(),
            primaryNonce = envelope.nonce.copyOf(),
            encryptionVersion = encryptionVersion
        )
    }

    fun rewrapDek(
        vaultMasterKey: ByteArray,
        plaintextDek: ByteArray,
        itemId: String,
        itemType: String,
        encryptionVersion: Int = CryptoConstants.ENCRYPTION_VERSION_V1
    ): Pair<ByteArray, ByteArray> {
        val aad = buildDekAad(itemId, itemType, encryptionVersion)
        val envelope = aesGcmCipher.encrypt(vaultMasterKey, plaintextDek, aad)
        return envelope.toBytes() to envelope.nonce.copyOf()
    }

    fun unwrapDek(
        vaultMasterKey: ByteArray,
        wrappedDekBytes: ByteArray,
        itemId: String,
        itemType: String,
        encryptionVersion: Int
    ): ByteArray {
        val envelope = VeilEncryptedEnvelope.fromBytes(wrappedDekBytes)
        val aad = buildDekAad(itemId, itemType, encryptionVersion)
        return aesGcmCipher.decrypt(vaultMasterKey, envelope, aad)
    }

    fun getRootHardwareBacking(): KeyHardwareBacking {
        return rootKeyStore.getHardwareBacking(CryptoConstants.KEYSTORE_ROOT_ALIAS)
    }

    /**
     * Cryptographic erasure: destroys AndroidKeyStore root aliases and deletes key registry rows.
     */
    suspend fun destroyAllKeys() {
        rootKeyStore.deleteKey(CryptoConstants.KEYSTORE_ROOT_ALIAS)
        rootKeyStore.deleteKey(CryptoConstants.KEYSTORE_DB_ALIAS)
        keyRegistryDao.deleteAll()
    }

    private suspend fun unwrapApplicationRootKey(): ByteArray {
        val arkEntry = ensureApplicationRootKey()
        return unwrapApplicationRootKey(arkEntry)
    }

    private fun unwrapApplicationRootKey(arkEntry: KeyRegistryEntity): ByteArray {
        val envelope = VeilEncryptedEnvelope.fromBytes(arkEntry.wrappedKey)
        val aad = buildKeyAad(arkEntry.keyId, arkEntry.keyType, arkEntry.keyVersion)
        return rootKeyStore.unwrap(
            alias = CryptoConstants.KEYSTORE_ROOT_ALIAS,
            envelope = envelope,
            associatedData = aad
        )
    }

    private fun buildKeyAad(keyId: String, bindingId: String, keyVersion: Int): ByteArray =
        "veil:key:$keyId|$bindingId|v$keyVersion".toByteArray(StandardCharsets.UTF_8)

    private fun buildDekAad(itemId: String, itemType: String, version: Int): ByteArray =
        "veil:dek:$itemId|$itemType|v$version".toByteArray(StandardCharsets.UTF_8)
}
