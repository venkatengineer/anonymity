package com.veil.vault

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.veil.vault.core.authentication.AuthManager
import com.veil.vault.core.authentication.CredentialSetupStatus
import com.veil.vault.core.session.SessionManager
import com.veil.vault.domain.repository.EmergencyLockManager
import com.veil.vault.domain.repository.WipeManager
import com.veil.vault.navigation.VeilNavGraph
import com.veil.vault.ui.theme.VeilTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var authManager: AuthManager
    @Inject lateinit var sessionManager: SessionManager
    @Inject lateinit var emergencyLockManager: EmergencyLockManager
    @Inject lateinit var wipeManager: WipeManager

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
                    var setupStatus by remember { mutableStateOf<CredentialSetupStatus?>(null) }
                    var wipePending by remember { mutableStateOf(wipeManager.isWipePending()) }

                    LaunchedEffect(Unit) {
                        wipePending = wipeManager.isWipePending()
                        setupStatus = if (wipePending) {
                            CredentialSetupStatus(false, emptySet())
                        } else {
                            authManager.getSetupStatus()
                        }
                    }

                    val resolvedSetup = setupStatus
                    if (resolvedSetup == null) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    } else {
                        VeilNavGraph(
                            initialSetupStatus = resolvedSetup,
                            initialWipePending = wipePending,
                            sessionManager = sessionManager,
                            emergencyLockManager = emergencyLockManager,
                            wipeManager = wipeManager
                        )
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
