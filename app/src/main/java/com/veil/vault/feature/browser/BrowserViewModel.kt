package com.veil.vault.feature.browser

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.veil.vault.core.browser.GeckoBrowserSessionManager
import com.veil.vault.core.session.VeilAppStateController
import com.veil.vault.domain.repository.BrowserPolicy
import com.veil.vault.domain.repository.BrowserSessionManager
import com.veil.vault.domain.repository.BrowserSessionSnapshot
import com.veil.vault.domain.repository.SecuritySettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.mozilla.geckoview.GeckoSession
import javax.inject.Inject

@HiltViewModel
class BrowserViewModel @Inject constructor(
    private val browserSessionManager: GeckoBrowserSessionManager,
    private val settingsRepository: SecuritySettingsRepository,
    private val appStateController: VeilAppStateController
) : ViewModel() {

    val state: StateFlow<BrowserSessionSnapshot> = browserSessionManager.state

    fun ensureStarted() {
        viewModelScope.launch {
            val settings = settingsRepository.getSettings()
            val syncedPolicy = browserSessionManager.state.value.policy.copy(
                clearDataOnExit = settings.browserAutoClearOnExit
            )
            browserSessionManager.updatePolicy(syncedPolicy)
            browserSessionManager.resumeOrStartPrivateSession(allowResume = !settings.browserAutoClearOnExit)
        }
    }

    fun activeGeckoSession(): GeckoSession? = browserSessionManager.getActiveGeckoSession()

    fun createNewTab() {
        browserSessionManager.createNewTab(BrowserSessionManager.DEFAULT_HOME_URL)
    }

    fun selectTab(tabId: String) = browserSessionManager.selectTab(tabId)
    fun closeTab(tabId: String) = browserSessionManager.closeTab(tabId)
    fun navigate(input: String) = browserSessionManager.navigate(input)
    fun goBack() = browserSessionManager.goBack()
    fun goForward() = browserSessionManager.goForward()
    fun reload() = browserSessionManager.reload()

    fun updatePolicy(policy: BrowserPolicy) {
        browserSessionManager.updatePolicy(policy)
        viewModelScope.launch {
            settingsRepository.updateBrowserAutoClear(policy.clearDataOnExit)
        }
    }

    fun dismissDownloadAlert() = browserSessionManager.dismissDownloadAlert()
    fun clearBlockedMessage() = browserSessionManager.clearBlockedMessage()

    fun exitBrowserToDecoy() {
        viewModelScope.launch {
            val settings = settingsRepository.getSettings()
            browserSessionManager.suspendSessionOnBackground(autoClearOnExit = settings.browserAutoClearOnExit)
            appStateController.onReturnToDecoyFromBrowser()
        }
    }

    fun terminateAndLock() {
        viewModelScope.launch {
            browserSessionManager.terminateSessionAndClearData()
            appStateController.onBrowserSessionEnded()
        }
    }
}
