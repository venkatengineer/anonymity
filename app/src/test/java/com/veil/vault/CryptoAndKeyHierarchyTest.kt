package com.veil.vault

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.veil.vault.core.crypto.AesGcmCipher
import com.veil.vault.core.crypto.Argon2Params
import com.veil.vault.core.crypto.AuthenticationTagMismatchException
import com.veil.vault.core.crypto.BouncyCastleArgon2KeyDerivator
import com.veil.vault.core.crypto.InvalidEnvelopeException
import com.veil.vault.core.crypto.KeyDestroyedException
import com.veil.vault.core.crypto.KeyHierarchyManager
import com.veil.vault.core.crypto.MemoryCleaner
import com.veil.vault.core.crypto.VeilEncryptedEnvelope
import com.veil.vault.core.database.VeilDatabase
import com.veil.vault.testutil.InMemoryRootKeyStore
import com.veil.vault.testutil.createInMemoryVeilDatabase
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.charset.StandardCharsets
import javax.inject.Provider

@RunWith(RobolectricTestRunner::class)
class CryptoAndKeyHierarchyTest {

    private lateinit var db: VeilDatabase
    private lateinit var aesGcmCipher: AesGcmCipher
    private lateinit var rootKeyStore: InMemoryRootKeyStore
    private lateinit var keyHierarchy: KeyHierarchyManager

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = createInMemoryVeilDatabase(context)
        aesGcmCipher = AesGcmCipher()
        rootKeyStore = InMemoryRootKeyStore(aesGcmCipher)
        keyHierarchy = KeyHierarchyManager(
            rootKeyStore = rootKeyStore,
            aesGcmCipher = aesGcmCipher,
            keyRegistryDaoProvider = Provider { db.keyRegistryDao() }
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun argon2id_productionProfile_derivesDeterministicKeyAndUniqueSaltsDiffer() {
        val derivator = BouncyCastleArgon2KeyDerivator(Argon2Params())
        val salt1 = aesGcmCipher.generateRandomBytes(32)
        val salt2 = aesGcmCipher.generateRandomBytes(32)

        val d1a = derivator.deriveMasterMaterial("correct-horse-battery".toCharArray(), salt1)
        val d1b = derivator.deriveMasterMaterial("correct-horse-battery".toCharArray(), salt1)
        val d2 = derivator.deriveMasterMaterial("correct-horse-battery".toCharArray(), salt2)

        assertThat(d1a).hasLength(32)
        assertThat(derivator.constantTimeEquals(d1a, d1b)).isTrue()
        assertThat(derivator.constantTimeEquals(d1a, d2)).isFalse()

        val wrong = derivator.deriveMasterMaterial("wrong-password".toCharArray(), salt1)
        assertThat(derivator.constantTimeEquals(d1a, wrong)).isFalse()
    }

    @Test
    fun aesGcm_encryptDecryptRoundtrip_andTamperingRejected() {
        val key = aesGcmCipher.generateRandomKey256()
        val plaintext = "Highly confidential note content".toByteArray(StandardCharsets.UTF_8)
        val aad = "item-123|NOTE|v1".toByteArray(StandardCharsets.UTF_8)

        val envelope = aesGcmCipher.encrypt(key, plaintext, aad)
        val decrypted = aesGcmCipher.decrypt(key, envelope, aad)
        assertThat(decrypted).isEqualTo(plaintext)

        // Tamper ciphertext byte
        val tamperedCipher = envelope.ciphertextWithTag.copyOf()
        tamperedCipher[0] = (tamperedCipher[0].toInt() xor 0xFF).toByte()
        val tamperedEnv = VeilEncryptedEnvelope(envelope.version, envelope.nonce, tamperedCipher)

        var tagRejected = false
        try {
            aesGcmCipher.decrypt(key, tamperedEnv, aad)
        } catch (_: AuthenticationTagMismatchException) {
            tagRejected = true
        }
        assertThat(tagRejected).isTrue()

        // Tamper AAD
        var aadRejected = false
        try {
            aesGcmCipher.decrypt(key, envelope, "tampered-aad".toByteArray(StandardCharsets.UTF_8))
        } catch (_: AuthenticationTagMismatchException) {
            aadRejected = true
        }
        assertThat(aadRejected).isTrue()

        // Wrong key rejected
        val wrongKey = aesGcmCipher.generateRandomKey256()
        var wrongKeyRejected = false
        try {
            aesGcmCipher.decrypt(wrongKey, envelope, aad)
        } catch (_: AuthenticationTagMismatchException) {
            wrongKeyRejected = true
        }
        assertThat(wrongKeyRejected).isTrue()
    }

    @Test
    fun aesGcm_nonceUniquenessAcrossManyOperations() {
        val key = aesGcmCipher.generateRandomKey256()
        val payload = "same-plaintext".toByteArray(StandardCharsets.UTF_8)
        val nonces = HashSet<String>()
        repeat(500) {
            val env = aesGcmCipher.encrypt(key, payload)
            assertThat(env.nonce).hasLength(12)
            nonces.add(env.nonce.joinToString(",") { it.toString() })
        }
        assertThat(nonces).hasSize(500)
    }

    @Test
    fun corruptedEnvelopeBytes_rejectedCleanly() {
        var failedShort = false
        try {
            VeilEncryptedEnvelope.fromBytes(byteArrayOf(1, 2, 3))
        } catch (_: InvalidEnvelopeException) {
            failedShort = true
        }
        assertThat(failedShort).isTrue()

        val valid = aesGcmCipher.encrypt(aesGcmCipher.generateRandomKey256(), "abc".toByteArray()).toBytes()
        valid[0] = 'X'.code.toByte()
        var failedMagic = false
        try {
            VeilEncryptedEnvelope.fromBytes(valid)
        } catch (_: InvalidEnvelopeException) {
            failedMagic = true
        }
        assertThat(failedMagic).isTrue()
    }

    @Test
    fun keyHierarchy_vaultMasterKeyIsolation_rotation_andDestruction() = runTest {
        val kek1 = aesGcmCipher.generateRandomKey256()
        val wrongKek = aesGcmCipher.generateRandomKey256()

        keyHierarchy.createVaultMasterKey("vmk_1", kek1)
        val vmk = keyHierarchy.unlockVaultMasterKey(kek1)
        assertThat(vmk).hasLength(32)

        // Wrong Vault KEK cannot unwrap VMK even with ARK intact
        var wrongKekRejected = false
        try {
            keyHierarchy.unlockVaultMasterKey(wrongKek)
        } catch (_: AuthenticationTagMismatchException) {
            wrongKekRejected = true
        }
        assertThat(wrongKekRejected).isTrue()

        // Wrap a DEK under VMK
        val wrappedDek = keyHierarchy.generateAndWrapDek(vmk, "note_1", "NOTE")

        // Rotate Vault KEK and ARK, then confirm DEK still unwraps cleanly
        val kek2 = aesGcmCipher.generateRandomKey256()
        keyHierarchy.rotateVaultPasswordWrapping(kek1, "vmk_2", kek2)
        keyHierarchy.rotateApplicationRootKey(kek2)

        val vmkAfterRotation = keyHierarchy.unlockVaultMasterKey(kek2)
        val unwrappedDek = keyHierarchy.unwrapDek(
            vmkAfterRotation,
            wrappedDek.wrappedDekBytes,
            "note_1",
            "NOTE",
            wrappedDek.encryptionVersion
        )
        assertThat(unwrappedDek).isEqualTo(wrappedDek.plaintextDek)

        // Destroy all keys (cryptographic erasure)
        keyHierarchy.destroyAllKeys()
        var destroyedCaught = false
        try {
            keyHierarchy.unlockVaultMasterKey(kek2)
        } catch (_: KeyDestroyedException) {
            destroyedCaught = true
        }
        assertThat(destroyedCaught).isTrue()
    }

    @Test
    fun memoryCleaner_zerosSensitiveArrays() {
        val secretBytes = byteArrayOf(1, 2, 3, 4, 5)
        val secretChars = charArrayOf('s', 'e', 'c', 'r', 'e', 't')
        MemoryCleaner.wipe(secretBytes)
        MemoryCleaner.wipeChars(secretChars)
        assertThat(secretBytes.all { it == 0.toByte() }).isTrue()
        assertThat(secretChars.all { it == '\u0000' }).isTrue()
    }
}
