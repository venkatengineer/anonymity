package com.veil.vault.feature.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.veil.vault.ui.components.SecurityNoticeCard
import com.veil.vault.ui.components.VeilPasswordField
import com.veil.vault.ui.components.VeilTopBar

@Composable
fun VaultUnlockScreen(
    viewModel: VaultViewModel,
    onBack: () -> Unit,
    onVaultUnlocked: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var vaultPassword by remember { mutableStateOf("") }

    LaunchedEffect(uiState.isUnlocked) {
        if (uiState.isUnlocked) {
            vaultPassword = ""
            onVaultUnlocked()
        }
    }

    val submit = {
        val chars = vaultPassword.toCharArray()
        vaultPassword = ""
        viewModel.unlockVault(chars)
    }

    Scaffold(
        topBar = {
            VeilTopBar(
                title = "Private Vault",
                subtitle = "Independent authentication required",
                onBack = onBack
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Default.EnhancedEncryption,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Unlock Encrypted Vault",
                style = MaterialTheme.typography.titleLarge
            )
            Spacer(modifier = Modifier.height(12.dp))
            SecurityNoticeCard(
                title = "Isolated Key Hierarchy",
                body = "Your Vault Master Key is separately wrapped with your Vault password. " +
                    "Browser or Game authentication never grants Vault access."
            )
            Spacer(modifier = Modifier.height(20.dp))

            VeilPasswordField(
                value = vaultPassword,
                onValueChange = {
                    vaultPassword = it
                    viewModel.clearError()
                },
                label = "Vault Password",
                enabled = !uiState.isBusy && uiState.throttleSecondsRemaining == 0L,
                onSubmit = submit
            )

            if (!uiState.errorMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = uiState.errorMessage.orEmpty(),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Button(
                onClick = submit,
                enabled = !uiState.isBusy && uiState.throttleSecondsRemaining == 0L,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (uiState.isBusy) {
                    CircularProgressIndicator(strokeWidth = 2.dp)
                } else {
                    Text("Unlock Vault")
                }
            }
        }
    }
}
