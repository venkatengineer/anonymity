package com.veil.vault.testutil

import android.content.Context
import android.content.Intent
import androidx.room.Room
import com.veil.vault.core.crypto.AesGcmCipher
import com.veil.vault.core.crypto.KeyDestroyedException
import com.veil.vault.core.crypto.KeyHardwareBacking
import com.veil.vault.core.crypto.MemoryCleaner
import com.veil.vault.core.crypto.RootKeyStore
import com.veil.vault.core.crypto.VeilEncryptedEnvelope
import com.veil.vault.core.database.VeilDatabase
import com.veil.vault.core.security.TimeProvider
import com.veil.vault.core.vpn.VpnBackendAdapter
import com.veil.vault.core.vpn.VpnBackendStats
import com.wireguard.android.backend.Tunnel
import java.util.concurrent.ConcurrentHashMap

class InMemoryRootKeyStore(
    private val aesGcmCipher: AesGcmCipher = AesGcmCipher(),
    private val backing: KeyHardwareBacking = KeyHardwareBacking.TEE_OR_HARDWARE
) : RootKeyStore {

    private val keys = ConcurrentHashMap<String, ByteArray>()

    override fun ensureKey(alias: String): KeyHardwareBacking {
        keys.computeIfAbsent(alias) { aesGcmCipher.generateRandomKey256() }
        return backing
    }

    override fun getHardwareBacking(alias: String): KeyHardwareBacking {
        return if (keys.containsKey(alias)) backing else KeyHardwareBacking.SOFTWARE_OR_UNKNOWN
    }

    override fun hasKey(alias: String): Boolean = keys.containsKey(alias)

    override fun wrap(
        alias: String,
        plaintextKey: ByteArray,
        associatedData: ByteArray
    ): VeilEncryptedEnvelope {
        ensureKey(alias)
        val kek = keys[alias] ?: throw KeyDestroyedException()
        return aesGcmCipher.encrypt(kek, plaintextKey, associatedData)
    }

    override fun unwrap(
        alias: String,
        envelope: VeilEncryptedEnvelope,
        associatedData: ByteArray
    ): ByteArray {
        val kek = keys[alias] ?: throw KeyDestroyedException("Alias $alias destroyed.")
        return aesGcmCipher.decrypt(kek, envelope, associatedData)
    }

    override fun deleteKey(alias: String) {
        keys.remove(alias)?.let { MemoryCleaner.wipe(it) }
    }
}

class FakeTimeProvider(
    var wallClockMs: Long = 1_700_000_000_000L,
    var elapsedMs: Long = 10_000L
) : TimeProvider {
    override fun wallClockEpochMs(): Long = wallClockMs
    override fun elapsedRealtimeMs(): Long = elapsedMs

    fun advanceSeconds(seconds: Long) {
        wallClockMs += seconds * 1000L
        elapsedMs += seconds * 1000L
    }
}

class FakeVpnBackendAdapter : VpnBackendAdapter {
    var permissionIntent: Intent? = null
    var alwaysOn: Boolean = false
    var lockdown: Boolean = false
    var failNextConnect: Boolean = false
    var currentState: Tunnel.State = Tunnel.State.DOWN
    var lastConfig: String? = null
    var stats: VpnBackendStats = VpnBackendStats(1024L, 2048L, latestHandshakeEpochMs = 1_700_000_000_000L)
    var registeredAlwaysOnCallback: (() -> Unit)? = null

    override fun preparePermission(): Intent? = permissionIntent

    override fun setAlwaysOnCallback(callback: () -> Unit) {
        registeredAlwaysOnCallback = callback
    }

    override fun setState(tunnel: Tunnel, state: Tunnel.State, wgQuickConfig: String?): Tunnel.State {
        if (state == Tunnel.State.UP && failNextConnect) {
            throw IllegalStateException("Simulated WireGuard handshake failure.")
        }
        if (state == Tunnel.State.UP) {
            lastConfig = wgQuickConfig
        }
        currentState = state
        return state
    }

    override fun getState(tunnel: Tunnel): Tunnel.State = currentState
    override fun getStats(tunnel: Tunnel): VpnBackendStats = stats
    override fun isAlwaysOn(): Boolean = alwaysOn
    override fun isLockdownEnabled(): Boolean = lockdown
}

fun createInMemoryVeilDatabase(context: Context): VeilDatabase {
    return Room.inMemoryDatabaseBuilder(context, VeilDatabase::class.java)
        .allowMainThreadQueries()
        .build()
}
