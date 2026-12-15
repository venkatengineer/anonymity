package com.veil.vault

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.veil.vault.core.authentication.AuthManager
import com.veil.vault.core.authentication.AuthResult
import com.veil.vault.core.authentication.CredentialRegistrationResult
import com.veil.vault.core.crypto.AesGcmCipher
import com.veil.vault.core.crypto.Argon2Params
import com.veil.vault.core.crypto.BouncyCastleArgon2KeyDerivator
import com.veil.vault.core.crypto.KeyHierarchyManager
import com.veil.vault.core.database.VeilDatabase
import com.veil.vault.core.database.entities.CredentialType
import com.veil.vault.core.session.AppSessionState
import com.veil.vault.core.session.LaunchRoute
import com.veil.vault.core.session.SessionManager
import com.veil.vault.core.session.VaultLockedException
import com.veil.vault.core.session.VaultSessionState
import com.veil.vault.core.wipe.WipeStateStore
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
class AuthAndSessionIsolationTest {

    private lateinit var db: VeilDatabase
    private lateinit var timeProvider: FakeTimeProvider
    private lateinit var sessionManager: SessionManager
    private lateinit var wipeStateStore: WipeStateStore
    private lateinit var authManager: AuthManager

    // Fast RFC-9106 Argon2id profile strictly for unit-test speed (production uses 32 MiB / 3 iter)
    private val fastTestArgon2 = BouncyCastleArgon2KeyDerivator(
        Argon2Params(memoryKiB = 1024, iterations = 1, parallelism = 1, hashLengthBytes = 32)
    )

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = createInMemoryVeilDatabase(context)
        timeProvider = FakeTimeProvider()
        sessionManager = SessionManager(timeProvider)
        wipeStateStore = WipeStateStore(context).apply { clearMarker() }
        val aes = AesGcmCipher()
        val keyHierarchy = KeyHierarchyManager(
            rootKeyStore = InMemoryRootKeyStore(aes),
            aesGcmCipher = aes,
            keyRegistryDaoProvider = Provider { db.keyRegistryDao() }
        )
        authManager = AuthManager(
            credentialDaoProvider = Provider { db.credentialDao() },
            securityConfigDaoProvider = Provider { db.securityConfigDao() },
            passwordKeyDerivator = fastTestArgon2,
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

    private suspend fun registerDefaultFourCredentials() {
        assertThat(authManager.registerCredential(CredentialType.BROWSER, "1111".toCharArray()))
            .isEqualTo(CredentialRegistrationResult.Success)
        assertThat(authManager.registerCredential(CredentialType.GAME, "2222".toCharArray()))
            .isEqualTo(CredentialRegistrationResult.Success)
        assertThat(authManager.registerCredential(CredentialType.WIPE, "3333".toCharArray()))
            .isEqualTo(CredentialRegistrationResult.Success)
        assertThat(authManager.registerCredential(CredentialType.VAULT, "4444".toCharArray()))
            .isEqualTo(CredentialRegistrationResult.Success)
    }

    @Test
    fun pinFormatValidation_rejectsNonFourDigitOrNonNumericPins() = runTest {
        assertThat(authManager.registerCredential(CredentialType.BROWSER, "123".toCharArray()))
            .isEqualTo(CredentialRegistrationResult.InvalidPinFormat(4))
        assertThat(authManager.registerCredential(CredentialType.BROWSER, "12345".toCharArray()))
            .isEqualTo(CredentialRegistrationResult.InvalidPinFormat(4))
        assertThat(authManager.registerCredential(CredentialType.BROWSER, "12ab".toCharArray()))
            .isEqualTo(CredentialRegistrationResult.InvalidPinFormat(4))
    }

    @Test
    fun allFourCredentials_routeCorrectly_andIsolateVaultAccess() = runTest {
        registerDefaultFourCredentials()

        // Launch routes work independently
        val browserRes = authManager.authenticateLaunch("1111".toCharArray())
        assertThat(browserRes).isInstanceOf(AuthResult.LaunchAuthenticated::class.java)
        assertThat((browserRes as AuthResult.LaunchAuthenticated).route).isEqualTo(LaunchRoute.BROWSER)
        assertThat(sessionManager.vaultSessionState.value).isEqualTo(VaultSessionState.Locked)

        val gameRes = authManager.authenticateLaunch("2222".toCharArray())
        assertThat((gameRes as AuthResult.LaunchAuthenticated).route).isEqualTo(LaunchRoute.GAME)
        assertThat(sessionManager.vaultSessionState.value).isEqualTo(VaultSessionState.Locked)

        val wipeRes = authManager.authenticateLaunch("3333".toCharArray())
        assertThat((wipeRes as AuthResult.LaunchAuthenticated).route).isEqualTo(LaunchRoute.WIPE_REQUESTED)
        assertThat(sessionManager.vaultSessionState.value).isEqualTo(VaultSessionState.Locked)

        // Vault PIN MUST NOT authenticate launch-only check
        assertThat(authManager.authenticateLaunch("4444".toCharArray()))
            .isEqualTo(AuthResult.InvalidCredentials)

        // Browser, Game, Wipe PINs MUST NOT unlock Vault
        assertThat(authManager.unlockVault("1111".toCharArray()))
            .isEqualTo(AuthResult.InvalidCredentials)
        assertThat(authManager.unlockVault("2222".toCharArray()))
            .isEqualTo(AuthResult.InvalidCredentials)
        assertThat(authManager.unlockVault("3333".toCharArray()))
            .isEqualTo(AuthResult.InvalidCredentials)
        assertThat(sessionManager.vaultSessionState.value).isEqualTo(VaultSessionState.Locked)

        // Only Vault PIN unlocks Vault
        val vaultRes = authManager.unlockVault("4444".toCharArray())
        assertThat(vaultRes).isInstanceOf(AuthResult.VaultUnlocked::class.java)
        assertThat(sessionManager.vaultSessionState.value).isInstanceOf(VaultSessionState.Unlocked::class.java)
    }

    @Test
    fun numpadPinEntry_routesVaultBrowserGameAndWipe_preservingIsolation() = runTest {
        registerDefaultFourCredentials()

        val bRes = authManager.authenticatePinEntry("1111".toCharArray())
        assertThat((bRes as AuthResult.LaunchAuthenticated).route).isEqualTo(LaunchRoute.BROWSER)
        assertThat(sessionManager.vaultSessionState.value).isEqualTo(VaultSessionState.Locked)

        val gRes = authManager.authenticatePinEntry("2222".toCharArray())
        assertThat((gRes as AuthResult.LaunchAuthenticated).route).isEqualTo(LaunchRoute.GAME)
        assertThat(sessionManager.vaultSessionState.value).isEqualTo(VaultSessionState.Locked)

        val wRes = authManager.authenticatePinEntry("3333".toCharArray())
        assertThat((wRes as AuthResult.LaunchAuthenticated).route).isEqualTo(LaunchRoute.WIPE_REQUESTED)
        assertThat(sessionManager.vaultSessionState.value).isEqualTo(VaultSessionState.Locked)

        val vRes = authManager.authenticatePinEntry("4444".toCharArray())
        assertThat(vRes).isInstanceOf(AuthResult.VaultUnlocked::class.java)
        assertThat(sessionManager.vaultSessionState.value).isInstanceOf(VaultSessionState.Unlocked::class.java)
    }

    @Test
    fun duplicatePasswordAcrossRoles_rejected() = runTest {
        assertThat(authManager.registerCredential(CredentialType.BROWSER, "7777".toCharArray()))
            .isEqualTo(CredentialRegistrationResult.Success)
        assertThat(authManager.registerCredential(CredentialType.VAULT, "7777".toCharArray()))
            .isEqualTo(CredentialRegistrationResult.DuplicatePasswordNotAllowed)
    }

    @Test
    fun passwordBuffer_clearedAfterAuth() = runTest {
        registerDefaultFourCredentials()
        val pwd = "1111".toCharArray()
        authManager.authenticateLaunch(pwd)
        assertThat(pwd.all { it == '\u0000' }).isTrue()
    }

    @Test
    fun authenticationThrottling_enforcesBackoffAndResetsOnSuccess() = runTest {
        registerDefaultFourCredentials()

        // Default maxFailedAttempts = 5
        repeat(4) {
            assertThat(authManager.authenticateLaunch("9876".toCharArray()))
                .isEqualTo(AuthResult.InvalidCredentials)
        }
        val fifth = authManager.authenticateLaunch("9876".toCharArray())
        assertThat(fifth).isInstanceOf(AuthResult.Throttled::class.java)
        assertThat((fifth as AuthResult.Throttled).remainingSeconds).isEqualTo(15L)

        // Even correct PIN is blocked while throttled
        assertThat(authManager.authenticateLaunch("1111".toCharArray()))
            .isInstanceOf(AuthResult.Throttled::class.java)

        // Advance time past lockout
        timeProvider.advanceSeconds(16)
        val afterCooldown = authManager.authenticateLaunch("1111".toCharArray())
        assertThat(afterCooldown).isInstanceOf(AuthResult.LaunchAuthenticated::class.java)
    }

    @Test
    fun vaultLock_andInactivityTimeout_andBackgrounding_revokeCapabilities() = runTest {
        registerDefaultFourCredentials()
        val cap = (authManager.unlockVault("4444".toCharArray()) as AuthResult.VaultUnlocked).capability

        // Valid capability works
        val keyLen = sessionManager.withAuthorizedVaultKey(cap) { it.size }
        assertThat(keyLen).isEqualTo(32)

        // Advance past default 120s inactivity timeout
        timeProvider.advanceSeconds(121)
        assertThat(sessionManager.enforceInactivityTimeout()).isTrue()
        assertThat(sessionManager.vaultSessionState.value).isEqualTo(VaultSessionState.Locked)
        assertThat(cap.isRevoked).isTrue()

        var staleRejected = false
        try {
            sessionManager.withAuthorizedVaultKey(cap) { }
        } catch (_: VaultLockedException) {
            staleRejected = true
        }
        assertThat(staleRejected).isTrue()

        // Re-unlock then trigger background lock
        val cap2 = (authManager.unlockVault("4444".toCharArray()) as AuthResult.VaultUnlocked).capability
        sessionManager.onAppBackgrounded(vaultLockOnBackground = true)
        assertThat(cap2.isRevoked).isTrue()
        assertThat(sessionManager.vaultSessionState.value).isEqualTo(VaultSessionState.Locked)
        // App session remains cleanly isolated from vault lock until explicitly ended
        sessionManager.lockAllSessions("test_end")
        assertThat(sessionManager.appSessionState.value).isEqualTo(AppSessionState.Unauthenticated)
    }

    @Test
    fun vaultPasswordRotation_updatesCredentialAndRejectsOldPassword() = runTest {
        registerDefaultFourCredentials()

        val wrongOld = authManager.rotateVaultPassword(
            "0000".toCharArray(),
            "9999".toCharArray()
        )
        assertThat(wrongOld).isEqualTo(CredentialRegistrationResult.CurrentPasswordMismatch)

        val ok = authManager.rotateVaultPassword(
            "4444".toCharArray(),
            "9999".toCharArray()
        )
        assertThat(ok).isEqualTo(CredentialRegistrationResult.Success)

        assertThat(authManager.unlockVault("4444".toCharArray()))
            .isEqualTo(AuthResult.InvalidCredentials)
        assertThat(authManager.unlockVault("9999".toCharArray()))
            .isInstanceOf(AuthResult.VaultUnlocked::class.java)
    }
}
