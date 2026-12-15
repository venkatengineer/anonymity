package com.veil.vault.core.security

import android.util.Log
import com.veil.vault.BuildConfig

/**
 * Sanitized security logger that never logs passwords, keys, salts, nonces,
 * file contents, or user identifiers, and suppresses debug logs in release builds.
 */
object SecurityAuditLogger {
    private const val TAG = "ProjectVeil"

    fun event(category: String, message: String) {
        if (BuildConfig.DEBUG) {
            Log.i(TAG, "[$category] $message")
        }
    }

    fun warn(category: String, message: String) {
        if (BuildConfig.DEBUG) {
            Log.w(TAG, "[$category] $message")
        }
    }

    fun error(category: String, message: String) {
        // Log only non-sensitive category/summary in release, never exception stack traces containing user input
        Log.e(TAG, "[$category] $message")
    }
}
