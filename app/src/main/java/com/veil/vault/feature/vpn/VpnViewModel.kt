package com.veil.vault.feature.vpn

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.veil.vault.domain.repository.SecuritySettingsRepository
import com.veil.vault.domain.repository.VpnManager
import com.veil.vault.domain.repository.VpnProfileInput
import com.veil.vault.domain.repository.VpnStatusSnapshot
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class VpnViewModel @Inject constructor(
    private val vpnManager: VpnManager,
    private val settingsRepository: SecuritySettingsRepository
) : ViewModel() {

    val status: StateFlow<VpnStatusSnapshot> = vpnManager.status

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    init {
        viewModelScope.launch {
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

    fun prepareVpnPermission(): Intent? = vpnManager.prepareVpnPermission()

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
