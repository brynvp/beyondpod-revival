package com.wittrplayer.app.ui.screens.myepisodes

import com.wittrplayer.app.ui.navigation.navigateOnce
import com.wittrplayer.app.ui.frame.AppBar
import com.wittrplayer.app.ui.frame.MoreMenu
import com.wittrplayer.app.data.parser.HtmlText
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.local.entity.isFinished
import com.wittrplayer.app.service.NewQueue
import com.wittrplayer.app.service.PlaybackService
import com.wittrplayer.app.ui.components.ALL_FINISHED_MESSAGE
import com.wittrplayer.app.ui.components.DownloadIndicator
import com.wittrplayer.app.ui.components.EpisodeActions
import com.wittrplayer.app.ui.components.EpisodeMenu
import com.wittrplayer.app.ui.components.ExtraMenuItem
import com.wittrplayer.app.ui.components.rememberEpisodeActions
import com.wittrplayer.app.ui.components.unfinishedIds
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.ui.theme.EpisodeInProgress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/**
 * "What to Play" landing screen: My Episodes in the user's own order (§7.5), in the original BeyondPod layout.
 * Drag the handle to reorder. The menu of a row removes it. A swipe never changes a row, here or on any other screen.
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
    val myEpisodesPlaylistId by viewModel.myEpisodesPlaylistId.collectAsState()
    val context = LocalContext.current

    val actions = rememberEpisodeActions(navController)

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
            AppBar(
                "My Episodes", onBack = null,
                menuButton = {
                    MoreMenu { close ->
                        @Composable
                        fun entry(text: String, icon: ImageVector, isEnabled: Boolean = true, onClick: () -> Unit) = DropdownMenuItem(
                            text = { Text(text) }, leadingIcon = { Icon(icon, contentDescription = null) }, enabled = isEnabled,
                            onClick = { close(); onClick() }
                        )
                        val hasEpisodes = visibleIds.isNotEmpty()
                        entry("Play All", Icons.Default.PlayArrow, hasEpisodes) { playAll(visibleEpisodes.unfinishedIds()) }
                        entry("Shuffle", Icons.Default.Shuffle, hasEpisodes) { playAll(visibleEpisodes.unfinishedIds().shuffled()) }
                        entry("Search podcasts", Icons.Default.Search) { navController.navigate(Screen.PodcastSearch.route) }
                        entry("Update all", Icons.Default.Refresh) { viewModel.refresh() }
                        entry("Clear My Episodes", Icons.Default.ClearAll, hasEpisodes) { showClearDialog = true }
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
                            itemsIndexed(rows, key = { _, episode -> episode.id }) { index, episode ->
                                // The same as a drag, for whoever cannot drag: a screen reader, a switch, a keyboard
                                fun move(by: Int) {
                                    val moved = movedBy(currentRows.map { it.id }, episode.id, by) ?: return
                                    order = moved
                                    viewModel.reorder(moved)
                                }
                                ReorderableItem(reorderState, key = episode.id) { isDragging ->
                                    val elevation by animateDpAsState(if (isDragging) 6.dp else 0.dp, label = "drag_elevation")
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
                                                navController.navigateOnce(Screen.FullPlayer.route)
                                            },
                                            actions = actions,
                                            dragHandleModifier = Modifier.draggableHandle(
                                                onDragStopped = { viewModel.reorder(currentRows.map { it.id }) }
                                            ),
                                            extras = listOfNotNull(
                                                ExtraMenuItem("Move up", Icons.Default.ArrowUpward) { move(-1) }.takeIf { index > 0 },
                                                ExtraMenuItem("Move down", Icons.Default.ArrowDownward) { move(1) }.takeIf { index < rows.lastIndex }
                                            )
                                        )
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
/** [ids] with [id] moved [by] places, or null when it cannot move that far. */
internal fun movedBy(ids: List<Long>, id: Long, by: Int): List<Long>? {
    val index = ids.indexOf(id)
    if (index < 0 || by == 0 || index + by !in ids.indices) return null
    return ids.toMutableList().apply { add(index + by, removeAt(index)) }
}

@Composable
internal fun WhatToPlayRow(
    episode: EpisodeEntity,
    feedTitle: String?,
    feedImageUrl: String?,
    onClick: () -> Unit,
    actions: EpisodeActions,
    dragHandleModifier: Modifier,
    extras: List<ExtraMenuItem> = emptyList()
) {
    val isDimmed = episode.isFinished   // with a solid colour, because see-through text is too hard to read

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "Play ${episode.title}", onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top
    ) {
        // Square artwork
        val artUrl = episode.imageUrl ?: feedImageUrl
        Box(
            modifier = Modifier
                .size(64.dp)
                .alpha(if (isDimmed) 0.45f else 1f)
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
            val feedPart = feedTitle?.uppercase(LocalConfiguration.current.locales[0])
            val metaLine = if (!feedPart.isNullOrBlank()) "$datePart  •  $feedPart" else datePart
            Text(
                text = metaLine,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                color = if (isDimmed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            // Description (2 lines)
            val description = remember(episode.description) { HtmlText.plain(episode.description) }
            if (description.isNotEmpty()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(Modifier.weight(1f))

                if (episode.isProtected && !actions.isOwnFile(episode)) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = "Protected from deletion",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                }

                DownloadIndicator(episode, actions)
            }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val tint = MaterialTheme.colorScheme.onSurfaceVariant
            EpisodeMenu(episode, actions, tint, extras)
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
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
