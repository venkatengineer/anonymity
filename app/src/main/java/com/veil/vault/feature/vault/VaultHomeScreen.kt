package com.veil.vault.feature.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.veil.vault.ui.components.StatusPill
import com.veil.vault.ui.components.VeilTopBar

@Composable
fun VaultHomeScreen(
    viewModel: VaultViewModel,
    onOpenNotes: () -> Unit,
    onOpenPhotos: () -> Unit,
    onOpenSecuritySettings: () -> Unit,
    onLocked: () -> Unit
) {
    val noteCount by viewModel.noteCount.collectAsStateWithLifecycle()
    val photoCount by viewModel.photoCount.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            VeilTopBar(
                title = "Vault",
                subtitle = "AES-256-GCM • Active Capability",
                onLock = {
                    viewModel.lockVault()
                    onLocked()
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Vault Status", style = MaterialTheme.typography.titleMedium)
                StatusPill(label = "UNLOCKED", isPositive = true)
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Default.Description, contentDescription = null)
                        Column {
                            Text("Encrypted Notes", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "$noteCount stored with individual 256-bit DEKs",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Button(onClick = onOpenNotes, modifier = Modifier.fillMaxWidth()) {
                        Text("Open Notes")
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null)
                        Column {
                            Text("Encrypted Photo Gallery", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "$photoCount encrypted blobs (no plaintext thumbnails)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Button(onClick = onOpenPhotos, modifier = Modifier.fillMaxWidth()) {
                        Text("Open Photo Gallery")
                    }
                }
            }

            OutlinedButton(
                onClick = onOpenSecuritySettings,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Security, contentDescription = null)
                Text("  Privacy & Security Settings")
            }

            OutlinedButton(
                onClick = {
                    viewModel.lockVault()
                    onLocked()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Lock Vault Now")
            }
        }
    }
}
