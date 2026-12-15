package com.veil.vault.feature.authentication

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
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
import com.veil.vault.ui.components.VeilPasswordField

@Composable
fun MainAuthScreen(
    viewModel: AuthViewModel,
    onAuthenticatedBrowser: () -> Unit,
    onAuthenticatedGame: () -> Unit,
    onAuthenticatedWipe: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var passwordInput by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        viewModel.navigationEvents.collect { event ->
            passwordInput = ""
            when (event) {
                AuthNavigationEvent.ToBrowser -> onAuthenticatedBrowser()
                AuthNavigationEvent.ToDecoyGame -> onAuthenticatedGame()
                AuthNavigationEvent.ToEmergencyWipe -> onAuthenticatedWipe()
                AuthNavigationEvent.ToMainAuth -> Unit
            }
        }
    }

    val submit = {
        val chars = passwordInput.toCharArray()
        passwordInput = ""
        viewModel.submitLaunchPassword(chars)
    }

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Default.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "PROJECT VEIL",
                style = MaterialTheme.typography.headlineMedium
            )
            Text(
                text = "Your privacy. Your control.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(28.dp))

            VeilPasswordField(
                value = passwordInput,
                onValueChange = {
                    passwordInput = it
                    viewModel.clearError()
                },
                label = "Access Password",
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
                    Text("Authenticate")
                }
            }
        }
    }
}
