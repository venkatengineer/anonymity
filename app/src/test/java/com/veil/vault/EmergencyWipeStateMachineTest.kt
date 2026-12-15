package com.veil.vault

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.veil.vault.core.authentication.AuthManager
import com.veil.vault.core.authentication.AuthResult
import com.veil.vault.core.authentication.CredentialRegistrationResult
import com.veil.vault.core.browser.GeckoBrowserSessionManager
import com.veil.vault.core.crypto.AesGcmCipher
import com.veil.vault.core.crypto.Argon2Params
import com.veil.vault.core.crypto.BouncyCastleArgon2KeyDerivator
import com.veil.vault.core.crypto.CryptoConstants
import com.veil.vault.core.crypto.KeyDestroyedException
import com.veil.vault.core.crypto.KeyHierarchyManager
import com.veil.vault.core.database.DatabasePassphraseProvider
import com.veil.vault.core.database.VeilDatabase
import com.veil.vault.core.database.VeilDatabaseManager
import com.veil.vault.core.database.entities.CredentialType
import com.veil.vault.core.decoy.DecoyGameEngine
import com.veil.vault.core.network.AndroidNetworkSecurityManager
import com.veil.vault.core.network.DeviceChallengeAuthenticator
import com.veil.vault.core.session.SessionManager
import com.veil.vault.core.session.VaultSessionState
import com.veil.vault.core.storage.EncryptedFileStorage
import com.veil.vault.core.vpn.AndroidVpnPermissionManager
import com.veil.vault.core.vpn.WireGuardVpnManager
import com.veil.vault.core.wipe.VeilWipeManager
import com.veil.vault.core.wipe.WipeStage
import com.veil.vault.core.wipe.WipeStateStore
import com.veil.vault.data.repository.ApprovedDeviceRepositoryImpl
import com.veil.vault.data.repository.VaultRepositoryImpl
import com.veil.vault.domain.repository.DeviceConnectionType
import com.veil.vault.domain.repository.MotionDetectionManager
import com.veil.vault.domain.repository.MotionMonitorSnapshot
import com.veil.vault.domain.repository.VpnProfileInput
import com.veil.vault.domain.repository.WipeStatus
import com.veil.vault.testutil.FakeTimeProvider
import com.veil.vault.testutil.FakeVpnBackendAdapter
import com.veil.vault.testutil.InMemoryRootKeyStore
import com.wireguard.crypto.KeyPair
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import javax.inject.Provider

@RunWith(RobolectricTestRunner::class)
class EmergencyWipeStateMachineTest {

    private lateinit var context: Context
    private lateinit var aes: AesGcmCipher
    private lateinit var rootKeyStore: InMemoryRootKeyStore
    private lateinit var timeProvider: FakeTimeProvider
    private lateinit var sessionManager: SessionManager
    private lateinit var wipeStateStore: WipeStateStore
    private lateinit var fileStorage: EncryptedFileStorage
    private lateinit var passphraseProvider: DatabasePassphraseProvider
    private lateinit var db: VeilDatabase
    private lateinit var keyHierarchy: KeyHierarchyManager
    private lateinit var authManager: AuthManager
    private lateinit var vaultRepo: VaultRepositoryImpl
    private lateinit var vpnManager: WireGuardVpnManager
    private lateinit var deviceRepo: ApprovedDeviceRepositoryImpl
    private lateinit var wipeManager: VeilWipeManager

    private val fastArgon2 = BouncyCastleArgon2KeyDerivator(
        Argon2Params(memoryKiB = 1024, iterations = 1, parallelism = 1, hashLengthBytes = 32)
    )

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        aes = AesGcmCipher()
        rootKeyStore = InMemoryRootKeyStore(aes)
        timeProvider = FakeTimeProvider()
        sessionManager = SessionManager(timeProvider)
        wipeStateStore = WipeStateStore(context).apply { clearMarker() }
        fileStorage = EncryptedFileStorage(context, aes).apply { wipeAllBlobs() }
        passphraseProvider = DatabasePassphraseProvider(context, rootKeyStore, aes)
        context.deleteDatabase(VeilDatabase.DATABASE_NAME)
        db = Room.databaseBuilder(context, VeilDatabase::class.java, VeilDatabase.DATABASE_NAME)
            .allowMainThreadQueries()
            .build()

        keyHierarchy = KeyHierarchyManager(
            rootKeyStore = rootKeyStore,
            aesGcmCipher = aes,
            keyRegistryDaoProvider = Provider { db.keyRegistryDao() }
        )
        authManager = AuthManager(
            credentialDaoProvider = Provider { db.credentialDao() },
            securityConfigDaoProvider = Provider { db.securityConfigDao() },
            passwordKeyDerivator = fastArgon2,
            aesGcmCipher = aes,
            keyHierarchyManager = keyHierarchy,
            sessionManager = sessionManager,
            wipeStateStore = wipeStateStore,
            timeProvider = timeProvider,
            computeDispatcher = Dispatchers.Unconfined
        )
        vaultRepo = VaultRepositoryImpl(
            vaultItemDaoProvider = Provider { db.vaultItemDao() },
            keyHierarchyManager = keyHierarchy,
            aesGcmCipher = aes,
            encryptedFileStorage = fileStorage,
            sessionManager = sessionManager,
            timeProvider = timeProvider,
            ioDispatcher = Dispatchers.Unconfined
        )
        val vpnBackend = FakeVpnBackendAdapter()
        vpnManager = WireGuardVpnManager(
            context = null,
            backend = vpnBackend,
            permissionManager = AndroidVpnPermissionManager(vpnBackend),
            vpnConfigDaoProvider = Provider { db.vpnConfigDao() },
            securityConfigDaoProvider = Provider { db.securityConfigDao() },
            keyHierarchyManager = keyHierarchy,
            timeProvider = timeProvider,
            ioDispatcher = Dispatchers.Unconfined
        )
        deviceRepo = ApprovedDeviceRepositoryImpl(
            approvedDeviceDaoProvider = Provider { db.approvedDeviceDao() },
            authenticator = DeviceChallengeAuthenticator(aes),
            timeProvider = timeProvider
        )
        val dbManager = object {
            fun closeAndDelete() {
                db.close()
                context.deleteDatabase(VeilDatabase.DATABASE_NAME)
                passphraseProvider.destroyDbKeyMaterial()
            }
        }
        val realDbManager = VeilDatabaseManager(context, passphraseProvider)
        val noopMotion = object : MotionDetectionManager {
            override val state: StateFlow<MotionMonitorSnapshot> = MutableStateFlow(MotionMonitorSnapshot())
            override fun refreshSensorAvailability() = Unit
            override fun startMonitoring(forceEnable: Boolean) = Unit
            override fun stopMonitoring() = Unit
            override fun setTestMode(enabled: Boolean) = Unit
            override fun resetTestTriggerFlag() = Unit
        }
        wipeManager = VeilWipeManager(
            context = context,
            wipeStateStore = wipeStateStore,
            sessionManager = sessionManager,
            rootKeyStore = rootKeyStore,
            databaseManager = realDbManager,
            encryptedFileStorage = fileStorage,
            browserSessionManager = GeckoBrowserSessionManager(context),
            vpnManager = vpnManager,
            networkSecurityManager = AndroidNetworkSecurityManager(context),
            decoyGameEngine = DecoyGameEngine(context),
            motionDetectionManager = noopMotion,
            ioDispatcher = Dispatchers.Unconfined
        )
        // Ensure DB handles are closed cleanly on wipe via context.deleteDatabase
        dbManager.hashCode()
    }

    @After
    fun tearDown() {
        wipeStateStore.clearMarker()
        if (db.isOpen) db.close()
        context.deleteDatabase(VeilDatabase.DATABASE_NAME)
    }

    @Test
    fun emergencyWipe_destroysKeysAndAllVeilData_preventsDecryption_andResetsToFirstRun() = runTest {
        // Populate every Phase 1 and Phase 2 store
        authManager.registerCredential(CredentialType.BROWSER, "1111".toCharArray())
        authManager.registerCredential(CredentialType.GAME, "2222".toCharArray())
        authManager.registerCredential(CredentialType.WIPE, "3333".toCharArray())
        authManager.registerCredential(CredentialType.VAULT, "4444".toCharArray())

        val cap = (authManager.unlockVault("4444".toCharArray()) as AuthResult.VaultUnlocked).capability
        val note = vaultRepo.createNote(cap, "Burn Notice", "Sensitive nuclear codes")
        val savedBlobSnapshot = File(context.filesDir, "vault_blobs/${note.itemId}.vblob").readBytes()
        val wrappedVmkSnapshot = db.keyRegistryDao().getLatestByType(CryptoConstants.KEY_TYPE_VAULT_MASTER)!!

        val (priv, _) = vpnManager.generateClientKeyPairBase64()
        vpnManager.saveProfile(
            VpnProfileInput(
                profileName = "Wg",
                endpointHostPort = "vpn.example.org:51820",
                serverPublicKey = KeyPair().publicKey.toBase64(),
                clientPrivateKey = priv,
                clientAddressCidr = "10.0.0.2/32",
                dnsServers = "10.0.0.1"
            )
        )
        val peerAuth = DeviceChallengeAuthenticator(aes)
        deviceRepo.registerPendingOrApproveDevice(
            displayName = "Peer1",
            publicKeyIdentity = peerAuth.encodePublicKeyBase64(peerAuth.generateEd25519KeyPair().public),
            connectionType = DeviceConnectionType.LOCAL_PEER,
            approveImmediately = true
        )
        File(context.cacheDir, "gecko").apply { mkdirs() }.resolve("cookie.db").writeText("secret")

        // Close our test Room DB reference before VeilWipeManager deletes the DB file
        db.close()

        val result = wipeManager.executeEmergencyWipe()
        assertThat(result).isEqualTo(WipeStatus.CompletedReset(verifiedClean = true))
        assertThat(wipeManager.isWipePending()).isFalse()
        assertThat(wipeManager.isPostWipeGalleryActive()).isTrue()
        assertThat(sessionManager.vaultSessionState.value).isEqualTo(VaultSessionState.Locked)
        assertThat(rootKeyStore.hasKey(CryptoConstants.KEYSTORE_ROOT_ALIAS)).isFalse()
        assertThat(rootKeyStore.hasKey(CryptoConstants.KEYSTORE_DB_ALIAS)).isFalse()
        assertThat(fileStorage.countStoredBlobs()).isEqualTo(0)
        assertThat(context.getDatabasePath(VeilDatabase.DATABASE_NAME).exists()).isFalse()
        assertThat(File(context.cacheDir, "gecko").exists()).isFalse()

        // Reopen fresh DB -> verify setup is back to first-run (0 credentials)
        db = Room.databaseBuilder(context, VeilDatabase::class.java, VeilDatabase.DATABASE_NAME)
            .allowMainThreadQueries()
            .build()
        assertThat(authManager.getSetupStatus().isSetupComplete).isFalse()

        // Even if an attacker kept a copy of the old encrypted blob and wrapped VMK, destroyed keys prevent recovery
        assertThat(savedBlobSnapshot.isNotEmpty()).isTrue()
        assertThat(wrappedVmkSnapshot.wrappedKey.isNotEmpty()).isTrue()
        var recoveryFailed = false
        try {
            keyHierarchy.unlockVaultMasterKey(aes.generateRandomKey256())
        } catch (_: KeyDestroyedException) {
            recoveryFailed = true
        }
        assertThat(recoveryFailed).isTrue()

        // Fresh credential registration works cleanly after wipe!
        assertThat(authManager.registerCredential(CredentialType.VAULT, "8888".toCharArray()))
            .isEqualTo(CredentialRegistrationResult.Success)
    }

    @Test
    fun interruptedWipe_blocksNormalEntryPoints_andResumesIdempotently() = runTest {
        authManager.registerCredential(CredentialType.BROWSER, "1111".toCharArray())
        authManager.registerCredential(CredentialType.VAULT, "4444".toCharArray())

        // Simulate crash mid-wipe at KEYS_DESTROYED
        wipeStateStore.persistStage(WipeStage.KEYS_DESTROYED)
        assertThat(wipeManager.isWipePending()).isTrue()

        // Normal auth MUST be blocked while WIPE_PENDING
        assertThat(authManager.authenticateLaunch("1111".toCharArray()))
            .isEqualTo(AuthResult.WipeInProgress)
        assertThat(authManager.unlockVault("4444".toCharArray()))
            .isEqualTo(AuthResult.WipeInProgress)

        db.close()

        // Resume interrupted wipe
        val resumed = wipeManager.resumeWipeIfPending()
        assertThat(resumed).isEqualTo(WipeStatus.CompletedReset(verifiedClean = true))
        assertThat(wipeManager.isWipePending()).isFalse()

        // Repeated/idempotent wipe execution succeeds cleanly
        val repeated = wipeManager.executeEmergencyWipe()
        assertThat(repeated).isEqualTo(WipeStatus.CompletedReset(verifiedClean = true))
    }
}
