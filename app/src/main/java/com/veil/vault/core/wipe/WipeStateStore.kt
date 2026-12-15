package com.veil.vault.core.wipe

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Singleton

enum class WipeStage {
    IDLE,
    WIPE_PENDING,
    SESSIONS_INVALIDATED,
    KEYS_DESTROYED,
    VAULT_FILES_DELETED,
    BROWSER_GAME_DELETED,
    VPN_DEVICE_DELETED,
    DATABASES_DELETED,
    TEMP_FILES_DELETED,
    VERIFIED_COMPLETE,
    POST_WIPE_GALLERY
}

/**
 * Durable out-of-database marker store for emergency wipe progress and verified
 * post-wipe gallery state.
 *
 * Stored outside Room/SQLCipher so that deleting the encrypted database and
 * destroying Keystore aliases mid-wipe never loses the WIPE_PENDING guard.
 * Contains zero sensitive data.
 */
@Singleton
class WipeStateStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val stateDir: File
        get() = File(context.filesDir, STATE_DIR_NAME)

    private val markerFile: File
        get() = File(stateDir, MARKER_FILE_NAME)

    @Synchronized
    fun isWipePending(): Boolean {
        val stage = currentStage()
        return stage != WipeStage.IDLE &&
            stage != WipeStage.VERIFIED_COMPLETE &&
            stage != WipeStage.POST_WIPE_GALLERY
    }

    @Synchronized
    fun isPostWipeGalleryActive(): Boolean {
        return currentStage() == WipeStage.POST_WIPE_GALLERY
    }

    @Synchronized
    fun currentStage(): WipeStage {
        if (!markerFile.exists()) return WipeStage.IDLE
        return try {
            val text = markerFile.readText(StandardCharsets.UTF_8).trim()
            val stageName = text.substringBefore("|")
            WipeStage.entries.firstOrNull { it.name == stageName } ?: WipeStage.WIPE_PENDING
        } catch (_: Exception) {
            // Fail closed: if marker exists but is unreadable, treat wipe as pending
            WipeStage.WIPE_PENDING
        }
    }

    @Synchronized
    fun persistStage(stage: WipeStage) {
        if (stage == WipeStage.IDLE) {
            clearMarker()
            return
        }
        if (!stateDir.exists()) {
            stateDir.mkdirs()
        }
        val payload = "${stage.name}|${System.currentTimeMillis()}".toByteArray(StandardCharsets.UTF_8)
        val tmpFile = File(stateDir, "$MARKER_FILE_NAME.tmp")
        FileOutputStream(tmpFile).use { fos ->
            fos.write(payload)
            fos.fd.sync()
        }
        if (markerFile.exists()) {
            markerFile.delete()
        }
        if (!tmpFile.renameTo(markerFile)) {
            tmpFile.copyTo(markerFile, overwrite = true)
            tmpFile.delete()
        }
    }

    @Synchronized
    fun clearMarker() {
        if (markerFile.exists()) {
            markerFile.delete()
        }
        if (stateDir.exists()) {
            stateDir.deleteRecursively()
        }
    }

    companion object {
        private const val STATE_DIR_NAME = "veil_wipe_state"
        private const val MARKER_FILE_NAME = "wipe_state.marker"
    }
}
