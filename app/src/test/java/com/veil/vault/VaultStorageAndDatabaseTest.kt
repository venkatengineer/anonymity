package com.veil.vault

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.veil.vault.core.authentication.AuthManager
import com.veil.vault.core.authentication.AuthResult
import com.veil.vault.core.crypto.AesGcmCipher
import com.veil.vault.core.crypto.Argon2Params
import com.veil.vault.core.crypto.AuthenticationTagMismatchException
import com.veil.vault.core.crypto.BouncyCastleArgon2KeyDerivator
import com.veil.vault.core.crypto.KeyHierarchyManager
import com.veil.vault.core.database.DatabasePassphraseProvider
import com.veil.vault.core.database.VeilDatabase
import com.veil.vault.core.database.VeilDatabaseMigrations
import com.veil.vault.core.database.entities.CredentialType
import com.veil.vault.core.session.SessionManager
import com.veil.vault.core.session.VaultLockedException
import com.veil.vault.core.storage.EncryptedFileStorage
import com.veil.vault.core.wipe.WipeStateStore
import com.veil.vault.data.repository.VaultRepositoryImpl
import com.veil.vault.testutil.FakeTimeProvider
import com.veil.vault.testutil.InMemoryRootKeyStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.charset.StandardCharsets
import javax.inject.Provider

@RunWith(RobolectricTestRunner::class)
class VaultStorageAndDatabaseTest {

    private lateinit var context: Context
    private lateinit var db: VeilDatabase
    private lateinit var aes: AesGcmCipher
    private lateinit var rootKeyStore: InMemoryRootKeyStore
    private lateinit var fileStorage: EncryptedFileStorage
    private lateinit var sessionManager: SessionManager
    private lateinit var authManager: AuthManager
    private lateinit var vaultRepo: VaultRepositoryImpl
    private lateinit var timeProvider: FakeTimeProvider

    private val fastArgon2 = BouncyCastleArgon2KeyDerivator(
        Argon2Params(memoryKiB = 1024, iterations = 1, parallelism = 1, hashLengthBytes = 32)
    )

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase("test_persistent_veil.db")
        db = openPersistentTestDb()
        aes = AesGcmCipher()
        rootKeyStore = InMemoryRootKeyStore(aes)
        fileStorage = EncryptedFileStorage(context, aes).apply { wipeAllBlobs() }
        timeProvider = FakeTimeProvider()
        sessionManager = SessionManager(timeProvider)
        val wipeStore = WipeStateStore(context).apply { clearMarker() }
        val keyHierarchy = KeyHierarchyManager(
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
            wipeStateStore = wipeStore,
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
    }

    private fun openPersistentTestDb(): VeilDatabase {
        return Room.databaseBuilder(context, VeilDatabase::class.java, "test_persistent_veil.db")
            .allowMainThreadQueries()
            .addMigrations(*VeilDatabaseMigrations.ALL_MIGRATIONS)
            .fallbackToDestructiveMigration(false)
            .build()
    }

    @After
    fun tearDown() {
        fileStorage.wipeAllBlobs()
        db.close()
        context.deleteDatabase("test_persistent_veil.db")
    }

    @Test
    fun notesCrud_persistsEncryptedAcrossDbRestart_andNeverStoresPlaintext() = runTest {
        authManager.registerCredential(CredentialType.VAULT, "vault-master-pass".toCharArray())
        val cap1 = (authManager.unlockVault("vault-master-pass".toCharArray()) as AuthResult.VaultUnlocked).capability

        val created = vaultRepo.createNote(cap1, "Secret Title", "Top secret body 12345")
        val blobFile = File(context.filesDir, "vault_blobs/${created.itemId}.vblob")
        assertThat(blobFile.exists()).isTrue()

        // Verify raw file and raw Room row contain NO plaintext
        val rawDiskBytes = blobFile.readBytes()
        assertThat(String(rawDiskBytes, StandardCharsets.UTF_8)).doesNotContain("Top secret body 12345")
        val rawEntity = db.vaultItemDao().getById(created.itemId)!!
        assertThat(String(rawEntity.encryptedFilename, StandardCharsets.UTF_8)).doesNotContain("Secret Title")
        val firstNonce = rawEntity.nonce.copyOf()

        // Edit note -> must produce a fresh nonce
        vaultRepo.updateNote(cap1, created.itemId, "Updated Title", "Updated secret content")
        val updatedEntity = db.vaultItemDao().getById(created.itemId)!!
        assertThat(updatedEntity.nonce).isNotEqualTo(firstNonce)

        // Simulate app restart: lock session, close & reopen DB
        sessionManager.lockVault()
        db.close()
        db = openPersistentTestDb()

        // Old capability must fail even after DB reopen
        var lockedRejected = false
        try {
            vaultRepo.readNote(cap1, created.itemId)
        } catch (_: VaultLockedException) {
            lockedRejected = true
        }
        assertThat(lockedRejected).isTrue()

        // Re-unlock with Vault password and read note
        val cap2 = (authManager.unlockVault("vault-master-pass".toCharArray()) as AuthResult.VaultUnlocked).capability
        val readBack = vaultRepo.readNote(cap2, created.itemId)
        assertThat(readBack.title).isEqualTo("Updated Title")
        assertThat(readBack.content).isEqualTo("Updated secret content")

        // Delete note and verify blob + DB row removed
        vaultRepo.deleteNote(cap2, created.itemId)
        assertThat(blobFile.exists()).isFalse()
        assertThat(vaultRepo.listNotes(cap2)).isEmpty()
    }

    @Test
    fun photoImport_encryptsBytesWithoutPlaintextFiles_andSupportsDekRotation() = runTest {
        authManager.registerCredential(CredentialType.VAULT, "vault-photo-pass".toCharArray())
        val cap = (authManager.unlockVault("vault-photo-pass".toCharArray()) as AuthResult.VaultUnlocked).capability

        val fakePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 10, 20, 30, 40, 50)
        val summary = vaultRepo.importPhoto(cap, "passport.png", "image/png", fakePng.copyOf())

        // No descriptive filename or .png extension on disk
        val blobsDir = File(context.filesDir, "vault_blobs")
        val files = blobsDir.listFiles()?.map { it.name }.orEmpty()
        assertThat(files).containsExactly("${summary.itemId}.vblob")
        val nonDbCacheFiles = context.cacheDir.listFiles()
            ?.filterNot { it.name.endsWith(".db.lck") }
            .orEmpty()
        assertThat(nonDbCacheFiles).isEmpty()

        // Rotate item DEK and confirm photo still decrypts cleanly
        vaultRepo.rotateItemDek(cap, summary.itemId)
        val readBack = vaultRepo.readPhoto(cap, summary.itemId)
        assertThat(readBack.imageBytes).isEqualTo(fakePng)
        assertThat(readBack.displayLabel).isEqualTo("passport.png")

        vaultRepo.deletePhoto(cap, summary.itemId)
        assertThat(vaultRepo.listPhotos(cap)).isEmpty()
    }

    @Test
    fun corruptedEncryptedFile_rejectedOnRead() = runTest {
        authManager.registerCredential(CredentialType.VAULT, "vault-corrupt-pass".toCharArray())
        val cap = (authManager.unlockVault("vault-corrupt-pass".toCharArray()) as AuthResult.VaultUnlocked).capability

        val created = vaultRepo.createNote(cap, "Corrupt Me", "Original text")
        val blobFile = File(context.filesDir, "vault_blobs/${created.itemId}.vblob")
        val bytes = blobFile.readBytes()
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 0x01).toByte()
        blobFile.writeBytes(bytes)

        var rejected = false
        try {
            vaultRepo.readNote(cap, created.itemId)
        } catch (_: AuthenticationTagMismatchException) {
            rejected = true
        }
        assertThat(rejected).isTrue()
    }

    @Test
    fun databasePassphraseProvider_wrapsWithRootKeyStore_andWipesCleanly() {
        val provider = DatabasePassphraseProvider(context, rootKeyStore, aes)
        val pass1 = provider.obtainPassphraseBytes()
        val pass2 = provider.obtainPassphraseBytes()
        assertThat(pass1).hasLength(64)
        assertThat(pass1).isEqualTo(pass2)

        val wrappedFile = File(context.filesDir, "veil_keystore/db_key.bin")
        assertThat(wrappedFile.exists()).isTrue()

        provider.destroyDbKeyMaterial()
        assertThat(wrappedFile.exists()).isFalse()
        val pass3 = provider.obtainPassphraseBytes()
        assertThat(pass3).isNotEqualTo(pass1)
    }
}
