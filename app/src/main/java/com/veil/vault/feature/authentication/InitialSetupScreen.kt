package com.veil.vault.feature.authentication

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.veil.vault.ui.components.SecurityNoticeCard

@Composable
fun InitialSetupScreen(
    onBeginSetup: () -> Unit
) {
    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Spacer(modifier = Modifier.height(16.dp))
            Icon(
                imageVector = Icons.Default.Shield,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Text(
                text = "PROJECT VEIL",
                style = MaterialTheme.typography.headlineMedium
            )
            Text(
                text = "Your privacy. Your control.",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = "VEIL isolates every entry path using four independent credentials backed by Argon2id key derivation, AES-256-GCM encryption, SQLCipher, and Android Keystore.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            SecurityNoticeCard(
                title = "Four Independent Paths",
                body = "1. BROWSER: Launches an ephemeral private GeckoView session.\n" +
                    "2. GAME: Opens an isolated casual puzzle decoy.\n" +
                    "3. WIPE: Immediately erases all VEIL-owned persistent data.\n" +
                    "4. VAULT: Independently unlocks your encrypted notes & photos."
            )

            SecurityNoticeCard(
                title = "Realistic Security Boundaries",
                body = "VEIL encrypts local storage and enforces strict session isolation, " +
                    "but no Android app can erase external cloud backups you already exported " +
                    "or make you invisible to websites/ISPs without trusted network protection."
            )

            Spacer(modifier = Modifier.weight(1f))

            Button(
                onClick = onBeginSetup,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Configure Credentials")
            }
        }
    }
}
