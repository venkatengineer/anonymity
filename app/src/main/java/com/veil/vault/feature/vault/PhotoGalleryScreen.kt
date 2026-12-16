package com.veil.vault.feature.vault

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.veil.vault.ui.components.SecurityNoticeCard
import com.veil.vault.ui.components.VeilTopBar

@Composable
fun PhotoGalleryScreen(
    viewModel: VaultViewModel,
    onBack: () -> Unit,
    onLocked: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    BackHandler {
        if (uiState.viewingPhotoBitmap != null) {
            viewModel.closePhotoViewer()
        } else {
            onBack()
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.importPhotoFromUri(uri)
        } else {
            viewModel.onPickerReturned()
        }
    }

    val safDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importPhotoFromUri(uri)
        } else {
            viewModel.onPickerReturned()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.refreshVaultData()
    }

    Scaffold(
        topBar = {
            VeilTopBar(
                title = "Encrypted Photos",
                subtitle = "RAM-only decryption • No disk thumbnails",
                onBack = onBack,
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
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SecurityNoticeCard(
                title = "Zero Plaintext Disk Caching",
                body = "Imported photos are encrypted before writing to app-private blobs. " +
                    "Original copies outside VEIL (e.g. device gallery) must be deleted manually if desired."
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        viewModel.onLaunchingPicker()
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    enabled = !uiState.isBusy,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.AddPhotoAlternate, contentDescription = null)
                    Text("  Photo Picker")
                }
                OutlinedButton(
                    onClick = {
                        viewModel.onLaunchingPicker()
                        safDocumentLauncher.launch(arrayOf("image/*"))
                    },
                    enabled = !uiState.isBusy,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null)
                    Text("  Import File")
                }
            }

            if (uiState.isBusy) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        text = "Encrypting or decrypting image in RAM...",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (!uiState.errorMessage.isNullOrBlank()) {
                Text(
                    text = uiState.errorMessage.orEmpty(),
                    color = MaterialTheme.colorScheme.error
                )
            }

            if (uiState.photos.isEmpty()) {
                Text(
                    text = "No encrypted photos stored.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(uiState.photos, key = { it.itemId }) { photo ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.viewPhoto(photo.itemId) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(photo.displayLabel, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        text = "${photo.mimeType} • Tap to decrypt in memory",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(onClick = { viewModel.deletePhoto(photo.itemId) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete photo")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val bitmap = uiState.viewingPhotoBitmap
    if (bitmap != null) {
        AlertDialog(
            onDismissRequest = { viewModel.closePhotoViewer() },
            title = { Text(uiState.viewingPhotoLabel ?: "Encrypted Photo") },
            text = {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = uiState.viewingPhotoLabel ?: "Decrypted photo",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.closePhotoViewer() }) {
                    Text("Close & Clear RAM")
                }
            }
        )
    }
}
