package com.veil.vault

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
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
import com.veil.vault.core.decoy.DecoyGameEngine
import com.veil.vault.core.session.SessionManager
import com.veil.vault.core.wipe.WipeStateStore
import com.veil.vault.feature.authentication.AuthViewModel
import com.veil.vault.feature.authentication.CredentialSetupScreen
import com.veil.vault.feature.authentication.InitialSetupScreen
import com.veil.vault.feature.authentication.MainAuthScreen
import com.veil.vault.feature.decoy.DecoyGameScreen
import com.veil.vault.feature.decoy.DecoyGameViewModel
import com.veil.vault.testutil.FakeTimeProvider
import com.veil.vault.testutil.InMemoryRootKeyStore
import com.veil.vault.testutil.createInMemoryVeilDatabase
import com.veil.vault.ui.theme.VeilTheme
import kotlinx.coroutines.Dispatchers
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
        val authManager = AuthManager(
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
            override suspend fun executeEmergencyWipe() = com.veil.vault.domain.repository.WipeStatus.Idle
            override suspend fun resumeWipeIfPending() = com.veil.vault.domain.repository.WipeStatus.Idle
            override fun acknowledgeWipeCompletion() = Unit
        }
        authViewModel = AuthViewModel(
            authManager = authManager,
            wipeManager = noopWipeManager,
            browserSessionManager = GeckoBrowserSessionManager(context)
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
    fun credentialSetupScreen_andMainAuthScreen_renderAndSubmit() {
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
        composeRule.onNodeWithText("Create Credentials").assertIsDisplayed()
        composeRule.onNodeWithText("Browser Launch Password").performTextInput("browser-11")
        composeRule.onNodeWithText("Decoy Game Launch Password").performTextInput("game-2222")
        composeRule.onNodeWithText("Emergency Wipe Password").performTextInput("wipe-3333")
        composeRule.onNodeWithText("Private Vault Password").performTextInput("vault-444")
        composeRule.onNodeWithText("Confirm Private Vault Password").performScrollTo().performTextInput("mismatch")
        composeRule.onNodeWithText("Derive Keys & Complete Setup").performScrollTo().performClick()
        composeRule.onNodeWithText("Vault password confirmation does not match.").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun mainAuthScreen_rendersWithoutCredentialHints() {
        composeRule.setContent {
            VeilTheme {
                MainAuthScreen(
                    viewModel = authViewModel,
                    onAuthenticatedBrowser = {},
                    onAuthenticatedGame = {},
                    onAuthenticatedWipe = {}
                )
            }
        }
        composeRule.onNodeWithText("PROJECT VEIL").assertIsDisplayed()
        composeRule.onNodeWithText("Access Password").assertIsDisplayed()
        composeRule.onNodeWithText("Authenticate").assertIsDisplayed()
    }

    @Test
    fun decoyGameScreen_rendersStandaloneGameWithoutVaultExposure() {
        composeRule.setContent {
            VeilTheme {
                DecoyGameScreen(viewModel = decoyViewModel, onExitToLock = {})
            }
        }
        composeRule.onNodeWithText("Prism Merge 2048").assertIsDisplayed()
        composeRule.onNodeWithText("New Puzzle").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Vault").assertDoesNotExist()
    }
}
