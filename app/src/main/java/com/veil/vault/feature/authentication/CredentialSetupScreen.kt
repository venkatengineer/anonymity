package com.veil.vault.feature.authentication

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.veil.vault.ui.components.SecurityNoticeCard
import com.veil.vault.ui.components.VeilPasswordField
import com.veil.vault.ui.components.VeilTopBar

@Composable
fun CredentialSetupScreen(
    viewModel: AuthViewModel,
    onBack: (() -> Unit)?,
    onSetupComplete: () -> Unit,
    onEmergencyWipe: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var browserPwd by remember { mutableStateOf("") }
    var gamePwd by remember { mutableStateOf("") }
    var wipePwd by remember { mutableStateOf("") }
    var vaultPwd by remember { mutableStateOf("") }
    var vaultConfirm by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        viewModel.navigationEvents.collect { event ->
            when (event) {
                AuthNavigationEvent.ToMainAuth -> {
                    browserPwd = ""
                    gamePwd = ""
                    wipePwd = ""
                    vaultPwd = ""
                    vaultConfirm = ""
                    onSetupComplete()
                }
                AuthNavigationEvent.ToEmergencyWipe -> onEmergencyWipe()
                else -> Unit
            }
        }
    }

    Scaffold(
        topBar = {
            VeilTopBar(
                title = "Create Credentials",
                subtitle = "Four distinct passwords (min 6 chars)",
                onBack = onBack
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SecurityNoticeCard(
                title = "Independent Key Derivation",
                body = "Each credential receives a unique 256-bit salt and Argon2id verifier. " +
                    "Launch passwords can never unlock the encrypted Vault."
            )

            VeilPasswordField(
                value = browserPwd,
                onValueChange = { browserPwd = it; localError = null; viewModel.clearError() },
                label = "Browser Launch Password",
                enabled = !uiState.isBusy,
                imeAction = ImeAction.Next
            )

            VeilPasswordField(
                value = gamePwd,
                onValueChange = { gamePwd = it; localError = null; viewModel.clearError() },
                label = "Decoy Game Launch Password",
                enabled = !uiState.isBusy,
                imeAction = ImeAction.Next
            )

            VeilPasswordField(
                value = wipePwd,
                onValueChange = { wipePwd = it; localError = null; viewModel.clearError() },
                label = "Emergency Wipe Password",
                enabled = !uiState.isBusy,
                imeAction = ImeAction.Next
            )

            VeilPasswordField(
                value = vaultPwd,
                onValueChange = { vaultPwd = it; localError = null; viewModel.clearError() },
                label = "Private Vault Password",
                enabled = !uiState.isBusy,
                imeAction = ImeAction.Next
            )

            VeilPasswordField(
                value = vaultConfirm,
                onValueChange = { vaultConfirm = it; localError = null; viewModel.clearError() },
                label = "Confirm Private Vault Password",
                enabled = !uiState.isBusy,
                imeAction = ImeAction.Done
            )

            val displayedError = localError ?: uiState.errorMessage
            if (!displayedError.isNullOrBlank()) {
                Text(
                    text = displayedError,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            Button(
                onClick = {
                    if (vaultPwd != vaultConfirm) {
                        localError = "Vault password confirmation does not match."
                        return@Button
                    }
                    val bArr = browserPwd.toCharArray()
                    val gArr = gamePwd.toCharArray()
                    val wArr = wipePwd.toCharArray()
                    val vArr = vaultPwd.toCharArray()
                    viewModel.registerAllCredentials(bArr, gArr, wArr, vArr)
                },
                enabled = !uiState.isBusy,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (uiState.isBusy) {
                    CircularProgressIndicator(strokeWidth = 2.dp)
                } else {
                    Text("Derive Keys & Complete Setup")
                }
            }
        }
    }
}
