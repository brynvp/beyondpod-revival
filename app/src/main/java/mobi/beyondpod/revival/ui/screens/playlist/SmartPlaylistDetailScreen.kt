package mobi.beyondpod.revival.ui.screens.playlist

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import mobi.beyondpod.revival.data.local.entity.EpisodeEntity
import androidx.compose.ui.platform.LocalContext
import mobi.beyondpod.revival.service.NewQueue
import mobi.beyondpod.revival.service.PlaybackService
import mobi.beyondpod.revival.service.PlaybackStateHolder
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import mobi.beyondpod.revival.ui.components.ALL_FINISHED_MESSAGE
import mobi.beyondpod.revival.ui.components.EpisodeListItem
import mobi.beyondpod.revival.ui.components.ShareEpisode
import mobi.beyondpod.revival.ui.components.unfinishedIds
import mobi.beyondpod.revival.ui.navigation.Screen

/**
 * Smart playlist detail screen — Episodes tab + Editor tab.
 *
 * **Episodes tab**: live-evaluated episode list. "Play" starts it like "Play All" everywhere else, through
 * [PlaybackService.playListIntent]. "Regenerate queue" only builds a frozen
 * [QueueSnapshotEntity] via [SmartPlaylistDetailViewModel.buildQueueSnapshot]
 * (→ [EpisodeRepository.buildQueueSnapshot] → [QueueSnapshotDao.replaceActiveSnapshot]).
 * No queue state ever touches EpisodeEntity (CLAUDE.md rule #1).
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
    val feeds by viewModel.feeds.collectAsState()
    var selectedTab by remember { mutableIntStateOf(0) }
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

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    val name = (uiState as? SmartPlaylistDetailUiState.Success)?.playlist?.name ?: "Playlist"
                    Text(name, fontWeight = FontWeight.SemiBold, maxLines = 1)
                },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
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

                        when (selectedTab) {
                            0 -> EpisodesTab(
                                episodes = episodes,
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
                                onRegenerateQueue = {
                                    if (episodes.unfinishedIds().isEmpty()) {
                                        scope.launch { snackbarHostState.showSnackbar(ALL_FINISHED_MESSAGE) }
                                    } else {
                                        viewModel.buildQueueSnapshot()
                                        navController.navigate(Screen.Queue.route)
                                    }
                                },
                                onEpisodeClick = { id ->
                                    context.startService(
                                        PlaybackService.playListIntent(
                                            context, NewQueue(episodes.map { it.id }, state.playlist.id), id
                                        )
                                    )
                                },
                                onMyEpisodesClick = viewModel::toggleMyEpisodes,
                                onShareClick = { episode ->
                                    feeds.find { it.id == episode.feedId }?.let { ShareEpisode.start(context, episode, it) }
                                },
                                onDetailsClick = { navController.navigate(Screen.EpisodeNotes.createRoute(it)) }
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
    episodes: List<EpisodeEntity>,
    isDefault: Boolean,
    onPlay: () -> Unit,
    onRegenerateQueue: () -> Unit,
    onEpisodeClick: (Long) -> Unit,
    onMyEpisodesClick: (EpisodeEntity) -> Unit,
    onShareClick: (EpisodeEntity) -> Unit,
    onDetailsClick: (Long) -> Unit
) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${episodes.size} episode${if (episodes.size == 1) "" else "s"}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                    modifier = Modifier.weight(1f)
                )
                // The same as "Play All" on the other screens
                Button(onClick = onPlay, enabled = episodes.isNotEmpty()) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Play")
                }
                Spacer(Modifier.width(8.dp))
                // Fills the queue with the episodes as they are now, without playing (§7.4)
                IconButton(onClick = onRegenerateQueue, enabled = episodes.isNotEmpty()) {
                    Icon(Icons.Default.Refresh, contentDescription = "Regenerate queue")
                }
            }
            HorizontalDivider(thickness = 0.5.dp)
        }

        if (episodes.isEmpty()) {
            item {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (isDefault) "Add episodes from their menu" else "No episodes match the current rules",
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                    )
                }
            }
        } else {
            itemsIndexed(episodes, key = { _, ep -> ep.id }) { _, episode ->
                EpisodeListItem(
                    episode = episode,
                    onClick = { onEpisodeClick(episode.id) },
                    onMyEpisodesClick = { onMyEpisodesClick(episode) },
                    onShareClick = { onShareClick(episode) },
                    onDetailsClick = { onDetailsClick(episode.id) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
                )
                HorizontalDivider(modifier = Modifier.padding(start = 76.dp), thickness = 0.5.dp)
            }
        }
    }
}
