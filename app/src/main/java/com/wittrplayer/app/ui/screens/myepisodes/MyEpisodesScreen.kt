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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import com.wittrplayer.app.data.settings.ListArtwork
import com.wittrplayer.app.ui.components.CardStyle
import com.wittrplayer.app.ui.components.EpisodeSelectionBar
import com.wittrplayer.app.ui.components.LocalCardPlayer
import com.wittrplayer.app.ui.components.TextBesideButton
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.Dp
import com.wittrplayer.app.ui.components.EpisodeCard
import com.wittrplayer.app.ui.components.CARD_GAP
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
import com.wittrplayer.app.ui.frame.clearOfPlayer

/**
 * "What to Play" landing screen: My Episodes in the user's own order (§7.5), in the original BeyondPod layout.
 * The menu of a card moves it up, down or to the top, and removes it. "Reorder" in the menu of the screen shows a handle on every card
 * until "Done". A swipe never changes a row, here or on any other screen.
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

    val actions = rememberEpisodeActions(navController, canSelect = true)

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

    // While the user orders the list: every card has a handle, and nothing else on it can be hit by accident
    var isReordering by rememberSaveable { mutableStateOf(false) }
    if (visibleIds.size < 2 || actions.selection.isSelecting) isReordering = false
    BackHandler(isReordering) { isReordering = false }
    val artwork = LocalCardPlayer.current.listArtwork()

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
            if (actions.selection.isSelecting) EpisodeSelectionBar(actions) { visibleIds } else AppBar(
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
                        if (isReordering) entry("Done reordering", Icons.Default.Check) { isReordering = false }
                        else entry("Reorder", Icons.Default.SwapVert, visibleIds.size > 1) { isReordering = true }
                        entry("Search podcasts", Icons.Default.Search) { navController.navigate(Screen.PodcastSearch.route) }
                        entry("Update all", Icons.Default.Refresh) { viewModel.refresh() }
                        entry("Clear My Episodes", Icons.Default.ClearAll, hasEpisodes) { showClearDialog = true }
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(Modifier.padding(innerPadding)) {
        if (isReordering) Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
            TextBesideButton(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                button = { TextButton(onClick = { isReordering = false }) { Text("Done", softWrap = false) } }
            ) { Text("Drag a handle to move an episode.", style = MaterialTheme.typography.bodyMedium) }
        }
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = { viewModel.refresh() },
            modifier = Modifier.weight(1f)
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
                        // After a move from the menu at the top of the list, see move()
                        var staysAtTop by remember { mutableStateOf(false) }
                        LaunchedEffect(order) {
                            if (staysAtTop) {
                                staysAtTop = false
                                listState.scrollToItem(0)
                            }
                        }

                        LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = CARD_GAP / 2).clearOfPlayer()) {
                            itemsIndexed(rows, key = { _, episode -> episode.id }) { index, episode ->
                                // The same as a drag, for whoever cannot drag: a screen reader, a switch, a keyboard
                                fun move(by: Int) {
                                    val moved = movedBy(currentRows.map { it.id }, episode.id, by.coerceAtLeast(-index)) ?: return
                                    // A list keeps its place by the card at its top. At the top of the list that would put the card
                                    // that is first now above the screen
                                    if (listState.firstVisibleItemIndex == 0) {
                                        listState.requestScrollToItem(0, listState.firstVisibleItemScrollOffset)
                                        staysAtTop = true
                                    }
                                    order = moved
                                    viewModel.reorder(moved)
                                }
                                ReorderableItem(reorderState, key = episode.id) { isDragging ->
                                    val elevation by animateDpAsState(if (isDragging) 6.dp else 0.dp, label = "drag_elevation")
                                    WhatToPlayRow(
                                        episode = episode,
                                        feedTitle = feedTitles[episode.feedId],
                                        feedImageUrl = feedImageUrls[episode.feedId],
                                        onClick = {
                                            context.startService(
                                                PlaybackService.playListIntent(context, NewQueue(rows.map { it.id }, myEpisodesPlaylistId), episode.id)
                                            )
                                        },
                                        actions = actions,
                                        dragHandleModifier = if (!isReordering) null
                                            else Modifier.draggableHandle(onDragStopped = { viewModel.reorder(currentRows.map { it.id }) }),
                                        extras = listOfNotNull(
                                            ExtraMenuItem("Move to top", Icons.Default.VerticalAlignTop) { move(-rows.size) }.takeIf { index > 0 },
                                            ExtraMenuItem("Move up", Icons.Default.ArrowUpward) { move(-1) }.takeIf { index > 0 },
                                            ExtraMenuItem("Move down", Icons.Default.ArrowDownward) { move(1) }.takeIf { index < rows.lastIndex }
                                        ),
                                        elevation = elevation,
                                        artwork = artwork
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

/** The card of an episode in My Episodes. [dragHandleModifier] is there only while the user orders the list. */
@Composable
internal fun WhatToPlayRow(
    episode: EpisodeEntity,
    feedTitle: String?,
    feedImageUrl: String?,
    onClick: () -> Unit,
    actions: EpisodeActions,
    dragHandleModifier: Modifier?,
    extras: List<ExtraMenuItem> = emptyList(),
    elevation: Dp = 0.dp,
    artwork: ListArtwork = ListArtwork.PODCAST
) = EpisodeCard(
    episode, onClick, actions, feedTitle = feedTitle, feedImageUrl = feedImageUrl, extras = extras, dragHandle = dragHandleModifier, elevation = elevation,
    style = CardStyle.MY_EPISODES, artwork = artwork
)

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
