package com.veil.vault.feature.vault

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.veil.vault.core.authentication.AuthManager
import com.veil.vault.core.authentication.AuthResult
import com.veil.vault.core.crypto.MemoryCleaner
import com.veil.vault.core.security.SystemDialogInFlightGuard
import com.veil.vault.core.session.SessionManager
import com.veil.vault.core.session.VaultLockedException
import com.veil.vault.core.session.VaultSessionState
import com.veil.vault.core.session.VeilAppStateController
import com.veil.vault.domain.model.VaultNoteDetail
import com.veil.vault.domain.model.VaultNoteSummary
import com.veil.vault.domain.model.VaultPhotoSummary
import com.veil.vault.domain.repository.VaultRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import javax.inject.Inject

data class VaultUiState(
    val isUnlocked: Boolean = false,
    val isBusy: Boolean = false,
    val errorMessage: String? = null,
    val throttleSecondsRemaining: Long = 0L,
    val notes: List<VaultNoteSummary> = emptyList(),
    val activeNote: VaultNoteDetail? = null,
    val photos: List<VaultPhotoSummary> = emptyList(),
    val viewingPhotoLabel: String? = null,
    val viewingPhotoBitmap: Bitmap? = null
)

@HiltViewModel
class VaultViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val authManager: AuthManager,
    private val sessionManager: SessionManager,
    private val appStateController: VeilAppStateController,
    private val vaultRepository: VaultRepository,
    private val systemDialogGuard: SystemDialogInFlightGuard
) : ViewModel() {

    val vaultSessionState: StateFlow<VaultSessionState> = sessionManager.vaultSessionState
        .stateIn(viewModelScope, SharingStarted.Eagerly, VaultSessionState.Locked)

    val noteCount: StateFlow<Int> = vaultRepository.observeNoteCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val photoCount: StateFlow<Int> = vaultRepository.observePhotoCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    private val _uiState = MutableStateFlow(VaultUiState())
    val uiState: StateFlow<VaultUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            sessionManager.vaultSessionState.collect { state ->
                when (state) {
                    VaultSessionState.Locked -> clearAllDecryptedMemory()
                    is VaultSessionState.Unlocked -> {
                        _uiState.value = _uiState.value.copy(isUnlocked = true, errorMessage = null)
                    }
                }
            }
        }
    }

    fun unlockVault(password: CharArray) {
        if (password.isEmpty()) {
            _uiState.value = _uiState.value.copy(errorMessage = "Enter Vault password.")
            return
        }
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isBusy = true, errorMessage = null)
            when (val result = authManager.unlockVault(password)) {
                is AuthResult.VaultUnlocked -> {
                    appStateController.onVaultUnlocked(result.capability)
                    _uiState.value = _uiState.value.copy(
                        isUnlocked = true,
                        isBusy = false,
                        throttleSecondsRemaining = 0L,
                        errorMessage = null
                    )
                    refreshVaultData()
                }
                AuthResult.InvalidCredentials -> {
                    _uiState.value = _uiState.value.copy(
                        isUnlocked = false,
                        isBusy = false,
                        errorMessage = "Authentication failed."
                    )
                }
                is AuthResult.Throttled -> {
                    _uiState.value = _uiState.value.copy(
                        isUnlocked = false,
                        isBusy = false,
                        throttleSecondsRemaining = result.remainingSeconds,
                        errorMessage = "Vault locked out. Try again in ${result.remainingSeconds}s."
                    )
                    startThrottleCountdown(result.remainingSeconds)
                }
                AuthResult.WipeInProgress -> {
                    clearAllDecryptedMemory()
                }
                is AuthResult.LaunchAuthenticated -> Unit
            }
        }
    }

    fun lockVault() {
        clearAllDecryptedMemory()
        appStateController.onVaultLocked("user_locked_vault")
    }

    fun refreshVaultData() {
        viewModelScope.launch {
            try {
                val cap = sessionManager.requireActiveVaultCapability()
                val notes = vaultRepository.listNotes(cap)
                val photos = vaultRepository.listPhotos(cap)
                _uiState.value = _uiState.value.copy(notes = notes, photos = photos, errorMessage = null)
            } catch (_: VaultLockedException) {
                clearAllDecryptedMemory()
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(errorMessage = "Failed to decrypt vault index.")
            }
        }
    }

    fun openNote(itemId: String) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isBusy = true, errorMessage = null)
            try {
                val cap = sessionManager.requireActiveVaultCapability()
                val note = vaultRepository.readNote(cap, itemId)
                _uiState.value = _uiState.value.copy(isBusy = false, activeNote = note)
            } catch (_: VaultLockedException) {
                clearAllDecryptedMemory()
            } catch (_: Exception) {
                _uiState.value = _uiState.value.copy(isBusy = false, errorMessage = "Unable to decrypt note.")
            }
        }
    }

    fun saveNote(itemId: String?, title: String, content: String) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isBusy = true, errorMessage = null)
            try {
                val cap = sessionManager.requireActiveVaultCapability()
                if (itemId == null) {
                    vaultRepository.createNote(cap, title, content)
                } else {
                    vaultRepository.updateNote(cap, itemId, title, content)
                }
                val notes = vaultRepository.listNotes(cap)
                _uiState.value = _uiState.value.copy(
                    isBusy = false,
                    notes = notes,
                    activeNote = null
                )
            } catch (_: VaultLockedException) {
                clearAllDecryptedMemory()
            } catch (_: Exception) {
                _uiState.value = _uiState.value.copy(isBusy = false, errorMessage = "Failed to encrypt and save note.")
            }
        }
    }

    fun closeNoteEditor() {
        _uiState.value = _uiState.value.copy(activeNote = null)
    }

    fun deleteNote(itemId: String) {
        viewModelScope.launch {
            try {
                val cap = sessionManager.requireActiveVaultCapability()
                vaultRepository.deleteNote(cap, itemId)
                val notes = vaultRepository.listNotes(cap)
                _uiState.value = _uiState.value.copy(
                    notes = notes,
                    activeNote = if (_uiState.value.activeNote?.itemId == itemId) null else _uiState.value.activeNote
                )
            } catch (_: VaultLockedException) {
                clearAllDecryptedMemory()
            } catch (_: Exception) {
                _uiState.value = _uiState.value.copy(errorMessage = "Failed to delete note.")
            }
        }
    }

    fun onLaunchingPicker() {
        systemDialogGuard.markSystemDialogLaunched()
    }

    fun onPickerReturned() {
        systemDialogGuard.clear()
    }

    fun importPhotoFromUri(uri: Uri) {
        systemDialogGuard.clear()
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isBusy = true, errorMessage = null)
            try {
                val cap = sessionManager.requireActiveVaultCapability()
                val (label, mimeType, bytes) = readUriBytesBounded(uri)
                try {
                    vaultRepository.importPhoto(cap, label, mimeType, bytes)
                } finally {
                    MemoryCleaner.wipe(bytes)
                }
                val photos = vaultRepository.listPhotos(cap)
                _uiState.value = _uiState.value.copy(isBusy = false, photos = photos)
            } catch (_: VaultLockedException) {
                clearAllDecryptedMemory()
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isBusy = false,
                    errorMessage = e.message ?: "Failed to import and encrypt photo."
                )
            }
        }
    }

    fun viewPhoto(itemId: String) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isBusy = true, errorMessage = null)
            try {
                val cap = sessionManager.requireActiveVaultCapability()
                val content = vaultRepository.readPhoto(cap, itemId)
                val bitmap = withContext(Dispatchers.Default) {
                    try {
                        decodeSampledBitmap(content.imageBytes, maxDimension = 1920)
                    } finally {
                        MemoryCleaner.wipe(content.imageBytes)
                    }
                }
                if (bitmap == null) {
                    _uiState.value = _uiState.value.copy(
                        isBusy = false,
                        errorMessage = "Decrypted bytes are not a valid image."
                    )
                } else {
                    _uiState.value = _uiState.value.copy(
                        isBusy = false,
                        viewingPhotoLabel = content.displayLabel,
                        viewingPhotoBitmap = bitmap
                    )
                }
            } catch (_: VaultLockedException) {
                clearAllDecryptedMemory()
            } catch (_: Exception) {
                _uiState.value = _uiState.value.copy(
                    isBusy = false,
                    errorMessage = "Failed to decrypt photo."
                )
            }
        }
    }

    fun closePhotoViewer() {
        _uiState.value = _uiState.value.copy(viewingPhotoLabel = null, viewingPhotoBitmap = null)
    }

    fun deletePhoto(itemId: String) {
        viewModelScope.launch {
            try {
                val cap = sessionManager.requireActiveVaultCapability()
                vaultRepository.deletePhoto(cap, itemId)
                val photos = vaultRepository.listPhotos(cap)
                _uiState.value = _uiState.value.copy(photos = photos)
            } catch (_: VaultLockedException) {
                clearAllDecryptedMemory()
            } catch (_: Exception) {
                _uiState.value = _uiState.value.copy(errorMessage = "Failed to delete photo.")
            }
        }
    }

    fun clearError() {
        _uiState.value = _uiState.value.copy(errorMessage = null)
    }

    private suspend fun readUriBytesBounded(uri: Uri): Triple<String, String, ByteArray> =
        withContext(Dispatchers.IO) {
            val resolver = appContext.contentResolver
            val mimeType = resolver.getType(uri) ?: "image/jpeg"
            var label = "Private Photo"
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        label = cursor.getString(idx)?.take(48) ?: label
                    }
                }
            }
            val input = resolver.openInputStream(uri)
                ?: throw IllegalStateException("Cannot open selected photo stream.")
            val baos = ByteArrayOutputStream()
            input.use { stream ->
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = stream.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_PHOTO_IMPORT_BYTES) {
                        throw IllegalArgumentException("Photo exceeds 20 MiB import limit.")
                    }
                    baos.write(buffer, 0, read)
                }
            }
            Triple(label, mimeType, baos.toByteArray())
        }

    private fun decodeSampledBitmap(bytes: ByteArray, maxDimension: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sampleSize = 1
        while (bounds.outWidth / sampleSize > maxDimension || bounds.outHeight / sampleSize > maxDimension) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun clearAllDecryptedMemory() {
        _uiState.value = VaultUiState(isUnlocked = false)
    }

    private fun startThrottleCountdown(initialSeconds: Long) {
        viewModelScope.launch {
            var remaining = initialSeconds
            while (remaining > 0L) {
                delay(1000L)
                remaining -= 1L
                _uiState.value = _uiState.value.copy(
                    throttleSecondsRemaining = remaining,
                    errorMessage = if (remaining > 0L) "Vault locked out. Try again in ${remaining}s." else null
                )
            }
        }
    }

    override fun onCleared() {
        clearAllDecryptedMemory()
        super.onCleared()
    }

    companion object {
        private const val MAX_PHOTO_IMPORT_BYTES = 20 * 1024 * 1024
    }
}
