package com.veil.vault.core.wipe

import android.content.Context
import com.veil.vault.core.browser.GeckoBrowserSessionManager
import com.veil.vault.core.crypto.CryptoConstants
import com.veil.vault.core.crypto.RootKeyStore
import com.veil.vault.core.database.VeilDatabase
import com.veil.vault.core.database.VeilDatabaseManager
import com.veil.vault.core.decoy.DecoyGameEngine
import com.veil.vault.core.network.AndroidNetworkSecurityManager
import com.veil.vault.core.network.discovery.BluetoothIntelligenceEngine
import com.veil.vault.core.network.discovery.WifiIntelligenceEngine
import com.veil.vault.core.network.monitoring.SecurityEventEngine
import com.veil.vault.core.security.SecurityAuditLogger
import com.veil.vault.core.session.SessionManager
import com.veil.vault.core.storage.EncryptedFileStorage
import com.veil.vault.domain.repository.MotionDetectionManager
import com.veil.vault.domain.repository.VpnManager
import com.veil.vault.domain.repository.WipeManager
import com.veil.vault.domain.repository.WipeStatus
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Durable, idempotent Emergency Application-Data Wipe state machine.
 *
 * Performs cryptographic erasure (destroying AndroidKeyStore root keys, Vault Master Key,
 * and SQLCipher database key material) alongside complete deletion of all VEIL-owned
 * files, databases, browser storage, game data, VPN configurations, and preferences.
 */
@Singleton
class VeilWipeManager(
    private val context: Context,
    private val wipeStateStore: WipeStateStore,
    private val sessionManager: SessionManager,
    private val rootKeyStore: RootKeyStore,
    private val databaseManager: VeilDatabaseManager,
    private val encryptedFileStorage: EncryptedFileStorage,
    private val browserSessionManager: GeckoBrowserSessionManager,
    private val vpnManager: VpnManager,
    private val networkSecurityManager: AndroidNetworkSecurityManager,
    private val decoyGameEngine: DecoyGameEngine,
    private val motionDetectionManager: MotionDetectionManager,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val wifiIntelligenceEngine: WifiIntelligenceEngine? = null,
    private val bluetoothIntelligenceEngine: BluetoothIntelligenceEngine? = null,
    private val securityEventEngine: SecurityEventEngine? = null
) : WipeManager {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        wipeStateStore: WipeStateStore,
        sessionManager: SessionManager,
        rootKeyStore: RootKeyStore,
        databaseManager: VeilDatabaseManager,
        encryptedFileStorage: EncryptedFileStorage,
        browserSessionManager: GeckoBrowserSessionManager,
        vpnManager: VpnManager,
        networkSecurityManager: AndroidNetworkSecurityManager,
        decoyGameEngine: DecoyGameEngine,
        motionDetectionManager: MotionDetectionManager,
        wifiIntelligenceEngine: WifiIntelligenceEngine,
        bluetoothIntelligenceEngine: BluetoothIntelligenceEngine,
        securityEventEngine: SecurityEventEngine
    ) : this(
        context = context,
        wipeStateStore = wipeStateStore,
        sessionManager = sessionManager,
        rootKeyStore = rootKeyStore,
        databaseManager = databaseManager,
        encryptedFileStorage = encryptedFileStorage,
        browserSessionManager = browserSessionManager,
        vpnManager = vpnManager,
        networkSecurityManager = networkSecurityManager,
        decoyGameEngine = decoyGameEngine,
        motionDetectionManager = motionDetectionManager,
        ioDispatcher = Dispatchers.IO,
        wifiIntelligenceEngine = wifiIntelligenceEngine,
        bluetoothIntelligenceEngine = bluetoothIntelligenceEngine,
        securityEventEngine = securityEventEngine
    )

    private val wipeMutex = Mutex()
    private val _status = MutableStateFlow<WipeStatus>(
        when {
            wipeStateStore.isWipePending() -> WipeStatus.InProgress(wipeStateStore.currentStage())
            wipeStateStore.isPostWipeGalleryActive() -> WipeStatus.CompletedReset(verifiedClean = true)
            else -> WipeStatus.Idle
        }
    )
    override val status: StateFlow<WipeStatus> = _status.asStateFlow()

    override fun isWipePending(): Boolean = wipeStateStore.isWipePending()

    override fun isPostWipeGalleryActive(): Boolean = wipeStateStore.isPostWipeGalleryActive()

    override suspend fun executeEmergencyWipe(): WipeStatus = wipeMutex.withLock {
        runDurableWipeInternal()
    }

    override suspend fun resumeWipeIfPending(): WipeStatus = wipeMutex.withLock {
        if (!wipeStateStore.isWipePending()) {
            return@withLock WipeStatus.Idle
        }
        SecurityAuditLogger.warn("Wipe", "Resuming interrupted emergency wipe from stage=${wipeStateStore.currentStage()}")
        runDurableWipeInternal()
    }

    override fun acknowledgeWipeCompletion() {
        if (!wipeStateStore.isWipePending()) {
            _status.value = WipeStatus.Idle
        }
    }

    private suspend fun runDurableWipeInternal(): WipeStatus = withContext(ioDispatcher) {
        // Stage 1 & 2: Persist WIPE_PENDING marker (survives process termination & DB deletion)
        advanceStage(WipeStage.WIPE_PENDING)

        // Stage 3 & 4: Invalidate all active sessions, revoke capabilities, stop monitoring
        sessionManager.lockAllSessions("emergency_wipe")
        motionDetectionManager.stopMonitoring()
        advanceStage(WipeStage.SESSIONS_INVALIDATED)

        // Stage 5: Destroy cryptographic key hierarchy (cryptographic erasure)
        rootKeyStore.deleteKey(CryptoConstants.KEYSTORE_ROOT_ALIAS)
        rootKeyStore.deleteKey(CryptoConstants.KEYSTORE_DB_ALIAS)
        advanceStage(WipeStage.KEYS_DESTROYED)

        // Stage 6: Delete encrypted vault blobs & temp files
        encryptedFileStorage.wipeAllBlobs()
        advanceStage(WipeStage.VAULT_FILES_DELETED)

        // Stage 7: Terminate & wipe browser data and decoy game data
        try {
            browserSessionManager.terminateSessionAndClearData()
        } catch (_: Exception) {
            browserSessionManager.clearBrowserDiskArtifacts()
        }
        decoyGameEngine.wipeGameData()
        advanceStage(WipeStage.BROWSER_GAME_DELETED)

        // Stage 8: Stop VPN tunnel and remove VPN / network / device management data
        try {
            vpnManager.stopVpnForWipe()
        } catch (_: Exception) {
        }
        networkSecurityManager.wipePreferences()
        wifiIntelligenceEngine?.resetVolatileState()
        bluetoothIntelligenceEngine?.resetVolatileState()
        securityEventEngine?.clearDedupCache()
        advanceStage(WipeStage.VPN_DEVICE_DELETED)

        // Stage 9: Close and delete SQLCipher database + DB key material
        databaseManager.closeAndDeleteDatabaseFiles()
        advanceStage(WipeStage.DATABASES_DELETED)

        // Stage 10: Delete remaining app-owned preferences, caches, and temp files
        deleteAllSharedPreferences()
        clearDirectoryContents(context.cacheDir)
        clearDirectoryContents(context.codeCacheDir)
        deleteRemainingFilesDirChildren()
        advanceStage(WipeStage.TEMP_FILES_DELETED)

        // Stage 11: Verify cleanup
        val remaining = verifyCleanup()
        if (remaining.isEmpty()) {
            advanceStage(WipeStage.VERIFIED_COMPLETE)
            // Transition to persistent post-wipe neutral gallery state (zero sensitive data)
            wipeStateStore.persistStage(WipeStage.POST_WIPE_GALLERY)
            val done = WipeStatus.CompletedReset(verifiedClean = true)
            _status.value = done
            SecurityAuditLogger.event("Wipe", "Emergency application-data wipe verified complete")
            done
        } else {
            val failed = WipeStatus.FailedVerification(remaining)
            _status.value = failed
            SecurityAuditLogger.error("Wipe", "Emergency wipe verification found remaining artifacts")
            failed
        }
    }

    private fun advanceStage(stage: WipeStage) {
        wipeStateStore.persistStage(stage)
        _status.value = WipeStatus.InProgress(stage)
    }

    private fun deleteAllSharedPreferences() {
        val prefsDir = File(context.applicationInfo.dataDir, "shared_prefs")
        if (prefsDir.exists()) {
            prefsDir.listFiles()?.forEach { file ->
                file.delete()
            }
        }
    }

    private fun clearDirectoryContents(dir: File?) {
        if (dir == null || !dir.exists()) return
        dir.listFiles()?.forEach { child ->
            child.deleteRecursively()
        }
    }

    private fun deleteRemainingFilesDirChildren() {
        context.filesDir.listFiles()?.forEach { child ->
            if (child.name != WIPE_STATE_DIR_NAME) {
                child.deleteRecursively()
            }
        }
    }

    private fun verifyCleanup(): List<String> {
        val remaining = mutableListOf<String>()
        if (rootKeyStore.hasKey(CryptoConstants.KEYSTORE_ROOT_ALIAS)) {
            remaining.add("keystore_root_alias")
        }
        if (rootKeyStore.hasKey(CryptoConstants.KEYSTORE_DB_ALIAS)) {
            remaining.add("keystore_db_alias")
        }
        if (encryptedFileStorage.countStoredBlobs() > 0) {
            remaining.add("vault_blobs")
        }
        val dbFile = context.getDatabasePath(VeilDatabase.DATABASE_NAME)
        if (dbFile.exists()) {
            remaining.add("vault_database")
        }
        val extraFiles = context.filesDir.listFiles()
            ?.filter { it.name != WIPE_STATE_DIR_NAME }
            .orEmpty()
        if (extraFiles.isNotEmpty()) {
            remaining.add("files_dir_residual")
        }
        val prefsDir = File(context.applicationInfo.dataDir, "shared_prefs")
        val remainingPrefs = prefsDir.listFiles()?.filter { it.exists() }.orEmpty()
        if (remainingPrefs.isNotEmpty()) {
            remaining.add("shared_prefs_residual")
        }
        if (browserSessionManager.state.value.tabs.isNotEmpty()) {
            remaining.add("browser_active_tabs")
        }
        return remaining
    }

    companion object {
        private const val WIPE_STATE_DIR_NAME = "veil_wipe_state"
    }
}
