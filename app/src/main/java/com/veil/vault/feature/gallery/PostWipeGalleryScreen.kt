package com.veil.vault.feature.gallery

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.veil.vault.R

data class NeutralSamplePhoto(
    val id: String,
    val title: String,
    val caption: String,
    @DrawableRes val drawableRes: Int
)

private val BUNDLED_SAMPLE_PHOTOS = listOf(
    NeutralSamplePhoto("p1", "Mountain Sunset", "October 12 • 4:3", R.drawable.sample_photo_1),
    NeutralSamplePhoto("p2", "Coastal Horizon", "October 08 • 4:3", R.drawable.sample_photo_2),
    NeutralSamplePhoto("p3", "Forest Mist", "September 29 • 4:3", R.drawable.sample_photo_3),
    NeutralSamplePhoto("p4", "Desert Dunes", "September 18 • 4:3", R.drawable.sample_photo_4),
    NeutralSamplePhoto("p5", "Evening Skyline", "September 04 • 4:3", R.drawable.sample_photo_5),
    NeutralSamplePhoto("p6", "Botanical Study", "August 27 • 4:3", R.drawable.sample_photo_6)
)

/**
 * Neutral post-wipe gallery showing harmless locally bundled sample photographs.
 * Contains zero references to VEIL vault data, encryption keys, wipe status,
 * or security warnings, and is completely independent of destroyed vault keys.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostWipeGalleryScreen(
    onResetToSetup: () -> Unit = {}
) {
    var selectedPhoto by remember { mutableStateOf<NeutralSamplePhoto?>(null) }
    var iconTapCount by remember { mutableIntStateOf(0) }
    var lastIconTapMs by remember { mutableLongStateOf(0L) }

    BackHandler(enabled = selectedPhoto != null) {
        selectedPhoto = null
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    // Discreet 3-tap gesture allows starting fresh setup after a wipe without exposing UI text
                    IconButton(onClick = {
                        val now = System.currentTimeMillis()
                        val next = if (now - lastIconTapMs <= 2_500L) iconTapCount + 1 else 1
                        lastIconTapMs = now
                        if (next >= 3) {
                            iconTapCount = 0
                            onResetToSetup()
                        } else {
                            iconTapCount = next
                        }
                    }) {
                        Icon(
                            imageVector = Icons.Default.PhotoLibrary,
                            contentDescription = "Photo library",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                },
                title = { Text("Photos") }
            )
        }
    ) { padding ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            items(BUNDLED_SAMPLE_PHOTOS, key = { it.id }) { photo ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { selectedPhoto = photo }
                ) {
                    Column {
                        Image(
                            painter = painterResource(id = photo.drawableRes),
                            contentDescription = photo.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(4f / 3f)
                                .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                        )
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(photo.title, style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = photo.caption,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }

    val active = selectedPhoto
    if (active != null) {
        AlertDialog(
            onDismissRequest = { selectedPhoto = null },
            title = { Text(active.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Image(
                        painter = painterResource(id = active.drawableRes),
                        contentDescription = active.title,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                    )
                    Text(
                        text = active.caption,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedPhoto = null }) {
                    Text("Close")
                }
            }
        )
    }
}
