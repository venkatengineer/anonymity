package com.veil.vault.core.vpn

import android.content.Intent
import com.veil.vault.core.security.SecurityAuditLogger
import com.veil.vault.domain.repository.VpnPermissionManager
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AndroidVpnPermissionManager @Inject constructor(
    private val backend: VpnBackendAdapter
) : VpnPermissionManager {

    override fun isPermissionGranted(): Boolean {
        val granted = try {
            backend.preparePermission() == null
        } catch (_: Exception) {
            false
        }
        return granted
    }

    override fun prepareVpnPermissionIntent(): Intent? {
        val intent = backend.preparePermission()
        SecurityAuditLogger.event("VPNPerm", "VpnService.prepare granted=${intent == null}")
        return intent
    }
}
