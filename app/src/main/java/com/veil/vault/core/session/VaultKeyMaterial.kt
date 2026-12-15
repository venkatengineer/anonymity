package com.veil.vault.core.session

import com.veil.vault.core.crypto.KeyDestroyedException
import com.veil.vault.core.crypto.MemoryCleaner
import java.util.concurrent.atomic.AtomicBoolean

/**
 * In-memory holder for the unwrapped Vault Master Key (VMK).
 * Exists ONLY while the vault is unlocked and is explicitly wiped on lock or timeout.
 */
class VaultKeyMaterial(rawKey: ByteArray) {
    private val keyBytes: ByteArray = rawKey.copyOf()
    private val destroyed = AtomicBoolean(false)

    val isDestroyed: Boolean
        get() = destroyed.get()

    fun <R> withKey(block: (ByteArray) -> R): R {
        if (destroyed.get()) {
            throw KeyDestroyedException("Vault key material has been locked and wiped.")
        }
        val copy = keyBytes.copyOf()
        return try {
            if (destroyed.get()) {
                throw KeyDestroyedException("Vault key material was locked concurrently.")
            }
            block(copy)
        } finally {
            MemoryCleaner.wipe(copy)
        }
    }

    fun destroy() {
        if (destroyed.compareAndSet(false, true)) {
            MemoryCleaner.wipe(keyBytes)
        }
    }
}
