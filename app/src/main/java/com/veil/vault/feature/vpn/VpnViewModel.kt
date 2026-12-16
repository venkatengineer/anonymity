package com.veil.vault.feature.vpn

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.veil.vault.core.security.SystemDialogInFlightGuard
import com.veil.vault.core.vpn.FreeDnsResolver
import com.veil.vault.core.vpn.FreeDnsShieldStatus
import com.veil.vault.core.vpn.VeilFreeDnsVpnService
import com.veil.vault.domain.repository.SecuritySettingsRepository
import com.veil.vault.domain.repository.VpnManager
import com.veil.vault.domain.repository.VpnProfileInput
import com.veil.vault.domain.repository.VpnStatusSnapshot
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets
import javax.inject.Inject

@HiltViewModel
class VpnViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val vpnManager: VpnManager,
    private val settingsRepository: SecuritySettingsRepository,
    private val systemDialogGuard: SystemDialogInFlightGuard
) : ViewModel() {

    val status: StateFlow<VpnStatusSnapshot> = vpnManager.status
    val freeDnsStatus: StateFlow<FreeDnsShieldStatus> = VeilFreeDnsVpnService.shieldStatus

    private val _selectedFreeDnsResolver = MutableStateFlow(FreeDnsResolver.QUAD9)
    val selectedFreeDnsResolver: StateFlow<FreeDnsResolver> = _selectedFreeDnsResolver.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    init {
        viewModelScope.launch {
            vpnManager.refreshPermissionState()
            vpnManager.loadSavedProfileSummary()
            vpnManager.refreshSystemVpnFlags()
        }
    }

    fun generateKeyPair(): Pair<String, String> = vpnManager.generateClientKeyPairBase64()

    fun saveProfile(input: VpnProfileInput) {
        viewModelScope.launch {
            val result = vpnManager.saveProfile(input)
            _message.value = result.fold(
                onSuccess = { "Encrypted WireGuard profile saved." },
                onFailure = { it.message ?: "Invalid WireGuard profile." }
            )
        }
    }

    fun importWgQuickText(profileName: String, rawText: String) {
        viewModelScope.launch {
            val result = vpnManager.importWgQuickConfig(profileName, rawText)
            _message.value = result.fold(
                onSuccess = { "Imported and encrypted WireGuard configuration." },
                onFailure = { it.message ?: "Failed to import WireGuard configuration." }
            )
        }
    }

    fun importWgQuickFromUri(uri: Uri) {
        viewModelScope.launch {
            val raw = withContext(Dispatchers.IO) {
                appContext.contentResolver.openInputStream(uri)?.use { stream ->
                    stream.readBytes().toString(StandardCharsets.UTF_8)
                }
            }
            if (raw.isNullOrBlank()) {
                _message.value = "Selected file is empty or unreadable."
                return@launch
            }
            importWgQuickText("Imported Profile", raw)
        }
    }

    fun removeConfiguration() {
        viewModelScope.launch {
            vpnManager.removeConfiguration()
            _message.value = "WireGuard configuration removed."
        }
    }

    fun prepareVpnPermission(): Intent? = vpnManager.prepareVpnPermission()

    fun onLaunchingSystemDialog() {
        systemDialogGuard.markSystemDialogLaunched()
    }

    fun onSystemDialogResult(granted: Boolean, retryConnect: Boolean, startFreeDnsAfterGrant: Boolean = false) {
        systemDialogGuard.clear()
        vpnManager.refreshPermissionState()
        if (granted) {
            if (startFreeDnsAfterGrant) {
                startFreeDnsShield()
            } else if (retryConnect) {
                connect()
            }
        } else {
            _message.value = "Android VPN authorization was denied or canceled."
        }
    }

    fun selectFreeDnsResolver(resolver: FreeDnsResolver) {
        _selectedFreeDnsResolver.value = resolver
    }

    fun startFreeDnsShield() {
        viewModelScope.launch {
            if (vpnManager.status.value.isTrafficProtected) {
                vpnManager.disconnect()
            }
            VeilFreeDnsVpnService.start(appContext, _selectedFreeDnsResolver.value)
            _message.value = "Started free ${_selectedFreeDnsResolver.value.displayName} shield."
        }
    }

    fun stopFreeDnsShield() {
        VeilFreeDnsVpnService.stop(appContext)
        _message.value = "Stopped Free Encrypted DNS Shield."
    }

    fun connect() {
        viewModelScope.launch {
            val res = vpnManager.connect()
            res.onFailure {
                _message.value = it.message ?: "VPN connection failed."
            }
        }
    }

    fun disconnect() {
        viewModelScope.launch {
            vpnManager.disconnect()
        }
    }

    fun reconnect() {
        viewModelScope.launch {
            val res = vpnManager.reconnect()
            res.onFailure {
                _message.value = it.message ?: "VPN reconnect failed."
            }
        }
    }

    fun refreshFlags() {
        viewModelScope.launch {
            vpnManager.refreshSystemVpnFlags()
        }
    }

    fun setFailClosedAndDns(failClosed: Boolean, dnsProtection: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateVpnPolicies(failClosed, dnsProtection)
            vpnManager.refreshSystemVpnFlags()
        }
    }

    fun clearMessage() {
        _message.value = null
    }
}
