package com.veil.vault

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.veil.vault.core.authentication.AuthManager
import com.veil.vault.core.authentication.AuthResult
import com.veil.vault.core.browser.GeckoBrowserSessionManager
import com.veil.vault.core.crypto.AesGcmCipher
import com.veil.vault.core.crypto.Argon2Params
import com.veil.vault.core.crypto.BouncyCastleArgon2KeyDerivator
import com.veil.vault.core.crypto.KeyHierarchyManager
import com.veil.vault.core.database.VeilDatabase
import com.veil.vault.core.database.entities.CredentialType
import com.veil.vault.core.motion.AndroidMotionDetectionManager
import com.veil.vault.core.motion.VeilEmergencyLockManager
import com.veil.vault.core.security.SystemDialogInFlightGuard
import com.veil.vault.core.session.LaunchRoute
import com.veil.vault.core.session.SessionManager
import com.veil.vault.core.session.VaultSessionState
import com.veil.vault.core.session.VeilAppState
import com.veil.vault.core.session.VeilAppStateController
import com.veil.vault.core.wipe.WipeStage
import com.veil.vault.core.wipe.WipeStateStore
import com.veil.vault.data.repository.SecuritySettingsRepositoryImpl
import com.veil.vault.domain.repository.BrowserPolicy
import com.veil.vault.domain.repository.MotionSensorStatus
import com.veil.vault.testutil.FakeTimeProvider
import com.veil.vault.testutil.InMemoryRootKeyStore
import com.veil.vault.testutil.createInMemoryVeilDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import javax.inject.Provider

@RunWith(RobolectricTestRunner::class)
class VeilStateControllerAndLifecycleTest {

    private lateinit var context: Context
    private lateinit var db: VeilDatabase
    private lateinit var timeProvider: FakeTimeProvider
    private lateinit var sessionManager: SessionManager
    private lateinit var wipeStateStore: WipeStateStore
    private lateinit var stateController: VeilAppStateController
    private lateinit var authManager: AuthManager
    private lateinit var settingsRepo: SecuritySettingsRepositoryImpl

    private val fastArgon2 = BouncyCastleArgon2KeyDerivator(
        Argon2Params(memoryKiB = 1024, iterations = 1, parallelism = 1, hashLengthBytes = 32)
    )

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = createInMemoryVeilDatabase(context)
        timeProvider = FakeTimeProvider()
        sessionManager = SessionManager(timeProvider)
        wipeStateStore = WipeStateStore(context).apply { clearMarker() }
        stateController = VeilAppStateController(sessionManager, wipeStateStore)
        settingsRepo = SecuritySettingsRepositoryImpl(Provider { db.securityConfigDao() }, sessionManager)

        val aes = AesGcmCipher()
        val keyHierarchy = KeyHierarchyManager(
            rootKeyStore = InMemoryRootKeyStore(aes),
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
    }

    @After
    fun tearDown() {
        wipeStateStore.clearMarker()
        db.close()
    }

    private suspend fun setupAllFourPins() {
        authManager.registerCredential(CredentialType.BROWSER, "1111".toCharArray())
        authManager.registerCredential(CredentialType.GAME, "2222".toCharArray())
        authManager.registerCredential(CredentialType.WIPE, "3333".toCharArray())
        authManager.registerCredential(CredentialType.VAULT, "4444".toCharArray())
    }

    @Test
    fun appStartsInDecoyGameOnceConfigured_andGamePinDoesNotRePrompt() = runTest {
        setupAllFourPins()

        val initial = stateController.resolveInitialState(isSetupComplete = true)
        assertThat(initial).isEqualTo(VeilAppState.DECOY_GAME)
        assertThat(sessionManager.vaultSessionState.value).isEqualTo(VaultSessionState.Locked)

        // Triple tap -> authentication, enter GAME PIN -> immediate DECOY_GAME, Vault locked
        assertThat(stateController.onDecoyTripleTap()).isTrue()
        assertThat(stateController.appState.value).isEqualTo(VeilAppState.AUTHENTICATION)

        val res = authManager.authenticatePinEntry("2222".toCharArray()) as AuthResult.LaunchAuthenticated
        assertThat(res.route).isEqualTo(LaunchRoute.GAME)
        assertThat(stateController.onGameAuthenticated(res.token)).isTrue()
        assertThat(stateController.appState.value).isEqualTo(VeilAppState.DECOY_GAME)
        assertThat(sessionManager.vaultSessionState.value).isEqualTo(VaultSessionState.Locked)
    }

    @Test
    fun backgroundingFromBrowserOrVault_returnsToDecoyGameAndRequiresReauth() = runTest {
        setupAllFourPins()
        stateController.resolveInitialState(isSetupComplete = true)

        // Authenticate BROWSER -> PRIVATE_BROWSER
        stateController.onDecoyTripleTap()
        val browserRes = authManager.authenticatePinEntry("1111".toCharArray()) as AuthResult.LaunchAuthenticated
        assertThat(stateController.onBrowserAuthenticated(browserRes.token)).isTrue()
        assertThat(stateController.appState.value).isEqualTo(VeilAppState.PRIVATE_BROWSER)
        assertThat(sessionManager.vaultSessionState.value).isEqualTo(VaultSessionState.Locked)

        // Backgrounding immediately invalidates private UI and reverts to DECOY_GAME
        val afterBg = stateController.onAppBackgrounded()
        assertThat(afterBg).isEqualTo(VeilAppState.DECOY_GAME)
        assertThat(sessionManager.isAppSessionValid()).isFalse()

        // Trying to enter VAULT_LOCKED without active browser session must fail
        assertThat(stateController.onRequestVaultUnlockFromBrowser()).isFalse()

        // Authenticate VAULT -> VAULT_UNLOCKED -> backgrounding locks Vault & reverts to DECOY_GAME
        stateController.onDecoyTripleTap()
        val vaultRes = authManager.authenticatePinEntry("4444".toCharArray()) as AuthResult.VaultUnlocked
        assertThat(stateController.onVaultUnlocked(vaultRes.capability)).isTrue()
        assertThat(stateController.appState.value).isEqualTo(VeilAppState.VAULT_UNLOCKED)

        stateController.onAppBackgrounded()
        assertThat(stateController.appState.value).isEqualTo(VeilAppState.DECOY_GAME)
        assertThat(sessionManager.vaultSessionState.value).isEqualTo(VaultSessionState.Locked)
        assertThat(vaultRes.capability.isRevoked).isTrue()
    }

    @Test
    fun failedWipeNeverEntersPostWipeGallery_andVerifiedWipePersistsAcrossProcessRecreation() = runTest {
        setupAllFourPins()
        stateController.resolveInitialState(isSetupComplete = true)

        stateController.onWipeTriggered()
        assertThat(stateController.appState.value).isEqualTo(VeilAppState.WIPE_PENDING)

        // If wipe is still pending / not verified clean, transition to POST_WIPE_GALLERY MUST fail
        wipeStateStore.persistStage(WipeStage.VAULT_FILES_DELETED)
        assertThat(stateController.onWipeVerifiedClean()).isFalse()
        assertThat(stateController.appState.value).isEqualTo(VeilAppState.WIPE_PENDING)

        // Simulated process recreation while WIPE_PENDING stays in WIPE_PENDING
        val recreatedPending = VeilAppStateController(SessionManager(timeProvider), wipeStateStore)
        assertThat(recreatedPending.resolveInitialState(isSetupComplete = false)).isEqualTo(VeilAppState.WIPE_PENDING)

        // Only after POST_WIPE_GALLERY marker is written does transition succeed and survive restart
        wipeStateStore.persistStage(WipeStage.POST_WIPE_GALLERY)
        assertThat(stateController.onWipeVerifiedClean()).isTrue()
        assertThat(stateController.appState.value).isEqualTo(VeilAppState.POST_WIPE_GALLERY)

        val recreatedAfterWipe = VeilAppStateController(SessionManager(timeProvider), wipeStateStore)
        assertThat(recreatedAfterWipe.resolveInitialState(isSetupComplete = false))
            .isEqualTo(VeilAppState.POST_WIPE_GALLERY)
    }

    @Test
    fun browserSuspendAndResume_respectsAutoClearPolicyWithoutLeakingOnBackground() = runTest {
        val browserManager = GeckoBrowserSessionManager(context)

        // Policy 1: clearDataOnExit = true -> background wipes tabs and leaves no resumable session
        browserManager.updatePolicy(BrowserPolicy(clearDataOnExit = true))
        browserManager.suspendSessionOnBackground(autoClearOnExit = true)
        assertThat(browserManager.state.value.isActive).isFalse()
        assertThat(browserManager.state.value.hasSuspendedResumableSession).isFalse()
    }

    @Test
    fun motionDetectionManager_handlesMissingSensorsGracefullyAndSupportsTestMode() = runTest {
        val emergencyLock = VeilEmergencyLockManager(
            appStateController = stateController,
            browserSessionManager = GeckoBrowserSessionManager(context),
            settingsRepository = settingsRepo
        )
        val motionSettingsRepo = com.veil.vault.data.repository.MotionSettingsRepositoryImpl(settingsRepo)
        val manager = AndroidMotionDetectionManager(
            context = context,
            emergencyLockManager = emergencyLock,
            motionSettingsRepository = motionSettingsRepo,
            timeProvider = timeProvider
        )
        manager.refreshSensorAvailability()
        // In Robolectric default shadow without sensors, reports SENSOR_UNAVAILABLE without crashing
        assertThat(manager.state.value.status).isIn(
            listOf(MotionSensorStatus.DISABLED, MotionSensorStatus.SENSOR_UNAVAILABLE)
        )
        manager.setTestMode(true)
        manager.stopMonitoring()
        assertThat(manager.state.value.testModeActive).isFalse()
        assertThat(manager.state.value.emergencyLockConnected).isTrue()
    }

    @Test
    fun systemDialogInFlightGuard_defersBackgroundLockOnlyDuringBoundedWindow() {
        val guard = SystemDialogInFlightGuard(timeProvider)
        assertThat(guard.shouldDeferBackgroundLock()).isFalse()

        guard.markSystemDialogLaunched()
        assertThat(guard.shouldDeferBackgroundLock()).isTrue()

        timeProvider.advanceSeconds(10)
        assertThat(guard.shouldDeferBackgroundLock()).isTrue()

        // Expires after 30s window so normal backgrounding cannot be bypassed
        timeProvider.advanceSeconds(25)
        assertThat(guard.shouldDeferBackgroundLock()).isFalse()

        guard.markSystemDialogLaunched()
        guard.clear()
        assertThat(guard.shouldDeferBackgroundLock()).isFalse()
    }

    @Test
    fun backNavigationTransitions_returnInsideAppInsteadOfExiting() = runTest {
        setupAllFourPins()
        stateController.resolveInitialState(isSetupComplete = true)

        // Back from MAIN_AUTH returns to DECOY_GAME
        stateController.onDecoyTripleTap()
        assertThat(stateController.appState.value).isEqualTo(VeilAppState.AUTHENTICATION)
        assertThat(stateController.onCancelAuthentication()).isTrue()
        assertThat(stateController.appState.value).isEqualTo(VeilAppState.DECOY_GAME)

        // Back from BROWSER returns to DECOY_GAME and invalidates browser app session
        stateController.onDecoyTripleTap()
        val browserRes = authManager.authenticatePinEntry("1111".toCharArray()) as AuthResult.LaunchAuthenticated
        assertThat(stateController.onBrowserAuthenticated(browserRes.token)).isTrue()
        assertThat(stateController.onReturnToDecoyFromBrowser()).isTrue()
        assertThat(stateController.appState.value).isEqualTo(VeilAppState.DECOY_GAME)
        assertThat(sessionManager.isAppSessionValid()).isFalse()

        // Browser -> Vault Unlock -> Back returns to PRIVATE_BROWSER
        stateController.onDecoyTripleTap()
        val browserRes2 = authManager.authenticatePinEntry("1111".toCharArray()) as AuthResult.LaunchAuthenticated
        stateController.onBrowserAuthenticated(browserRes2.token)
        assertThat(stateController.onRequestVaultUnlockFromBrowser()).isTrue()
        assertThat(stateController.onReturnToBrowserFromVaultLocked()).isTrue()
        assertThat(stateController.appState.value).isEqualTo(VeilAppState.PRIVATE_BROWSER)

        // Browser -> Vault Unlock -> Vault Unlocked -> Back locks Vault and returns to PRIVATE_BROWSER
        stateController.onRequestVaultUnlockFromBrowser()
        val vaultRes = authManager.authenticatePinEntry("4444".toCharArray()) as AuthResult.VaultUnlocked
        stateController.onVaultUnlocked(vaultRes.capability)
        assertThat(stateController.onBackFromVaultUnlocked()).isEqualTo(VeilAppState.PRIVATE_BROWSER)
        assertThat(vaultRes.capability.isRevoked).isTrue()
        assertThat(sessionManager.vaultSessionState.value).isEqualTo(VaultSessionState.Locked)

        // Direct Decoy -> Vault Unlocked -> Back locks Vault and returns to DECOY_GAME
        sessionManager.lockAllSessions("reset")
        stateController.onAppBackgrounded()
        stateController.onDecoyTripleTap()
        val vaultDirect = authManager.authenticatePinEntry("4444".toCharArray()) as AuthResult.VaultUnlocked
        stateController.onVaultUnlocked(vaultDirect.capability)
        assertThat(stateController.onBackFromVaultUnlocked()).isEqualTo(VeilAppState.DECOY_GAME)
        assertThat(vaultDirect.capability.isRevoked).isTrue()
    }
}
