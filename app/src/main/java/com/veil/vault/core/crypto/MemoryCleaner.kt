package com.veil.vault.core.crypto

import java.util.Arrays

/**
 * Best-effort memory zeroization helpers for sensitive buffers.
 *
 * Security limitation: On the JVM / Android ART, garbage-collector heap compaction
 * may retain historical copies of moved byte/char arrays in native heap until reclaimed
 * or overwritten, and immutable [String] instances cannot be zeroized reliably.
 * All secret-handling code therefore keeps secrets in mutable [ByteArray] / [CharArray]
 * buffers and invokes these helpers inside `finally` blocks to minimize exposure windows.
 */
object MemoryCleaner {

    fun wipe(vararg buffers: ByteArray?) {
        for (buffer in buffers) {
            if (buffer != null) {
                Arrays.fill(buffer, 0.toByte())
            }
        }
    }

    fun wipeChars(vararg buffers: CharArray?) {
        for (buffer in buffers) {
            if (buffer != null) {
                Arrays.fill(buffer, '\u0000')
            }
        }
    }

    inline fun <R> useSecretBytes(secret: ByteArray, block: (ByteArray) -> R): R {
        return try {
            block(secret)
        } finally {
            wipe(secret)
        }
    }

    inline fun <R> useSecretChars(secret: CharArray, block: (CharArray) -> R): R {
        return try {
            block(secret)
        } finally {
            wipeChars(secret)
        }
    }
}
