package com.veil.vault

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.veil.vault.core.authentication.AuthManager
import com.veil.vault.core.network.monitoring.RadioExposureMonitor
import com.veil.vault.core.security.SystemDialogInFlightGuard
import com.veil.vault.core.session.SessionManager
import com.veil.vault.core.session.VeilAppState
import com.veil.vault.core.session.VeilAppStateController
import com.veil.vault.domain.repository.WipeManager
import com.veil.vault.navigation.VeilNavGraph
import com.veil.vault.ui.components.RadioWarningDialog
import com.veil.vault.ui.theme.VeilTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var authManager: AuthManager
    @Inject lateinit var sessionManager: SessionManager
    @Inject lateinit var appStateController: VeilAppStateController
    @Inject lateinit var wipeManager: WipeManager
    @Inject lateinit var radioExposureMonitor: RadioExposureMonitor
    @Inject lateinit var systemDialogInFlightGuard: SystemDialogInFlightGuard

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Prevent screenshots and hide sensitive content in Android recent-apps switcher
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        enableEdgeToEdge()

        setContent {
            VeilTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    var resolvedInitialState by remember { mutableStateOf<VeilAppState?>(null) }

                    LaunchedEffect(Unit) {
                        val isSetupComplete = if (wipeManager.isWipePending() || wipeManager.isPostWipeGalleryActive()) {
                            false
                        } else {
                            authManager.getSetupStatus().isSetupComplete
                        }
                        resolvedInitialState = appStateController.resolveInitialState(isSetupComplete)
                    }

                    val initial = resolvedInitialState
                    if (initial == null) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    } else {
                        val currentAppState by appStateController.appState.collectAsStateWithLifecycle()
                        val radioState by radioExposureMonitor.state.collectAsStateWithLifecycle()
                        var dismissedRadioWarning by remember { mutableStateOf(false) }

                        val lifecycleOwner = LocalLifecycleOwner.current
                        DisposableEffect(lifecycleOwner) {
                            val observer = LifecycleEventObserver { _, event ->
                                when (event) {
                                    Lifecycle.Event.ON_START,
                                    Lifecycle.Event.ON_RESUME -> {
                                        radioExposureMonitor.refreshRadioStates()
                                    }
                                    Lifecycle.Event.ON_STOP -> {
                                        if (!systemDialogInFlightGuard.shouldDeferBackgroundLock()) {
                                            dismissedRadioWarning = false
                                        }
                                    }
                                    else -> Unit
                                }
                            }
                            lifecycleOwner.lifecycle.addObserver(observer)
                            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                        }

                        VeilNavGraph(
                            initialAppState = initial,
                            appStateController = appStateController
                        )

                        if (radioState.anyExposureActive &&
                            !dismissedRadioWarning &&
                            currentAppState != VeilAppState.WIPE_PENDING &&
                            currentAppState != VeilAppState.POST_WIPE_GALLERY
                        ) {
                            RadioWarningDialog(
                                radioState = radioState,
                                onOpenWifiSettings = {
                                    systemDialogInFlightGuard.markSystemDialogLaunched()
                                    startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
                                },
                                onOpenBluetoothSettings = {
                                    systemDialogInFlightGuard.markSystemDialogLaunched()
                                    startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                                },
                                onOpenLocationSettings = {
                                    systemDialogInFlightGuard.markSystemDialogLaunched()
                                    startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                                },
                                onDismiss = { dismissedRadioWarning = true }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        sessionManager.recordUserActivity()
    }
}
