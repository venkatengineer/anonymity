package com.veil.vault.core.authentication

import com.veil.vault.core.crypto.AesGcmCipher
import com.veil.vault.core.crypto.Argon2Params
import com.veil.vault.core.crypto.CryptoConstants
import com.veil.vault.core.crypto.KeyHierarchyManager
import com.veil.vault.core.crypto.MemoryCleaner
import com.veil.vault.core.crypto.PasswordKeyDerivator
import com.veil.vault.core.database.dao.CredentialDao
import com.veil.vault.core.database.dao.SecurityConfigDao
import com.veil.vault.core.database.entities.CredentialEntity
import com.veil.vault.core.database.entities.CredentialType
import com.veil.vault.core.database.entities.SecurityConfigEntity
import com.veil.vault.core.security.SecurityAuditLogger
import com.veil.vault.core.security.TimeProvider
import com.veil.vault.core.session.LaunchRoute
import com.veil.vault.core.session.SessionManager
import com.veil.vault.core.wipe.WipeStateStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton
import kotlin.math.min
import kotlin.math.pow

/**
 * Manages registration, verification, throttling, and key-unwrapping for all four
 * independent credentials (BROWSER, GAME, WIPE, VAULT).
 */
@Singleton
class AuthManager(
    private val credentialDaoProvider: Provider<CredentialDao>,
    private val securityConfigDaoProvider: Provider<SecurityConfigDao>,
    private val passwordKeyDerivator: PasswordKeyDerivator,
    private val aesGcmCipher: AesGcmCipher,
    private val keyHierarchyManager: KeyHierarchyManager,
    private val sessionManager: SessionManager,
    private val wipeStateStore: WipeStateStore,
    private val timeProvider: TimeProvider,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default
) {
    @Inject
    constructor(
        credentialDaoProvider: Provider<CredentialDao>,
        securityConfigDaoProvider: Provider<SecurityConfigDao>,
        passwordKeyDerivator: PasswordKeyDerivator,
        aesGcmCipher: AesGcmCipher,
        keyHierarchyManager: KeyHierarchyManager,
        sessionManager: SessionManager,
        wipeStateStore: WipeStateStore,
        timeProvider: TimeProvider
    ) : this(
        credentialDaoProvider = credentialDaoProvider,
        securityConfigDaoProvider = securityConfigDaoProvider,
        passwordKeyDerivator = passwordKeyDerivator,
        aesGcmCipher = aesGcmCipher,
        keyHierarchyManager = keyHierarchyManager,
        sessionManager = sessionManager,
        wipeStateStore = wipeStateStore,
        timeProvider = timeProvider,
        computeDispatcher = Dispatchers.Default
    )

    private val credentialDao: CredentialDao
        get() = credentialDaoProvider.get()

    private val securityConfigDao: SecurityConfigDao
        get() = securityConfigDaoProvider.get()

    private val authMutex = Mutex()

    fun observeSetupStatus(): Flow<CredentialSetupStatus> {
        return credentialDao.observeRegisteredTypes().map { types ->
            val set = types.toSet()
            CredentialSetupStatus(
                isSetupComplete = set.containsAll(CredentialType.entries),
                registeredTypes = set
            )
        }
    }

    suspend fun getSetupStatus(): CredentialSetupStatus = withContext(computeDispatcher) {
        val set = credentialDao.getAll().map { it.credentialType }.toSet()
        CredentialSetupStatus(
            isSetupComplete = set.containsAll(CredentialType.entries),
            registeredTypes = set
        )
    }

    suspend fun registerCredential(
        type: CredentialType,
        password: CharArray
    ): CredentialRegistrationResult = authMutex.withLock {
        withContext(computeDispatcher) {
            try {
                if (wipeStateStore.isWipePending()) {
                    return@withContext CredentialRegistrationResult.WipeInProgress
                }
                if (!isValidFourDigitPin(password)) {
                    return@withContext CredentialRegistrationResult.InvalidPinFormat(PIN_LENGTH)
                }

                // Prevent duplicate passwords across credential types (especially BROWSER/GAME vs VAULT)
                val existingAll = credentialDao.getAll()
                for (other in existingAll) {
                    if (other.credentialType != type && matchesCredential(password, other)) {
                        return@withContext CredentialRegistrationResult.DuplicatePasswordNotAllowed
                    }
                }

                val credentialId = "cred_${type.name.lowercase()}_${UUID.randomUUID()}"
                val salt = aesGcmCipher.generateRandomBytes(CryptoConstants.SALT_SIZE_BYTES)
                val params = passwordKeyDerivator.defaultParams
                val masterMaterial = passwordKeyDerivator.deriveMasterMaterial(password, salt, params)
                var vaultKek: ByteArray? = null

                try {
                    val verifier = passwordKeyDerivator.deriveAuthVerifier(
                        masterMaterial = masterMaterial,
                        credentialTypeName = type.name,
                        credentialId = credentialId
                    )

                    if (type == CredentialType.VAULT) {
                        val existingVmk = keyHierarchyManager.getLatestVaultMasterKeyEntry()
                        val existingCred = credentialDao.getByType(CredentialType.VAULT)
                        if (existingVmk != null && existingCred != null) {
                            return@withContext CredentialRegistrationResult.CurrentPasswordMismatch
                        }
                        val vaultKeyId = "vmk_${UUID.randomUUID()}"
                        vaultKek = passwordKeyDerivator.deriveVaultKek(masterMaterial, vaultKeyId)
                        keyHierarchyManager.createVaultMasterKey(vaultKeyId, vaultKek)
                    } else {
                        keyHierarchyManager.ensureApplicationRootKey()
                    }

                    credentialDao.upsert(
                        CredentialEntity(
                            credentialId = credentialId,
                            credentialType = type,
                            salt = salt,
                            passwordVerifier = verifier,
                            kdfParameters = params.serialize(),
                            createdAt = timeProvider.wallClockEpochMs()
                        )
                    )
                    ensureSecurityConfigInitialized()
                    SecurityAuditLogger.event("Auth", "Credential registered for role=${type.name}")
                    CredentialRegistrationResult.Success
                } finally {
                    MemoryCleaner.wipe(masterMaterial, vaultKek)
                }
            } finally {
                MemoryCleaner.wipeChars(password)
            }
        }
    }

    suspend fun rotateVaultPassword(
        currentPassword: CharArray,
        newPassword: CharArray
    ): CredentialRegistrationResult = authMutex.withLock {
        withContext(computeDispatcher) {
            try {
                if (wipeStateStore.isWipePending()) {
                    return@withContext CredentialRegistrationResult.WipeInProgress
                }
                if (!isValidFourDigitPin(newPassword)) {
                    return@withContext CredentialRegistrationResult.InvalidPinFormat(PIN_LENGTH)
                }

                val existingVault = credentialDao.getByType(CredentialType.VAULT)
                    ?: return@withContext CredentialRegistrationResult.CurrentPasswordMismatch

                val existingAll = credentialDao.getAll()
                for (other in existingAll) {
                    if (other.credentialType != CredentialType.VAULT && matchesCredential(newPassword, other)) {
                        return@withContext CredentialRegistrationResult.DuplicatePasswordNotAllowed
                    }
                }

                val oldParams = Argon2Params.deserialize(existingVault.kdfParameters)
                val oldMaster = passwordKeyDerivator.deriveMasterMaterial(currentPassword, existingVault.salt, oldParams)
                var oldKek: ByteArray? = null
                var newMaster: ByteArray? = null
                var newKek: ByteArray? = null

                try {
                    val expectedVerifier = passwordKeyDerivator.deriveAuthVerifier(
                        oldMaster,
                        CredentialType.VAULT.name,
                        existingVault.credentialId
                    )
                    if (!passwordKeyDerivator.constantTimeEquals(existingVault.passwordVerifier, expectedVerifier)) {
                        return@withContext CredentialRegistrationResult.CurrentPasswordMismatch
                    }

                    val existingVmk = keyHierarchyManager.getLatestVaultMasterKeyEntry()
                    val newCredId = "cred_vault_${UUID.randomUUID()}"
                    val newSalt = aesGcmCipher.generateRandomBytes(CryptoConstants.SALT_SIZE_BYTES)
                    val newParams = passwordKeyDerivator.defaultParams
                    newMaster = passwordKeyDerivator.deriveMasterMaterial(newPassword, newSalt, newParams)
                    val newVerifier = passwordKeyDerivator.deriveAuthVerifier(
                        newMaster,
                        CredentialType.VAULT.name,
                        newCredId
                    )
                    val newVmkKeyId = "vmk_${UUID.randomUUID()}"
                    newKek = passwordKeyDerivator.deriveVaultKek(newMaster, newVmkKeyId)

                    if (existingVmk != null) {
                        oldKek = passwordKeyDerivator.deriveVaultKek(oldMaster, existingVmk.keyId)
                        keyHierarchyManager.rotateVaultPasswordWrapping(oldKek, newVmkKeyId, newKek)
                    } else {
                        keyHierarchyManager.createVaultMasterKey(newVmkKeyId, newKek)
                    }

                    credentialDao.upsert(
                        CredentialEntity(
                            credentialId = newCredId,
                            credentialType = CredentialType.VAULT,
                            salt = newSalt,
                            passwordVerifier = newVerifier,
                            kdfParameters = newParams.serialize(),
                            createdAt = timeProvider.wallClockEpochMs()
                        )
                    )
                    SecurityAuditLogger.event("Auth", "Vault password rotated cleanly")
                    CredentialRegistrationResult.Success
                } finally {
                    MemoryCleaner.wipe(oldMaster, oldKek, newMaster, newKek)
                }
            } finally {
                MemoryCleaner.wipeChars(currentPassword, newPassword)
            }
        }
    }

    /**
     * Authenticates a 4-digit numeric PIN entered from the hidden numpad.
     * Evaluates all four credential slots in constant work without short-circuiting:
     * - BROWSER -> opens private browser (Vault stays locked)
     * - GAME -> returns to decoy game (Vault stays locked)
     * - WIPE -> activates emergency wipe
     * - VAULT -> independently verifies Vault credential and unwraps VMK
     */
    suspend fun authenticatePinEntry(pin: CharArray): AuthResult = authMutex.withLock {
        withContext(computeDispatcher) {
            try {
                if (wipeStateStore.isWipePending()) {
                    return@withContext AuthResult.WipeInProgress
                }
                if (!isValidFourDigitPin(pin)) {
                    return@withContext AuthResult.InvalidCredentials
                }

                val config = ensureSecurityConfigInitialized()
                val now = timeProvider.wallClockEpochMs()
                val activeLockoutUntil = maxOf(config.lockoutUntilEpochMs, config.vaultLockoutUntilEpochMs)
                if (activeLockoutUntil > now) {
                    val remainingSec = ((activeLockoutUntil - now) + 999L) / 1000L
                    return@withContext AuthResult.Throttled(remainingSec)
                }

                val storedByType = credentialDao.getAll().associateBy { it.credentialType }
                var matchedType: CredentialType? = null
                var matchedVaultMaster: ByteArray? = null
                var matchedVaultCred: CredentialEntity? = null

                for (type in CredentialType.entries) {
                    val cred = storedByType[type]
                    if (cred != null) {
                        val params = Argon2Params.deserialize(cred.kdfParameters)
                        val master = passwordKeyDerivator.deriveMasterMaterial(pin, cred.salt, params)
                        val computed = passwordKeyDerivator.deriveAuthVerifier(
                            masterMaterial = master,
                            credentialTypeName = cred.credentialType.name,
                            credentialId = cred.credentialId
                        )
                        val isMatch = passwordKeyDerivator.constantTimeEquals(cred.passwordVerifier, computed)
                        if (isMatch && matchedType == null) {
                            matchedType = type
                            if (type == CredentialType.VAULT) {
                                matchedVaultMaster = master
                                matchedVaultCred = cred
                            } else {
                                MemoryCleaner.wipe(master)
                            }
                        } else {
                            MemoryCleaner.wipe(master)
                        }
                    } else {
                        val dummyDerived = passwordKeyDerivator.deriveMasterMaterial(
                            pin,
                            DUMMY_SALT,
                            passwordKeyDerivator.defaultParams
                        )
                        try {
                            passwordKeyDerivator.constantTimeEquals(DUMMY_VERIFIER, dummyDerived)
                        } finally {
                            MemoryCleaner.wipe(dummyDerived)
                        }
                    }
                }

                if (matchedType == CredentialType.VAULT && matchedVaultMaster != null && matchedVaultCred != null) {
                    var vaultKek: ByteArray? = null
                    var unwrappedVmk: ByteArray? = null
                    return@withContext try {
                        val vmkEntry = keyHierarchyManager.getLatestVaultMasterKeyEntry()
                            ?: return@withContext AuthResult.InvalidCredentials
                        vaultKek = passwordKeyDerivator.deriveVaultKek(matchedVaultMaster, vmkEntry.keyId)
                        unwrappedVmk = keyHierarchyManager.unlockVaultMasterKey(vaultKek)
                        securityConfigDao.upsert(
                            config.copy(
                                failedAttemptsCount = 0,
                                lockoutUntilEpochMs = 0L,
                                vaultFailedAttemptsCount = 0,
                                vaultLockoutUntilEpochMs = 0L
                            )
                        )
                        val capability = sessionManager.unlockVault(
                            rawVaultMasterKey = unwrappedVmk,
                            autoLockTimeoutSeconds = config.autoLockTimeoutSeconds
                        )
                        AuthResult.VaultUnlocked(capability)
                    } finally {
                        MemoryCleaner.wipe(matchedVaultMaster, vaultKek, unwrappedVmk)
                    }
                } else if (matchedType != null) {
                    MemoryCleaner.wipe(matchedVaultMaster)
                    securityConfigDao.upsert(
                        config.copy(failedAttemptsCount = 0, lockoutUntilEpochMs = 0L)
                    )
                    val route = when (matchedType) {
                        CredentialType.BROWSER -> LaunchRoute.BROWSER
                        CredentialType.GAME -> LaunchRoute.GAME
                        CredentialType.WIPE -> LaunchRoute.WIPE_REQUESTED
                        CredentialType.VAULT -> error("Unreachable")
                    }
                    val token = sessionManager.startAppSession(route)
                    return@withContext AuthResult.LaunchAuthenticated(route, token)
                }

                val newFailures = config.failedAttemptsCount + 1
                val lockoutUntil = computeLockoutUntil(
                    nowEpochMs = now,
                    failedCount = newFailures,
                    maxFailedAttempts = config.maxFailedAttempts,
                    baseLockoutSeconds = config.baseLockoutSeconds
                )
                securityConfigDao.upsert(
                    config.copy(failedAttemptsCount = newFailures, lockoutUntilEpochMs = lockoutUntil)
                )
                SecurityAuditLogger.warn("Auth", "Numpad authentication failed (count=$newFailures)")
                if (lockoutUntil > now) {
                    AuthResult.Throttled(((lockoutUntil - now) + 999L) / 1000L)
                } else {
                    AuthResult.InvalidCredentials
                }
            } finally {
                MemoryCleaner.wipeChars(pin)
            }
        }
    }

    /**
     * Authenticates one of the three launch credentials (BROWSER, GAME, WIPE).
     * Never checks or unlocks the VAULT credential and never leaks which credential exists.
     */
    suspend fun authenticateLaunch(password: CharArray): AuthResult = authMutex.withLock {
        withContext(computeDispatcher) {
            try {
                if (wipeStateStore.isWipePending()) {
                    return@withContext AuthResult.WipeInProgress
                }
                if (password.isEmpty()) {
                    return@withContext AuthResult.InvalidCredentials
                }

                val config = ensureSecurityConfigInitialized()
                val now = timeProvider.wallClockEpochMs()
                if (config.lockoutUntilEpochMs > now) {
                    val remainingSec = ((config.lockoutUntilEpochMs - now) + 999L) / 1000L
                    return@withContext AuthResult.Throttled(remainingSec)
                }

                val launchTypes = listOf(CredentialType.BROWSER, CredentialType.GAME, CredentialType.WIPE)
                val storedByType = credentialDao.getAll()
                    .filter { it.credentialType != CredentialType.VAULT }
                    .associateBy { it.credentialType }

                var matchedType: CredentialType? = null
                val dummySalt = DUMMY_SALT
                val dummyVerifier = DUMMY_VERIFIER

                // Constant-work evaluation across all 3 launch slots (no short-circuiting)
                for (type in launchTypes) {
                    val cred = storedByType[type]
                    if (cred != null) {
                        val isMatch = matchesCredential(password, cred)
                        if (isMatch && matchedType == null) {
                            matchedType = type
                        }
                    } else {
                        val dummyDerived = passwordKeyDerivator.deriveMasterMaterial(
                            password,
                            dummySalt,
                            passwordKeyDerivator.defaultParams
                        )
                        try {
                            passwordKeyDerivator.constantTimeEquals(dummyVerifier, dummyDerived)
                        } finally {
                            MemoryCleaner.wipe(dummyDerived)
                        }
                    }
                }

                if (matchedType != null) {
                    securityConfigDao.upsert(
                        config.copy(failedAttemptsCount = 0, lockoutUntilEpochMs = 0L)
                    )
                    val route = when (matchedType) {
                        CredentialType.BROWSER -> LaunchRoute.BROWSER
                        CredentialType.GAME -> LaunchRoute.GAME
                        CredentialType.WIPE -> LaunchRoute.WIPE_REQUESTED
                        CredentialType.VAULT -> error("Unreachable: VAULT excluded from launch auth")
                    }
                    val token = sessionManager.startAppSession(route)
                    return@withContext AuthResult.LaunchAuthenticated(route, token)
                }

                val newFailures = config.failedAttemptsCount + 1
                val lockoutUntil = computeLockoutUntil(
                    nowEpochMs = now,
                    failedCount = newFailures,
                    maxFailedAttempts = config.maxFailedAttempts,
                    baseLockoutSeconds = config.baseLockoutSeconds
                )
                securityConfigDao.upsert(
                    config.copy(failedAttemptsCount = newFailures, lockoutUntilEpochMs = lockoutUntil)
                )
                SecurityAuditLogger.warn("Auth", "Launch authentication failed (count=$newFailures)")
                if (lockoutUntil > now) {
                    AuthResult.Throttled(((lockoutUntil - now) + 999L) / 1000L)
                } else {
                    AuthResult.InvalidCredentials
                }
            } finally {
                MemoryCleaner.wipeChars(password)
            }
        }
    }

    /**
     * Independent Vault unlock authentication.
     * Launch credentials (BROWSER, GAME, WIPE) can NEVER satisfy this check.
     */
    suspend fun unlockVault(password: CharArray): AuthResult = authMutex.withLock {
        withContext(computeDispatcher) {
            try {
                if (wipeStateStore.isWipePending()) {
                    return@withContext AuthResult.WipeInProgress
                }
                if (password.isEmpty()) {
                    return@withContext AuthResult.InvalidCredentials
                }

                val config = ensureSecurityConfigInitialized()
                val now = timeProvider.wallClockEpochMs()
                if (config.vaultLockoutUntilEpochMs > now) {
                    val remainingSec = ((config.vaultLockoutUntilEpochMs - now) + 999L) / 1000L
                    return@withContext AuthResult.Throttled(remainingSec)
                }

                val vaultCred = credentialDao.getByType(CredentialType.VAULT)
                if (vaultCred == null) {
                    // Do constant-work dummy derivation so absence isn't timing-leaked
                    val dummy = passwordKeyDerivator.deriveMasterMaterial(
                        password,
                        DUMMY_SALT,
                        passwordKeyDerivator.defaultParams
                    )
                    MemoryCleaner.wipe(dummy)
                    return@withContext AuthResult.InvalidCredentials
                }

                val params = Argon2Params.deserialize(vaultCred.kdfParameters)
                val masterMaterial = passwordKeyDerivator.deriveMasterMaterial(password, vaultCred.salt, params)
                var vaultKek: ByteArray? = null
                var unwrappedVmk: ByteArray? = null

                try {
                    val computedVerifier = passwordKeyDerivator.deriveAuthVerifier(
                        masterMaterial = masterMaterial,
                        credentialTypeName = CredentialType.VAULT.name,
                        credentialId = vaultCred.credentialId
                    )
                    val verifierOk = passwordKeyDerivator.constantTimeEquals(
                        vaultCred.passwordVerifier,
                        computedVerifier
                    )
                    if (!verifierOk) {
                        val newFailures = config.vaultFailedAttemptsCount + 1
                        val lockoutUntil = computeLockoutUntil(
                            nowEpochMs = now,
                            failedCount = newFailures,
                            maxFailedAttempts = config.maxFailedAttempts,
                            baseLockoutSeconds = config.baseLockoutSeconds
                        )
                        securityConfigDao.upsert(
                            config.copy(
                                vaultFailedAttemptsCount = newFailures,
                                vaultLockoutUntilEpochMs = lockoutUntil
                            )
                        )
                        SecurityAuditLogger.warn("Auth", "Vault unlock rejected (count=$newFailures)")
                        return@withContext if (lockoutUntil > now) {
                            AuthResult.Throttled(((lockoutUntil - now) + 999L) / 1000L)
                        } else {
                            AuthResult.InvalidCredentials
                        }
                    }

                    val vmkEntry = keyHierarchyManager.getLatestVaultMasterKeyEntry()
                        ?: return@withContext AuthResult.InvalidCredentials
                    vaultKek = passwordKeyDerivator.deriveVaultKek(masterMaterial, vmkEntry.keyId)
                    unwrappedVmk = keyHierarchyManager.unlockVaultMasterKey(vaultKek)

                    securityConfigDao.upsert(
                        config.copy(vaultFailedAttemptsCount = 0, vaultLockoutUntilEpochMs = 0L)
                    )
                    val capability = sessionManager.unlockVault(
                        rawVaultMasterKey = unwrappedVmk,
                        autoLockTimeoutSeconds = config.autoLockTimeoutSeconds
                    )
                    AuthResult.VaultUnlocked(capability)
                } finally {
                    MemoryCleaner.wipe(masterMaterial, vaultKek, unwrappedVmk)
                }
            } finally {
                MemoryCleaner.wipeChars(password)
            }
        }
    }

    private fun matchesCredential(password: CharArray, cred: CredentialEntity): Boolean {
        val params = Argon2Params.deserialize(cred.kdfParameters)
        val masterMaterial = passwordKeyDerivator.deriveMasterMaterial(password, cred.salt, params)
        return try {
            val computed = passwordKeyDerivator.deriveAuthVerifier(
                masterMaterial = masterMaterial,
                credentialTypeName = cred.credentialType.name,
                credentialId = cred.credentialId
            )
            passwordKeyDerivator.constantTimeEquals(cred.passwordVerifier, computed)
        } finally {
            MemoryCleaner.wipe(masterMaterial)
        }
    }

    private suspend fun ensureSecurityConfigInitialized(): SecurityConfigEntity {
        return securityConfigDao.get() ?: SecurityConfigEntity().also {
            securityConfigDao.upsert(it)
        }
    }

    private fun computeLockoutUntil(
        nowEpochMs: Long,
        failedCount: Int,
        maxFailedAttempts: Int,
        baseLockoutSeconds: Long
    ): Long {
        if (failedCount < maxFailedAttempts || baseLockoutSeconds <= 0L) {
            return 0L
        }
        val exponent = min(failedCount - maxFailedAttempts, 6)
        val delaySeconds = min(
            (baseLockoutSeconds * 2.0.pow(exponent.toDouble())).toLong(),
            MAX_LOCKOUT_SECONDS
        )
        return nowEpochMs + delaySeconds * 1000L
    }

    private fun isValidFourDigitPin(pin: CharArray): Boolean {
        return pin.size == PIN_LENGTH && pin.all { it in '0'..'9' }
    }

    companion object {
        const val PIN_LENGTH = 4
        const val MIN_PASSWORD_LENGTH = 4
        private const val MAX_LOCKOUT_SECONDS = 1800L
        private val DUMMY_SALT = ByteArray(32) { (it + 17).toByte() }
        private val DUMMY_VERIFIER = ByteArray(32) { 0x5A.toByte() }
    }
}
