package com.veil.vault.core.database

import android.content.Context
import com.veil.vault.core.crypto.AesGcmCipher
import com.veil.vault.core.crypto.CryptoConstants
import com.veil.vault.core.crypto.MemoryCleaner
import com.veil.vault.core.crypto.RootKeyStore
import com.veil.vault.core.crypto.VeilEncryptedEnvelope
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Generates, wraps (via AndroidKeyStore), and unwraps the random 256-bit SQLCipher
 * database passphrase. No hardcoded passphrase or plaintext key is ever persisted.
 */
@Singleton
class DatabasePassphraseProvider @Inject constructor(
    @ApplicationContext private val context: Context,
    private val rootKeyStore: RootKeyStore,
    private val aesGcmCipher: AesGcmCipher
) {
    private val keyDir: File
        get() = File(context.filesDir, KEY_DIR_NAME)

    private val wrappedKeyFile: File
        get() = File(keyDir, WRAPPED_DB_KEY_FILE)

    @Synchronized
    fun obtainPassphraseBytes(): ByteArray {
        val rawKey = if (wrappedKeyFile.exists()) {
            val envelope = VeilEncryptedEnvelope.fromBytes(wrappedKeyFile.readBytes())
            rootKeyStore.unwrap(
                alias = CryptoConstants.KEYSTORE_DB_ALIAS,
                envelope = envelope,
                associatedData = AAD_DB_KEY
            )
        } else {
            val generated = aesGcmCipher.generateRandomKey256()
            try {
                rootKeyStore.ensureKey(CryptoConstants.KEYSTORE_DB_ALIAS)
                val envelope = rootKeyStore.wrap(
                    alias = CryptoConstants.KEYSTORE_DB_ALIAS,
                    plaintextKey = generated,
                    associatedData = AAD_DB_KEY
                )
                persistWrappedKeyAtomically(envelope.toBytes())
                generated.copyOf()
            } finally {
                MemoryCleaner.wipe(generated)
            }
        }

        return try {
            // Encode 256-bit key to hex bytes for SQLCipher SupportOpenHelperFactory
            val hexChars = CharArray(rawKey.size * 2)
            val digits = "0123456789abcdef"
            for (i in rawKey.indices) {
                val v = rawKey[i].toInt() and 0xFF
                hexChars[i * 2] = digits[v ushr 4]
                hexChars[i * 2 + 1] = digits[v and 0x0F]
            }
            val result = String(hexChars).toByteArray(StandardCharsets.UTF_8)
            MemoryCleaner.wipeChars(hexChars)
            result
        } finally {
            MemoryCleaner.wipe(rawKey)
        }
    }

    @Synchronized
    fun destroyDbKeyMaterial() {
        if (wrappedKeyFile.exists()) {
            wrappedKeyFile.delete()
        }
        if (keyDir.exists()) {
            keyDir.deleteRecursively()
        }
        rootKeyStore.deleteKey(CryptoConstants.KEYSTORE_DB_ALIAS)
    }

    private fun persistWrappedKeyAtomically(bytes: ByteArray) {
        if (!keyDir.exists()) {
            keyDir.mkdirs()
        }
        val tmpFile = File(keyDir, "$WRAPPED_DB_KEY_FILE.tmp")
        FileOutputStream(tmpFile).use { fos ->
            fos.write(bytes)
            fos.fd.sync()
        }
        if (wrappedKeyFile.exists()) {
            wrappedKeyFile.delete()
        }
        if (!tmpFile.renameTo(wrappedKeyFile)) {
            tmpFile.copyTo(wrappedKeyFile, overwrite = true)
            tmpFile.delete()
        }
    }

    companion object {
        private const val KEY_DIR_NAME = "veil_keystore"
        private const val WRAPPED_DB_KEY_FILE = "db_key.bin"
        private val AAD_DB_KEY = "veil:sqlcipher-db-key:v1".toByteArray(StandardCharsets.UTF_8)
    }
}
