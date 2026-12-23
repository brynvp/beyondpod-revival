package com.wittrplayer.app.ui.screens.player

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.wittrplayer.app.service.PlaybackService
import com.wittrplayer.app.ui.components.EpisodeActions
import com.wittrplayer.app.ui.components.EpisodeMenu
import com.wittrplayer.app.ui.components.rememberEpisodeActions
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** What the player plays now and after that. Opens from the full player and from the mini-player. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpNextSheet(navController: NavController, onDismiss: () -> Unit, viewModel: UpNextViewModel = hiltViewModel()) {
    val upNext by viewModel.upNext.collectAsState()
    val actions = rememberEpisodeActions(navController)
    val context = LocalContext.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        upNext?.let { shown ->
            UpNextList(
                shown, actions,
                // Also works for an episode whose feed was removed: the service then plays the address kept in the queue
                onPlay = { item ->
                    context.startService(
                        PlaybackService.playQueueItemIntent(context, item.snapshotItem.episodeId, item.snapshotItem.position)
                    )
                },
                onRemove = { viewModel.remove(it.snapshotItem.id) },
                onReorder = { items -> viewModel.reorder(items.map { it.snapshotItem.id }) },
                onClear = viewModel::clear
            )
        }
    }
}

/**
 * The current episode, marked and fixed in its place, then the ones that follow. Those move with the drag handle and go
 * with a swipe. A new order is saved on drop, not during the drag.
 */
@Composable
internal fun UpNextList(
    upNext: UpNext,
    actions: EpisodeActions,
    onPlay: (QueueItem) -> Unit,
    onRemove: (QueueItem) -> Unit,
    onReorder: (List<QueueItem>) -> Unit,
    onClear: () -> Unit
) {
    var isClearing by remember { mutableStateOf(false) }
    Column {
        upNext.current?.let { current ->
            SectionHeader("Now playing")
            QueueRow(current, actions, isCurrent = true)
            HorizontalDivider()
        }
        SectionHeader("Up next") {
            if (upNext.following.isNotEmpty()) TextButton(onClick = { isClearing = true }) { Text("Clear") }
        }
        if (upNext.following.isEmpty()) {
            Text(
                "Nothing. Playback stops after this episode.".takeIf { upNext.current != null } ?: "Nothing. Play an episode to start.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 32.dp)
            )
        }
        // A new queue starts with a new list: the swipe state of a row from the old one would crash the layout
        key(upNext.snapshotId) {
            val rows = remember(upNext.following) { upNext.following.toMutableStateList() }   // follows the finger, not the database
            val listState = rememberLazyListState()
            val reorderState = rememberReorderableLazyListState(listState) { from, to -> rows.add(to.index, rows.removeAt(from.index)) }
            LazyColumn(state = listState) {
                items(rows, key = { it.snapshotItem.id }) { item ->
                    ReorderableItem(reorderState, key = item.snapshotItem.id) { isDragging ->
                        val elevation by animateDpAsState(if (isDragging) 6.dp else 0.dp, label = "drag_elevation")
                        val dismissState = rememberSwipeToDismissBoxState()
                        LaunchedEffect(dismissState.currentValue) {
                            if (dismissState.currentValue != SwipeToDismissBoxValue.Settled) onRemove(item)
                        }
                        SwipeToDismissBox(dismissState, backgroundContent = {}) {
                            QueueRow(
                                item, actions, isCurrent = false, elevation = elevation,
                                modifier = Modifier.clickable(onClickLabel = "Play episode") { onPlay(item) },
                                dragHandle = Modifier.draggableHandle(onDragStopped = { onReorder(rows.toList()) })
                            )
                        }
                    }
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

@Composable
private fun SectionHeader(title: String, action: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f).padding(vertical = 12.dp)
        )
        action()
    }
}

/** @param dragHandle null for the episode that plays now, which keeps its place */
@Composable
private fun QueueRow(
    item: QueueItem,
    actions: EpisodeActions,
    isCurrent: Boolean,
    modifier: Modifier = Modifier,
    elevation: Dp = 0.dp,
    dragHandle: Modifier? = null
) {
    val container = if (isCurrent) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
    ListItem(
        headlineContent = { Text(item.episode?.title ?: item.snapshotItem.episodeTitleSnapshot, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = item.snapshotItem.feedTitleSnapshot.takeIf { it.isNotBlank() }?.let { podcast ->
            { Text(podcast, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        },
        leadingContent = if (!isCurrent) null else {
            { Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = "Now playing", tint = MaterialTheme.colorScheme.primary) }
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                item.episode?.let { EpisodeMenu(it, actions) }   // nothing to do with an episode whose feed was removed
                if (dragHandle != null) Box(dragHandle.size(48.dp), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.DragHandle, contentDescription = "Drag to reorder", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        colors = ListItemDefaults.colors(containerColor = container),
        shadowElevation = elevation,
        modifier = modifier
    )
}
