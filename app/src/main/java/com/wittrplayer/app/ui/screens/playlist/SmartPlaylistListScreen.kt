package com.wittrplayer.app.ui.screens.playlist

import androidx.compose.runtime.saveable.rememberSaveable
import com.wittrplayer.app.ui.navigation.navigateOnce
import com.wittrplayer.app.ui.frame.AppBar
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Surface
import com.wittrplayer.app.ui.components.CARD_GAP
import com.wittrplayer.app.ui.components.CARD_SHAPE
import com.wittrplayer.app.ui.components.MiddleText
import com.wittrplayer.app.data.local.entity.SmartPlaylistEntity
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.ui.frame.clearOfPlayer

/**
 * Smart playlist list screen — shows all SmartPlaylists.
 *
 * - My Episodes row has no delete button (isDefault = true, indestructible — §7.5 rule #3).
 * - FAB creates a new playlist and navigates directly to the editor.
 * - Tapping a playlist row navigates to [SmartPlaylistDetailScreen].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartPlaylistListScreen(
    navController: NavController,
    viewModel: SmartPlaylistListViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val newPlaylistId by viewModel.newPlaylistId.collectAsState()
    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    var newName by rememberSaveable { mutableStateOf("") }

    // Navigate to new playlist editor when created
    LaunchedEffect(newPlaylistId) {
        newPlaylistId?.let { id ->
            navController.navigate(Screen.Playlist.createRoute(id))
            viewModel.consumeNewPlaylistId()
        }
    }

    Scaffold(
        topBar = {
            AppBar("Smart Playlists", onBack = { navController.popBackStack() })
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showCreateDialog = true }, modifier = Modifier.clearOfPlayer()) {
                Icon(Icons.Default.Add, contentDescription = "New Playlist")
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (val state = uiState) {
                is SmartPlaylistListUiState.Loading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }

                is SmartPlaylistListUiState.Success -> {
                    if (state.playlists.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("No playlists yet", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = "Tap + to create one",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(top = CARD_GAP / 2, bottom = 88.dp).clearOfPlayer()) {   // room for the button
                            items(state.playlists, key = { it.id }) { playlist ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainer, shape = CARD_SHAPE,
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = CARD_GAP, vertical = CARD_GAP / 2)
                                ) {
                                    PlaylistRow(
                                        playlist = playlist,
                                        onClick = {
                                            navController.navigateOnce(Screen.Playlist.createRoute(playlist.id))
                                        },
                                        onDelete = { viewModel.deletePlaylist(playlist) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = { showCreateDialog = false; newName = "" },
            title = { Text("New Playlist") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("Playlist name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.createPlaylist(newName.trim())
                        showCreateDialog = false
                        newName = ""
                    },
                    enabled = newName.isNotBlank()
                ) {
                    Text("Create")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false; newName = "" }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun PlaylistRow(
    playlist: SmartPlaylistEntity,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.PlaylistPlay,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            MiddleText(playlist.name, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium), maxLines = 2)
            Text(
                text = buildString {
                    append(if (playlist.ruleMode.name == "SEQUENTIAL_BLOCKS") "Standard" else "Advanced")
                    if (playlist.autoPlay) append(" · Auto-play")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // My Episodes is indestructible — hide delete button (§7.5 rule #3)
        if (!playlist.isDefault) {
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = "Delete playlist",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
