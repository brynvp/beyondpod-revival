package mobi.beyondpod.revival.ui.screens.myepisodes

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxDefaults
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import mobi.beyondpod.revival.data.local.entity.DownloadStateEnum
import mobi.beyondpod.revival.data.local.entity.EpisodeEntity
import mobi.beyondpod.revival.data.local.entity.PlayState
import mobi.beyondpod.revival.data.local.entity.isFinished
import mobi.beyondpod.revival.data.local.entity.isQueuedForStreaming
import mobi.beyondpod.revival.service.NewQueue
import mobi.beyondpod.revival.service.PlaybackService
import mobi.beyondpod.revival.ui.components.ALL_FINISHED_MESSAGE
import mobi.beyondpod.revival.ui.components.EpisodeDetailsMenuItem
import mobi.beyondpod.revival.ui.components.MobileDownloadDialog
import mobi.beyondpod.revival.ui.components.MyEpisodesMenuItem
import mobi.beyondpod.revival.ui.components.unfinishedIds
import mobi.beyondpod.revival.ui.navigation.Screen
import mobi.beyondpod.revival.ui.theme.EpisodeInProgress
import mobi.beyondpod.revival.ui.theme.EpisodeStarred
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/**
 * "What to Play" landing screen: My Episodes in the user's own order (§7.5), in the original BeyondPod layout.
 * Drag the handle to reorder, swipe a row or use its menu to remove it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MyEpisodesScreen(
    navController: NavController,
    viewModel: MyEpisodesViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val feedImageUrls by viewModel.feedImageUrls.collectAsState()
    val feedTitles by viewModel.feedTitles.collectAsState()
    val isRefreshing by viewModel.isRefreshing.collectAsState()
    val pendingMobileEpisodeId by viewModel.pendingMobileEpisodeId.collectAsState()
    val myEpisodesPlaylistId by viewModel.myEpisodesPlaylistId.collectAsState()
    val context = LocalContext.current

    if (pendingMobileEpisodeId != null) {
        MobileDownloadDialog(
            onConfirm = viewModel::confirmMobileDownload,
            onOpenSettings = { navController.navigate(Screen.Settings.route) },
            onDismiss = viewModel::dismissMobileWarning
        )
    }

    // The rows as they are on screen. The service makes them the queue once an episode can play.
    val visibleEpisodes = (uiState as? MyEpisodesUiState.Success)?.episodes.orEmpty()
    val visibleIds = visibleEpisodes.map { it.id }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    fun playAll(episodeIds: List<Long>) {
        if (episodeIds.isEmpty()) {
            scope.launch { snackbarHostState.showSnackbar(ALL_FINISHED_MESSAGE) }
            return
        }
        context.startService(PlaybackService.playListIntent(context, NewQueue(episodeIds, myEpisodesPlaylistId)))
    }

    fun remove(episode: EpisodeEntity) {
        viewModel.remove(episode.id)
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar("Removed from My Episodes")
        }
    }

    var showClearDialog by remember { mutableStateOf(false) }
    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Clear My Episodes") },
            text = {
                val count = if (visibleIds.size == 1) "the episode" else "all ${visibleIds.size} episodes"
                Text("Remove $count from My Episodes? The episodes and their downloads are kept.")
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.clear()
                    showClearDialog = false
                }) { Text("Clear", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { showClearDialog = false }) { Text("Cancel") } }
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("What to Play", fontWeight = FontWeight.SemiBold) },
                actions = {
                    FilledTonalIconButton(onClick = { playAll(visibleEpisodes.unfinishedIds()) }, enabled = visibleIds.isNotEmpty()) {
                        Icon(Icons.Default.PlayArrow, contentDescription = "Play All")
                    }
                    IconButton(onClick = { playAll(visibleEpisodes.unfinishedIds().shuffled()) }, enabled = visibleIds.isNotEmpty()) {
                        Icon(Icons.Default.Shuffle, contentDescription = "Shuffle")
                    }
                    IconButton(onClick = { showClearDialog = true }, enabled = visibleIds.isNotEmpty()) {
                        Icon(Icons.Default.ClearAll, contentDescription = "Clear My Episodes")
                    }
                }
            )
        }
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = { viewModel.refresh() },
            modifier = Modifier.padding(innerPadding)
        ) {
            when (val state = uiState) {
                is MyEpisodesUiState.Loading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }

                is MyEpisodesUiState.Error -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(state.message)
                    }
                }

                is MyEpisodesUiState.Success -> {
                    if (state.episodes.isEmpty()) {
                        EmptyWhatToPlay(
                            hasFeeds = feedTitles.isNotEmpty(),
                            onAddFeed = { navController.navigate(Screen.AddFeed.route) }
                        )
                    } else {
                        // The order on screen, which is ahead of the database during and just after a drag. The episodes
                        // themselves come from the state, because that also changes during a drag, while one plays.
                        var order by remember { mutableStateOf(visibleIds) }
                        val rank = order.withIndex().associate { (index, id) -> id to index }
                        val rows = state.episodes.sortedBy { rank[it.id] ?: Int.MAX_VALUE }
                        val currentRows by rememberUpdatedState(rows)

                        val listState = rememberLazyListState()
                        val reorderState = rememberReorderableLazyListState(listState) { from, to ->
                            val ids = currentRows.map { it.id }.toMutableList()
                            val target = ids.indexOf(to.key)
                            if (target >= 0 && ids.remove(from.key)) {
                                ids.add(target, from.key as Long)
                                order = ids
                            }
                        }
                        LaunchedEffect(visibleIds) { if (!reorderState.isAnyItemDragging) order = visibleIds }

                        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                            items(rows, key = { it.id }) { episode ->
                                ReorderableItem(reorderState, key = episode.id) { isDragging ->
                                    val elevation by animateDpAsState(if (isDragging) 6.dp else 0.dp, label = "drag_elevation")
                                    // Not the saveable version: that would still be swiped away when the episode is added again
                                    val threshold = SwipeToDismissBoxDefaults.positionalThreshold
                                    val dismissState = remember {
                                        SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled, threshold)
                                    }
                                    SwipeToDismissBox(
                                        state = dismissState,
                                        backgroundContent = {},
                                        onDismiss = { remove(episode) }
                                    ) {
                                        Surface(shadowElevation = elevation) {
                                            WhatToPlayRow(
                                                episode = episode,
                                                feedTitle = feedTitles[episode.feedId],
                                                feedImageUrl = feedImageUrls[episode.feedId],
                                                onClick = {
                                                    context.startService(
                                                        PlaybackService.playListIntent(
                                                            context,
                                                            NewQueue(rows.map { it.id }, myEpisodesPlaylistId),
                                                            episode.id
                                                        )
                                                    )
                                                    navController.navigate(Screen.FullPlayer.route)
                                                },
                                                onDownloadClick = { viewModel.downloadEpisode(episode) },
                                                onRemoveClick = { remove(episode) },
                                                onDetailsClick = {
                                                    navController.navigate(Screen.EpisodeNotes.createRoute(episode.id))
                                                },
                                                dragHandleModifier = Modifier.draggableHandle(
                                                    onDragStopped = { viewModel.reorder(currentRows.map { it.id }) }
                                                )
                                            )
                                        }
                                    }
                                    HorizontalDivider(
                                        modifier = Modifier.padding(start = 88.dp),
                                        thickness = 0.5.dp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Episode row styled to match original BeyondPod "What to Play":
 *   [artwork]  DATE • FEED NAME
 *              Episode Title (bold, 2 lines)
 *              description preview (2 lines, muted)
 *              ▶  duration          [download state]
 * with the menu and the drag handle on the right.
 */
@Composable
private fun WhatToPlayRow(
    episode: EpisodeEntity,
    feedTitle: String?,
    feedImageUrl: String?,
    onClick: () -> Unit,
    onDownloadClick: () -> Unit,
    onRemoveClick: () -> Unit,
    onDetailsClick: () -> Unit,
    dragHandleModifier: Modifier
) {
    val alpha = if (episode.isFinished) 0.45f else 1f

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "Play ${episode.title}", onClick = onClick)
            .alpha(alpha)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top
    ) {
        // Square artwork
        val artUrl = episode.imageUrl ?: feedImageUrl
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            if (artUrl != null) {
                AsyncImage(
                    model = artUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxHeight()
                )
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {

            // "19 APR  •  FEED NAME"
            val datePart = formatDateShort(episode.pubDate)
            val feedPart = feedTitle?.uppercase(Locale.getDefault())
            val metaLine = if (!feedPart.isNullOrBlank()) "$datePart  •  $feedPart" else datePart
            Text(
                text = metaLine,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(Modifier.height(3.dp))

            // Episode title — bold for new, normal for played
            Text(
                text = episode.title,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = if (episode.playState == PlayState.NEW) FontWeight.Bold else FontWeight.Normal
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            // Description (2 lines)
            if (episode.description.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = episode.description.trim(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Progress bar for in-progress episodes
            if (episode.playState == PlayState.IN_PROGRESS && episode.playedFraction > 0f) {
                Spacer(Modifier.height(5.dp))
                LinearProgressIndicator(
                    progress = { episode.playedFraction },
                    modifier = Modifier.fillMaxWidth(),
                    color = EpisodeInProgress,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }

            Spacer(Modifier.height(6.dp))

            // Action row: ▶  duration  ·  [download icon]
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(4.dp))
                if (episode.duration > 0L) {
                    Text(
                        text = formatDurationBp(episode.duration),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                    )
                }

                Spacer(Modifier.weight(1f))

                // Download state indicator
                when (if (episode.isQueuedForStreaming) DownloadStateEnum.NOT_DOWNLOADED else episode.downloadState) {
                    DownloadStateEnum.DOWNLOADED -> Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "Downloaded",
                        tint = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.8f),
                        modifier = Modifier.size(18.dp)
                    )
                    DownloadStateEnum.QUEUED,
                    DownloadStateEnum.DOWNLOADING -> Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = "Downloading",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    DownloadStateEnum.FAILED -> IconButton(
                        onClick = onDownloadClick, // tap to retry
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = "Download failed — tap to retry",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    else -> IconButton(
                        onClick = onDownloadClick,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = "Download episode",
                            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            var menuExpanded by remember { mutableStateOf(false) }
            val tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
            Box {
                IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.MoreVert, contentDescription = "More options", tint = tint, modifier = Modifier.size(20.dp))
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    MyEpisodesMenuItem(isInMyEpisodes = true) {
                        menuExpanded = false
                        onRemoveClick()
                    }
                    EpisodeDetailsMenuItem {
                        menuExpanded = false
                        onDetailsClick()
                    }
                }
            }
            Box(modifier = dragHandleModifier.size(40.dp), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.DragHandle, contentDescription = "Drag to reorder", tint = tint)
            }
        }
    }
}

@Composable
private fun EmptyWhatToPlay(hasFeeds: Boolean, onAddFeed: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "Nothing to play yet",
                style = MaterialTheme.typography.titleMedium
            )
            if (hasFeeds) {
                Text(
                    text = "New downloads appear here. To add an episode yourself, choose \"Add to My Episodes\" in its menu.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp)
                )
            } else {
                TextButton(onClick = onAddFeed) {
                    Text("Subscribe to a podcast to get started")
                }
            }
        }
    }
}

// Top-level singleton — SimpleDateFormat is not thread-safe but Compose renders on the main
// thread so a single shared instance is safe here and avoids 50+ allocations per frame.
private val DATE_FMT = SimpleDateFormat("d MMM", Locale.getDefault())

/** "19 APR" style — day + abbreviated month, uppercase */
private fun formatDateShort(epochMs: Long): String {
    if (epochMs == 0L) return ""
    return DATE_FMT.format(Date(epochMs)).uppercase(Locale.getDefault())
}

/** "65 min" for under an hour, "1h 5m" for longer */
private fun formatDurationBp(ms: Long): String {
    val hours = TimeUnit.MILLISECONDS.toHours(ms)
    val minutes = TimeUnit.MILLISECONDS.toMinutes(ms) % 60
    return if (hours > 0) "${hours}h ${minutes}m" else "$minutes min"
}
