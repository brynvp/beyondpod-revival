package com.wittrplayer.app.ui.screens.player

import com.wittrplayer.app.data.settings.ListArtwork
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistRemove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wittrplayer.app.service.PlaybackService
import com.wittrplayer.app.ui.components.EpisodeActions
import com.wittrplayer.app.ui.components.EpisodeMenu
import com.wittrplayer.app.ui.components.ExtraMenuItem
import com.wittrplayer.app.ui.components.MiddleText
import com.wittrplayer.app.ui.frame.Artwork
import com.wittrplayer.app.ui.frame.FooterGrid
import com.wittrplayer.app.ui.frame.FooterItem
import com.wittrplayer.app.ui.frame.Panel
import com.wittrplayer.app.ui.frame.PanelColumn
import com.wittrplayer.app.ui.frame.PanelFooter
import com.wittrplayer.app.ui.frame.PanelHeader
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.ui.theme.LocalFrameColors
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/**
 * The right panel: what the player plays now and after that, and the way to the screens that are not about one podcast.
 *
 * @param upNext null while it is being read
 * @param position where the player is in an episode, or null when that one is not loaded
 */
@Composable
fun UpNextPanel(
    upNext: UpNext?, actions: EpisodeActions, position: (episodeId: Long) -> Long?, viewModel: UpNextViewModel, onOpen: (route: String) -> Unit,
    onFooterHeight: (Int) -> Unit = {}, artwork: ListArtwork = ListArtwork.PODCAST
) {
    val context = LocalContext.current
    PanelColumn(Panel.UP_NEXT) {
        val shown = upNext ?: UpNext()
        val currentPosition = { shown.current?.let { position(it.snapshotItem.episodeId) } }
        val summary by remember(shown) { derivedStateOf { shown.summary(currentPosition()) } }   // follows the player, but changes once a minute
        PanelHeader(Panel.UP_NEXT.title, summary)
        Box(Modifier.weight(1f)) {
            if (upNext != null) UpNextList(
                upNext, actions,
                // Also works for an episode whose feed was removed: the service then plays the address kept in the queue
                onPlay = { item ->
                    context.startService(PlaybackService.playQueueItemIntent(context, item.snapshotItem.episodeId, item.snapshotItem.position))
                },
                onRemove = { viewModel.remove(it.snapshotItem.id) },
                onReorder = { items -> viewModel.reorder(items.map { it.snapshotItem.id }) },
                onClear = viewModel::clear,
                currentPosition = currentPosition, artwork = artwork
            )
        }
        PanelFooter(onFooterHeight) {
            // On a phone on its side, one row where that fits, so that the list keeps some room
            val isLow = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() < 480.dp }
            FooterGrid(
                listOf(
                    FooterItem("Downloads", Icons.Default.Download) { onOpen(Screen.Downloads.route) },
                    FooterItem("Playlists", Icons.AutoMirrored.Filled.PlaylistPlay) { onOpen(Screen.SmartPlaylists.route) },
                    FooterItem("Settings", Icons.Default.Settings) { onOpen(Screen.Settings.route) },
                    FooterItem("Help", Icons.AutoMirrored.Filled.HelpOutline) { onOpen(Screen.Help.route) },
                    FooterItem("About", Icons.Outlined.Info) { onOpen(Screen.About.route) }
                ),
                oneRow = isLow
            )
        }
    }
}

/**
 * The current episode, marked and fixed in its place, then the ones that follow. Those move with the drag handle or with their menu, which
 * also removes them. A new order is saved on drop, not during the drag.
 */
@Composable
internal fun UpNextList(
    upNext: UpNext,
    actions: EpisodeActions,
    onPlay: (QueueItem) -> Unit,
    onRemove: (QueueItem) -> Unit,
    onReorder: (List<QueueItem>) -> Unit,
    onClear: () -> Unit,
    currentPosition: () -> Long? = { null },
    artwork: ListArtwork = ListArtwork.PODCAST
) {
    var isClearing by remember { mutableStateOf(false) }
    // A new queue starts with a new list, at the top
    key(upNext.snapshotId) {
        val rows = remember(upNext.following) { upNext.following.toMutableStateList() }   // follows the finger, not the database
        val currentRows by rememberUpdatedState(rows)
        val listState = rememberLazyListState()
        val reorderState = rememberReorderableLazyListState(listState) { from, to ->
            // By key, because the current episode and the heading are in the list as well
            val target = currentRows.indexOfFirst { it.snapshotItem.id == to.key }
            val moved = currentRows.indexOfFirst { it.snapshotItem.id == from.key }
            if (target >= 0 && moved >= 0) currentRows.add(target, currentRows.removeAt(moved))
        }
        fun move(item: QueueItem, by: Int) {
            val index = rows.indexOf(item)
            if (index < 0 || index + by !in rows.indices) return
            rows.add(index + by, rows.removeAt(index))
            onReorder(rows.toList())
        }
        LazyColumn(state = listState) {
            upNext.current?.let { current ->
                item(key = "current") {
                    val time by remember(current) { derivedStateOf { current.remaining(currentPosition())?.let { "${playingTime(it)} left" } } }
                    QueueRow(current, actions, time, isCurrent = true, artwork = artwork)
                }
            }
            if (upNext.following.isEmpty()) item(key = "nothing") {
                Text(
                    if (upNext.current != null) "Nothing. Playback stops after this episode." else "Nothing. Play an episode to start.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)
                )
            } else item(key = "heading") {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "After this", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { isClearing = true }) { Text("Clear") }
                }
            }
            itemsIndexed(rows, key = { _, item -> item.snapshotItem.id }) { index, item ->
                ReorderableItem(reorderState, key = item.snapshotItem.id) { isDragging ->
                    val elevation by animateDpAsState(if (isDragging) 6.dp else 0.dp, label = "drag_elevation")
                    QueueRow(
                        item, actions, item.remaining()?.let(::playingTime), isCurrent = false, elevation = elevation, artwork = artwork,
                        modifier = Modifier.clickable(onClickLabel = "Play episode") { onPlay(item) },
                        extras = listOfNotNull(
                            ExtraMenuItem("Play now", Icons.Default.PlayArrow) { onPlay(item) },
                            ExtraMenuItem("Move up", Icons.Default.ArrowUpward) { move(item, -1) }.takeIf { index > 0 },
                            ExtraMenuItem("Move down", Icons.Default.ArrowDownward) { move(item, 1) }.takeIf { index < rows.lastIndex },
                            ExtraMenuItem("Remove from Up next", Icons.Default.PlaylistRemove) { onRemove(item) }
                        ),
                        dragHandle = Modifier.draggableHandle(onDragStopped = { onReorder(rows.toList()) })
                    )
                }
            }
        }
    }
    if (isClearing) {
        AlertDialog(
            onDismissRequest = { isClearing = false },
            title = { Text("Clear Up next?") },
            text = { Text("Playback stops after this episode. The episodes, their downloads and My Episodes do not change.") },
            confirmButton = {
                TextButton(onClick = { isClearing = false; onClear() }) { Text("Clear", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { isClearing = false }) { Text("Cancel") } }
        )
    }
}

/** @param extras and [dragHandle] are empty for the episode that plays now, which keeps its place */
@Composable
private fun QueueRow(
    item: QueueItem,
    actions: EpisodeActions,
    time: String?,
    isCurrent: Boolean,
    modifier: Modifier = Modifier,
    elevation: Dp = 0.dp,
    extras: List<ExtraMenuItem> = emptyList(),
    dragHandle: Modifier? = null,
    artwork: ListArtwork = ListArtwork.PODCAST
) {
    val line = LocalFrameColors.current.line
    Surface(color = if (isCurrent) MaterialTheme.colorScheme.secondaryContainer else LocalFrameColors.current.panel, shadowElevation = elevation) {
        Column(modifier) {
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box((dragHandle ?: Modifier).size(48.dp), contentAlignment = Alignment.Center) {
                    if (isCurrent) Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = "Now playing", tint = MaterialTheme.colorScheme.onSecondaryContainer)
                    else Icon(Icons.Default.DragHandle, contentDescription = "Drag to reorder", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Artwork(item.picture(artwork), 44.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    MiddleText(
                        item.episode?.title ?: item.snapshotItem.episodeTitleSnapshot, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface, maxLines = 2
                    )
                    val details = listOfNotNull(time, item.snapshotItem.feedTitleSnapshot.takeIf { it.isNotBlank() }).joinToString(" · ")
                    if (details.isNotEmpty()) Text(
                        details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                if (item.episode != null || extras.isNotEmpty()) EpisodeMenu(item.episode, actions, MaterialTheme.colorScheme.onSurfaceVariant, extras)
            }
            HorizontalDivider(color = line)
        }
    }
}
