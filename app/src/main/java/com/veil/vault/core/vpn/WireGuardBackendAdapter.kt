package com.veil.vault.core.vpn

import android.content.Context
import android.content.Intent
import android.net.VpnService
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.BufferedReader
import java.io.StringReader
import javax.inject.Inject
import javax.inject.Singleton

data class VpnBackendStats(
    val rxBytes: Long,
    val txBytes: Long,
    val latestHandshakeEpochMs: Long = 0L
)

interface VpnBackendAdapter {
    fun preparePermission(): Intent?
    fun setAlwaysOnCallback(callback: () -> Unit)
    fun setState(tunnel: Tunnel, state: Tunnel.State, wgQuickConfig: String?): Tunnel.State
    fun getState(tunnel: Tunnel): Tunnel.State
    fun getStats(tunnel: Tunnel): VpnBackendStats
    fun isAlwaysOn(): Boolean
    fun isLockdownEnabled(): Boolean
}

@Singleton
class AndroidWireGuardBackendAdapter @Inject constructor(
    @ApplicationContext private val context: Context
) : VpnBackendAdapter {

    private val goBackend: GoBackend by lazy { GoBackend(context.applicationContext) }

    override fun preparePermission(): Intent? {
        return VpnService.prepare(context)
    }

    override fun setAlwaysOnCallback(callback: () -> Unit) {
        GoBackend.setAlwaysOnCallback { callback() }
    }

    override fun setState(tunnel: Tunnel, state: Tunnel.State, wgQuickConfig: String?): Tunnel.State {
        val parsed: Config? = wgQuickConfig?.let {
            Config.parse(BufferedReader(StringReader(it)))
        }
        return goBackend.setState(tunnel, state, parsed)
    }

    override fun getState(tunnel: Tunnel): Tunnel.State {
        return goBackend.getState(tunnel)
    }

    override fun getStats(tunnel: Tunnel): VpnBackendStats {
        val stats = goBackend.getStatistics(tunnel)
        var latestHandshake = 0L
        for (peerKey in stats.peers()) {
            val peerStats = stats.peer(peerKey)
            if (peerStats != null && peerStats.latestHandshakeEpochMillis() > latestHandshake) {
                latestHandshake = peerStats.latestHandshakeEpochMillis()
            }
        }
        return VpnBackendStats(
            rxBytes = stats.totalRx(),
            txBytes = stats.totalTx(),
            latestHandshakeEpochMs = latestHandshake
        )
    }

    override fun isAlwaysOn(): Boolean {
        return try {
            goBackend.isAlwaysOn
        } catch (_: Exception) {
            false
        }
    }

    override fun isLockdownEnabled(): Boolean {
        return try {
            goBackend.isLockdownEnabled
        } catch (_: Exception) {
            false
        }
    }
}
