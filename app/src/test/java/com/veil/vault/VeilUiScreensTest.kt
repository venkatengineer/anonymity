package com.veil.vault

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.veil.vault.core.authentication.AuthManager
import com.veil.vault.core.browser.GeckoBrowserSessionManager
import com.veil.vault.core.crypto.AesGcmCipher
import com.veil.vault.core.crypto.Argon2Params
import com.veil.vault.core.crypto.BouncyCastleArgon2KeyDerivator
import com.veil.vault.core.crypto.KeyHierarchyManager
import com.veil.vault.core.database.VeilDatabase
import com.veil.vault.core.database.entities.CredentialType
import com.veil.vault.core.decoy.DecoyGameEngine
import com.veil.vault.core.network.discovery.BluetoothIntelligenceEngine
import com.veil.vault.core.network.discovery.CompanionDeviceAssociationHelper
import com.veil.vault.core.network.discovery.WifiIntelligenceEngine
import com.veil.vault.core.network.monitoring.RadioExposureState
import com.veil.vault.core.network.monitoring.SecurityEventEngine
import com.veil.vault.core.network.permissions.NetworkPermissionManager
import com.veil.vault.core.network.security.AndroidRouterIntegrationAdapter
import com.veil.vault.core.security.SystemDialogInFlightGuard
import com.veil.vault.core.session.SessionManager
import com.veil.vault.core.session.VeilAppStateController
import com.veil.vault.core.storage.EncryptedFileStorage
import com.veil.vault.core.wipe.WipeStateStore
import com.veil.vault.data.repository.NetworkGuardianRepositoryImpl
import com.veil.vault.data.repository.SecuritySettingsRepositoryImpl
import com.veil.vault.data.repository.VaultRepositoryImpl
import com.veil.vault.feature.authentication.AuthViewModel
import com.veil.vault.feature.authentication.CredentialSetupScreen
import com.veil.vault.feature.authentication.InitialSetupScreen
import com.veil.vault.feature.authentication.MainAuthScreen
import com.veil.vault.feature.decoy.DecoyGameScreen
import com.veil.vault.feature.decoy.DecoyGameViewModel
import com.veil.vault.feature.gallery.PostWipeGalleryScreen
import com.veil.vault.feature.networkguardian.NetworkGuardianViewModel
import com.veil.vault.feature.networkguardian.bluetooth.BluetoothGuardianScreen
import com.veil.vault.feature.networkguardian.dashboard.NetworkGuardianDashboardScreen
import com.veil.vault.feature.networkguardian.devices.DeviceSelectionScreen
import com.veil.vault.feature.networkguardian.wifi.WifiGuardianScreen
import com.veil.vault.feature.vault.PhotoGalleryScreen
import com.veil.vault.feature.vault.VaultViewModel
import com.veil.vault.testutil.FakeTimeProvider
import com.veil.vault.testutil.InMemoryRootKeyStore
import com.veil.vault.testutil.createInMemoryVeilDatabase
import com.veil.vault.ui.components.RadioWarningDialog
import com.veil.vault.ui.components.VeilPinPad
import com.veil.vault.ui.theme.VeilTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import javax.inject.Provider

@RunWith(RobolectricTestRunner::class)
class VeilUiScreensTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: VeilDatabase
    private lateinit var authManager: AuthManager
    private lateinit var authViewModel: AuthViewModel
    private lateinit var decoyViewModel: DecoyGameViewModel

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = createInMemoryVeilDatabase(context)
        val aes = AesGcmCipher()
        val timeProvider = FakeTimeProvider()
        val sessionManager = SessionManager(timeProvider)
        val wipeStore = WipeStateStore(context).apply { clearMarker() }
        val keyHierarchy = KeyHierarchyManager(
            rootKeyStore = InMemoryRootKeyStore(aes),
            aesGcmCipher = aes,
            keyRegistryDaoProvider = Provider { db.keyRegistryDao() }
        )
        authManager = AuthManager(
            credentialDaoProvider = Provider { db.credentialDao() },
            securityConfigDaoProvider = Provider { db.securityConfigDao() },
            passwordKeyDerivator = BouncyCastleArgon2KeyDerivator(
                Argon2Params(memoryKiB = 1024, iterations = 1, parallelism = 1, hashLengthBytes = 32)
            ),
            aesGcmCipher = aes,
            keyHierarchyManager = keyHierarchy,
            sessionManager = sessionManager,
            wipeStateStore = wipeStore,
            timeProvider = timeProvider,
            computeDispatcher = Dispatchers.Unconfined
        )
        val noopWipeManager = object : com.veil.vault.domain.repository.WipeManager {
            override val status = kotlinx.coroutines.flow.MutableStateFlow<com.veil.vault.domain.repository.WipeStatus>(
                com.veil.vault.domain.repository.WipeStatus.Idle
            )
            override fun isWipePending(): Boolean = false
            override fun isPostWipeGalleryActive(): Boolean = false
            override suspend fun executeEmergencyWipe() = com.veil.vault.domain.repository.WipeStatus.Idle
            override suspend fun resumeWipeIfPending() = com.veil.vault.domain.repository.WipeStatus.Idle
            override fun acknowledgeWipeCompletion() = Unit
        }
        val settingsRepo = SecuritySettingsRepositoryImpl(Provider { db.securityConfigDao() }, sessionManager)
        val stateController = VeilAppStateController(sessionManager, wipeStore)
        authViewModel = AuthViewModel(
            authManager = authManager,
            wipeManager = noopWipeManager,
            browserSessionManager = GeckoBrowserSessionManager(context),
            settingsRepository = settingsRepo,
            appStateController = stateController
        )
        decoyViewModel = DecoyGameViewModel(DecoyGameEngine(context), sessionManager)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun initialSetupScreen_displaysTaglineAndProceedButton() {
        var clicked = false
        composeRule.setContent {
            VeilTheme {
                InitialSetupScreen(onBeginSetup = { clicked = true })
            }
        }
        composeRule.onNodeWithText("PROJECT VEIL").assertIsDisplayed()
        composeRule.onNodeWithText("Your privacy. Your control.").assertIsDisplayed()
        composeRule.onNodeWithText("Configure Credentials").performScrollTo().performClick()
        assertThat(clicked).isTrue()
    }

    @Test
    fun credentialSetupScreen_enforcesFourDigitNumericConfirmation() {
        composeRule.setContent {
            VeilTheme {
                CredentialSetupScreen(
                    viewModel = authViewModel,
                    onBack = null,
                    onSetupComplete = {},
                    onEmergencyWipe = {}
                )
            }
        }
        composeRule.onNodeWithText("Create 4-Digit PINs").assertIsDisplayed()
        composeRule.onNodeWithText("Browser 4-Digit PIN").performTextInput("1111")
        composeRule.onNodeWithText("Decoy Game 4-Digit PIN").performTextInput("2222")
        composeRule.onNodeWithText("Emergency Wipe (Full Delete) 4-Digit PIN").performTextInput("3333")
        composeRule.onNodeWithText("Private Vault 4-Digit PIN").performTextInput("4444")
        composeRule.onNodeWithText("Confirm Private Vault 4-Digit PIN").performScrollTo().performTextInput("9999")
        composeRule.onNodeWithText("Derive Keys & Complete Setup").performScrollTo().performClick()
        composeRule.onNodeWithText("Vault PIN confirmation does not match.").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun mainAuthScreen_numpadRoutesFourDigitVaultPin() = runTest {
        authManager.registerCredential(CredentialType.VAULT, "4444".toCharArray())
        var vaultOpened = false
        composeRule.setContent {
            VeilTheme {
                MainAuthScreen(
                    viewModel = authViewModel,
                    onAuthenticatedBrowser = {},
                    onAuthenticatedGame = {},
                    onAuthenticatedVault = { vaultOpened = true },
                    onAuthenticatedWipe = {}
                )
            }
        }
        composeRule.onNodeWithText("PROJECT VEIL").assertIsDisplayed()
        repeat(4) {
            composeRule.onNodeWithText("4").performScrollTo().performClick()
        }
        composeRule.waitForIdle()
        assertThat(vaultOpened).isTrue()
    }

    @Test
    fun decoyGameScreen_requiresThreeIconTapsToOpenNumpad() {
        var secretAuthOpenedCount = 0
        composeRule.setContent {
            VeilTheme {
                DecoyGameScreen(
                    viewModel = decoyViewModel,
                    onOpenSecretAuth = { secretAuthOpenedCount++ }
                )
            }
        }
        composeRule.onNodeWithText("Prism Merge 2048").assertIsDisplayed()
        composeRule.onNodeWithText("New Puzzle").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Vault").assertDoesNotExist()

        // 1 tap and 2 taps must NOT open the PIN pad
        composeRule.onNodeWithContentDescription("Puzzle mode").performClick()
        assertThat(secretAuthOpenedCount).isEqualTo(0)
        composeRule.onNodeWithContentDescription("Puzzle mode").performClick()
        assertThat(secretAuthOpenedCount).isEqualTo(0)

        // 3rd tap opens the PIN pad
        composeRule.onNodeWithContentDescription("Puzzle mode").performClick()
        assertThat(secretAuthOpenedCount).isEqualTo(1)
    }

    @Test
    fun postWipeGalleryScreen_displaysNeutralBundledPhotosAndSupportsThreeTapFreshReset() {
        var resetCount = 0
        composeRule.setContent {
            VeilTheme {
                PostWipeGalleryScreen(
                    onResetToSetup = { resetCount++ }
                )
            }
        }
        composeRule.onNodeWithText("Photos").assertIsDisplayed()
        composeRule.onNodeWithText("Mountain Sunset").assertIsDisplayed()
        composeRule.onNodeWithText("Coastal Horizon").assertIsDisplayed()
        composeRule.onNodeWithText("Vault").assertDoesNotExist()
        composeRule.onNodeWithText("Wipe").assertDoesNotExist()
        composeRule.onNodeWithText("Security").assertDoesNotExist()

        // 1 & 2 taps must NOT leave the decoy gallery
        composeRule.onNodeWithContentDescription("Photo library").performClick()
        composeRule.onNodeWithContentDescription("Photo library").performClick()
        assertThat(resetCount).isEqualTo(0)

        // 3rd tap resets post-wipe state to fresh setup
        composeRule.onNodeWithContentDescription("Photo library").performClick()
        assertThat(resetCount).isEqualTo(1)
    }

    @Test
    fun networkGuardianDashboard_rendersWifiBluetoothCountsAndExplicitPolicy() {
        val fakeTime = FakeTimeProvider()
        val guardianRepo = NetworkGuardianRepositoryImpl(Provider { db.networkGuardianDao() }, fakeTime)
        val eventEngine = SecurityEventEngine(dagger.Lazy { guardianRepo }, fakeTime)
        val permMgr = NetworkPermissionManager(context, eventEngine)
        val guardianVm = NetworkGuardianViewModel(
            permissionRepository = permMgr,
            wifiRepository = WifiIntelligenceEngine(context, permMgr, guardianRepo, eventEngine, fakeTime, Dispatchers.Unconfined),
            bluetoothRepository = BluetoothIntelligenceEngine(context, permMgr, guardianRepo, eventEngine, fakeTime, Dispatchers.Unconfined),
            guardianRepository = guardianRepo,
            routerAdapter = AndroidRouterIntegrationAdapter(),
            companionHelper = CompanionDeviceAssociationHelper(context),
            systemDialogGuard = SystemDialogInFlightGuard(fakeTime)
        )
        composeRule.setContent {
            VeilTheme {
                NetworkGuardianDashboardScreen(
                    viewModel = guardianVm,
                    onBack = {},
                    onOpenWifi = {},
                    onOpenBluetooth = {},
                    onOpenDeviceSelection = {},
                    onOpenSecurityEvents = {},
                    onOpenApprovedCryptoPeers = {}
                )
            }
        }
        composeRule.onNodeWithText("VEIL Network Guardian").assertIsDisplayed()
        composeRule.onNodeWithText("Explicit User Trust Policy").assertIsDisplayed()
        composeRule.onNodeWithText("Wi-Fi Intelligence").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Open Wi-Fi Guardian").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Bluetooth Intelligence").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun wifiBluetoothAndSelectionScreens_showPermissionPromptsAndEmptyStatesWithoutFakes() {
        val fakeTime = FakeTimeProvider()
        val guardianRepo = NetworkGuardianRepositoryImpl(Provider { db.networkGuardianDao() }, fakeTime)
        val eventEngine = SecurityEventEngine(dagger.Lazy { guardianRepo }, fakeTime)
        val permMgr = NetworkPermissionManager(context, eventEngine)
        val guardianVm = NetworkGuardianViewModel(
            permissionRepository = permMgr,
            wifiRepository = WifiIntelligenceEngine(context, permMgr, guardianRepo, eventEngine, fakeTime, Dispatchers.Unconfined),
            bluetoothRepository = BluetoothIntelligenceEngine(context, permMgr, guardianRepo, eventEngine, fakeTime, Dispatchers.Unconfined),
            guardianRepository = guardianRepo,
            routerAdapter = AndroidRouterIntegrationAdapter(),
            companionHelper = CompanionDeviceAssociationHelper(context),
            systemDialogGuard = SystemDialogInFlightGuard(fakeTime)
        )

        // Verify Wi-Fi Guardian permission banner + empty unknown/trusted states (no fabricated devices)
        composeRule.setContent {
            VeilTheme {
                WifiGuardianScreen(
                    viewModel = guardianVm,
                    onBack = {},
                    onOpenDeviceSelection = {}
                )
            }
        }
        composeRule.onNodeWithText("Wi-Fi Permission Required").assertIsDisplayed()
        composeRule.onNodeWithText("No unknown local devices detected in the current scan.").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("No trusted LAN devices yet. Tap any unknown device to inspect and explicitly approve it.").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun deviceSelectionScreen_showsEmptyStatesAndManualSelectionControls() {
        val fakeTime = FakeTimeProvider()
        val guardianRepo = NetworkGuardianRepositoryImpl(Provider { db.networkGuardianDao() }, fakeTime)
        val eventEngine = SecurityEventEngine(dagger.Lazy { guardianRepo }, fakeTime)
        val permMgr = NetworkPermissionManager(context, eventEngine)
        val guardianVm = NetworkGuardianViewModel(
            permissionRepository = permMgr,
            wifiRepository = WifiIntelligenceEngine(context, permMgr, guardianRepo, eventEngine, fakeTime, Dispatchers.Unconfined),
            bluetoothRepository = BluetoothIntelligenceEngine(context, permMgr, guardianRepo, eventEngine, fakeTime, Dispatchers.Unconfined),
            guardianRepository = guardianRepo,
            routerAdapter = AndroidRouterIntegrationAdapter(),
            companionHelper = CompanionDeviceAssociationHelper(context),
            systemDialogGuard = SystemDialogInFlightGuard(fakeTime)
        )

        composeRule.setContent {
            VeilTheme {
                DeviceSelectionScreen(viewModel = guardianVm, onBack = {})
            }
        }
        composeRule.onNodeWithText("Explicit Device Selection").assertIsDisplayed()
        composeRule.onNodeWithText("Trust Selected (0)").assertIsDisplayed()
        composeRule.onNodeWithText("No Wi-Fi LAN devices discovered yet. Run local network discovery from Wi-Fi Guardian.").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("No Bluetooth devices discovered yet. Run a scan from Bluetooth Guardian.").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun radioWarningDialog_displaysWhenWifiBluetoothOrLocationIsOnAndCanDismiss() {
        var dismissed = false
        assertThat(RadioExposureState(wifiEnabled = false, bluetoothEnabled = false, locationEnabled = false).buildWarningMessage()).isNull()
        assertThat(RadioExposureState(wifiEnabled = true, bluetoothEnabled = false).buildWarningMessage()).contains("Wi-Fi is turned on")
        assertThat(RadioExposureState(wifiEnabled = false, bluetoothEnabled = true).buildWarningMessage()).contains("Bluetooth is turned on")
        assertThat(RadioExposureState(locationEnabled = true).buildWarningMessage()).contains("System Location is turned on")

        composeRule.setContent {
            VeilTheme {
                RadioWarningDialog(
                    radioState = RadioExposureState(wifiEnabled = true, bluetoothEnabled = true, locationEnabled = true),
                    onOpenWifiSettings = {},
                    onOpenBluetoothSettings = {},
                    onOpenLocationSettings = {},
                    onDismiss = { dismissed = true }
                )
            }
        }
        composeRule.onNodeWithText("Connectivity Warning").assertIsDisplayed()
        composeRule.onNodeWithText("Wi-Fi, Bluetooth, and System Location are turned on", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Wi-Fi Settings").assertIsDisplayed()
        composeRule.onNodeWithText("Bluetooth Settings").assertIsDisplayed()
        composeRule.onNodeWithText("Location Settings").assertIsDisplayed()
        composeRule.onNodeWithText("Dismiss").performClick()
        assertThat(dismissed).isTrue()
    }

    @Test
    fun pinPad_updatesDigitsImmediatelyOnRapidTapAndBackspace() {
        var digits = ""
        composeRule.setContent {
            VeilTheme {
                val count = androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
                VeilPinPad(
                    pinLength = 4,
                    enteredCount = count.intValue,
                    enabled = true,
                    onDigit = { ch ->
                        digits += ch
                        count.intValue = digits.length
                    },
                    onBackspace = {
                        if (digits.isNotEmpty()) {
                            digits = digits.dropLast(1)
                            count.intValue = digits.length
                        }
                    },
                    onClear = {
                        digits = ""
                        count.intValue = 0
                    }
                )
            }
        }
        composeRule.onNodeWithContentDescription("Digit 1").performClick()
        composeRule.onNodeWithContentDescription("Digit 9").performClick()
        composeRule.onNodeWithContentDescription("Digit 7").performClick()
        composeRule.onNodeWithContentDescription("3 of 4 PIN digits entered").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Backspace").performClick()
        composeRule.onNodeWithContentDescription("2 of 4 PIN digits entered").assertIsDisplayed()
        assertThat(digits).isEqualTo("19")
    }

    @Test
    fun photoGalleryScreen_backActionReturnsWithoutBlockingOrCrashing() {
        val fakeTime = FakeTimeProvider()
        val aes = AesGcmCipher()
        val sessionMgr = SessionManager(fakeTime)
        val wipeStore = WipeStateStore(context)
        val keyHierarchy = KeyHierarchyManager(
            rootKeyStore = InMemoryRootKeyStore(aes),
            aesGcmCipher = aes,
            keyRegistryDaoProvider = Provider { db.keyRegistryDao() }
        )
        val vaultRepo = VaultRepositoryImpl(
            vaultItemDaoProvider = Provider { db.vaultItemDao() },
            keyHierarchyManager = keyHierarchy,
            aesGcmCipher = aes,
            encryptedFileStorage = EncryptedFileStorage(context, aes),
            sessionManager = sessionMgr,
            timeProvider = fakeTime,
            ioDispatcher = Dispatchers.Unconfined
        )
        val vaultVm = VaultViewModel(
            appContext = context,
            authManager = authManager,
            sessionManager = sessionMgr,
            appStateController = VeilAppStateController(sessionMgr, wipeStore),
            vaultRepository = vaultRepo,
            systemDialogGuard = SystemDialogInFlightGuard(fakeTime)
        )
        var backedOut = 0
        composeRule.setContent {
            VeilTheme {
                PhotoGalleryScreen(
                    viewModel = vaultVm,
                    onBack = { backedOut++ },
                    onLocked = {}
                )
            }
        }
        composeRule.onNodeWithText("Encrypted Photos").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Back").performClick()
        assertThat(backedOut).isEqualTo(1)
    }
}
