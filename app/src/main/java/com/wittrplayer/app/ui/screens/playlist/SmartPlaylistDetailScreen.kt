package com.wittrplayer.app.ui.screens.playlist

import androidx.activity.compose.BackHandler
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import com.wittrplayer.app.ui.frame.AppBar
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.EpisodeSummary
import androidx.compose.ui.platform.LocalContext
import com.wittrplayer.app.service.NewQueue
import com.wittrplayer.app.service.PlaybackService
import com.wittrplayer.app.service.PlaybackStateHolder
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.wittrplayer.app.ui.components.ALL_FINISHED_MESSAGE
import com.wittrplayer.app.ui.components.EpisodeActions
import com.wittrplayer.app.ui.components.EpisodeListItem
import androidx.compose.foundation.layout.PaddingValues
import com.wittrplayer.app.ui.components.CARD_GAP
import com.wittrplayer.app.ui.components.SectionCard
import com.wittrplayer.app.ui.components.TextBesideButton
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.ui.components.pagedEpisodes
import com.wittrplayer.app.ui.components.EpisodeSelectionBar
import com.wittrplayer.app.ui.components.rememberEpisodeActions
import com.wittrplayer.app.ui.components.unfinishedIds
import com.wittrplayer.app.ui.frame.clearOfPlayer

/**
 * Smart playlist detail screen — Episodes tab + Editor tab.
 *
 * **Episodes tab**: live-evaluated episode list. "Play" starts it like "Play All" everywhere else, through
 * [PlaybackService.playListIntent].
 *
 * **Editor tab**: [SmartPlaylistEditor]. Save persists the updated [SmartPlaylistEntity], and the list follows at once.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartPlaylistDetailScreen(
    navController: NavController,
    viewModel: SmartPlaylistDetailViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val evaluated by viewModel.evaluatedEpisodes.collectAsState()
    val episodes = evaluated.orEmpty()
    val context = LocalContext.current
    val actions = rememberEpisodeActions(navController, canSelect = true)
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(viewModel) {
        viewModel.saved.collect { snackbarHostState.showSnackbar("Playlist saved") }
    }

    // "Auto-play", once for each time the playlist is opened and not for a change made while it is open (§7.4)
    var isOpened by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(uiState, evaluated) {
        val playlist = (uiState as? SmartPlaylistDetailUiState.Success)?.playlist ?: return@LaunchedEffect
        val unfinished = evaluated?.unfinishedIds() ?: return@LaunchedEffect
        if (isOpened) return@LaunchedEffect
        isOpened = true
        if (playlist.autoPlay && !playlist.isDefault && unfinished.isNotEmpty() && !PlaybackStateHolder.isPlaying) {
            context.startService(PlaybackService.playListIntent(context, NewQueue(unfinished, playlist.id)))
        }
    }

    // Leaving with changes that were not saved asks first
    var asksToDiscard by rememberSaveable { mutableStateOf(false) }
    val leave: () -> Unit = { if (viewModel.hasUnsavedChanges) asksToDiscard = true else navController.popBackStack() }
    BackHandler(enabled = viewModel.hasUnsavedChanges) { asksToDiscard = true }
    if (asksToDiscard) {
        AlertDialog(
            onDismissRequest = { asksToDiscard = false },
            title = { Text("Discard changes?") },
            text = { Text("The changes to this playlist have not been saved.") },
            confirmButton = { TextButton(onClick = { asksToDiscard = false; navController.popBackStack() }) { Text("Discard") } },
            dismissButton = { TextButton(onClick = { asksToDiscard = false }) { Text("Keep editing") } }
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (actions.selection.isSelecting) EpisodeSelectionBar(actions) { episodes.map { it.id } } else AppBar(
                (uiState as? SmartPlaylistDetailUiState.Success)?.playlist?.name ?: "Playlist", onBack = leave,
                actions = {
                    // Save button (always visible in editor tab)
                    if (selectedTab == 1) {
                        IconButton(onClick = viewModel::savePlaylist) {
                            Icon(Icons.Default.Save, contentDescription = "Save")
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (val state = uiState) {
                is SmartPlaylistDetailUiState.Loading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }

                is SmartPlaylistDetailUiState.Error -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(state.message)
                    }
                }

                is SmartPlaylistDetailUiState.Success -> {
                    Column(modifier = Modifier.fillMaxSize()) {
                        TabRow(selectedTabIndex = selectedTab) {
                            Tab(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                text = { Text("Episodes (${episodes.size})") }
                            )
                            Tab(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                text = { Text("Editor") }
                            )
                        }

                        val feeds by viewModel.feeds.collectAsState()
                        val feedsById = remember(feeds) { feeds.associateBy { it.id } }
                        when (selectedTab) {
                            0 -> EpisodesTab(
                                episodes = episodes,
                                rows = viewModel.rows.collectAsLazyPagingItems(),
                                isDefault = state.playlist.isDefault,
                                onPlay = {
                                    val unfinished = episodes.unfinishedIds()
                                    if (unfinished.isEmpty()) {
                                        scope.launch { snackbarHostState.showSnackbar(ALL_FINISHED_MESSAGE) }
                                    } else {
                                        context.startService(
                                            PlaybackService.playListIntent(context, NewQueue(unfinished, state.playlist.id))
                                        )
                                    }
                                },
                                onEpisodeClick = { id ->
                                    context.startService(
                                        PlaybackService.playListIntent(
                                            context, NewQueue(episodes.map { it.id }, state.playlist.id), id
                                        )
                                    )
                                },
                                actions = actions,
                                feeds = feedsById
                            )
                            1 -> SmartPlaylistEditor(viewModel, isMyEpisodes = state.playlist.isDefault)
                        }
                    }
                }
            }
        }
    }
}

// ── Episodes tab ──────────────────────────────────────────────────────────────

@Composable
private fun EpisodesTab(
    episodes: List<EpisodeSummary>,
    rows: LazyPagingItems<EpisodeEntity>,
    isDefault: Boolean,
    onPlay: () -> Unit,
    onEpisodeClick: (Long) -> Unit,
    actions: EpisodeActions,
    feeds: Map<Long, FeedEntity>
) {
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = CARD_GAP / 2).clearOfPlayer()) {
        item {
            SectionCard {
                TextBesideButton(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                    // The same as "Play All" on the other screens
                    button = {
                        Button(onClick = onPlay, enabled = episodes.isNotEmpty()) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Play", softWrap = false)
                        }
                    }
                ) {
                    Text(
                        text = "${episodes.size} episode${if (episodes.size == 1) "" else "s"}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (episodes.isEmpty()) {
            item {
                SectionCard {
                    Text(
                        text = if (isDefault) "Add episodes from their menu" else "No episodes match the current rules",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 20.dp)
                    )
                }
            }
        } else {
            pagedEpisodes(rows) { episode ->
                val feed = feeds[episode.feedId]
                EpisodeListItem(
                    episode = episode, onClick = { onEpisodeClick(episode.id) }, actions = actions,
                    feedImageUrl = feed?.imageUrl, feedTitle = feed?.title
                )
            }
        }
    }
}
