package com.wittrplayer.app.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlaylistRemove
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.local.entity.isFinished
import com.wittrplayer.app.data.local.entity.isOnItsWay
import com.wittrplayer.app.ui.frame.AppBar
import com.wittrplayer.app.ui.frame.MoreMenu
import com.wittrplayer.app.ui.frame.episodes

/**
 * The episodes that the user ticked in the list of one screen. A long press on a card, or "Select" in its menu, starts it; Back, the
 * arrow of the bar or an action ends it.
 */
@Stable
class EpisodeSelection(initial: Set<Long>? = null) {
    /** What is ticked, or null when nothing is being selected. */
    var ids: Set<Long>? by mutableStateOf(initial)
        private set

    val isSelecting: Boolean get() = ids != null
    val count: Int get() = ids?.size ?: 0

    fun isSelected(episodeId: Long): Boolean = ids?.contains(episodeId) == true

    /** Ticks an episode or takes the tick away. The first one starts the selection. */
    fun toggle(episodeId: Long) { ids = ids.orEmpty().let { if (episodeId in it) it - episodeId else it + episodeId } }

    fun selectAll(episodeIds: List<Long>) { ids = episodeIds.toSet() }

    fun stop() { ids = null }

    companion object {
        /** Kept when the phone is turned. The first number says whether a selection is going on. */
        val Saver = listSaver<EpisodeSelection, Long>(
            save = { selection -> selection.ids?.let { listOf(1L) + it } ?: listOf(0L) },
            restore = { saved -> EpisodeSelection(if (saved.firstOrNull() == 1L) saved.drop(1).toSet() else null) }
        )
    }
}

/** What can be done with several episodes at once. */
enum class BulkAction(val label: String) {
    DOWNLOAD("Download"), DELETE_DOWNLOAD("Delete download"), MARK_PLAYED("Mark played"), MARK_UNPLAYED("Mark unplayed"),
    ADD_TO_MY_EPISODES("Add to My Episodes"), REMOVE_FROM_MY_EPISODES("Remove from My Episodes"), ADD_TO_UP_NEXT("Add to Up next");

    /**
     * Whether this does anything for [episode]. The others of a selection are left as they are.
     *
     * @param isOwnFile true in a folder on the phone, whose files the app neither downloads nor deletes
     * @param isInUpNext it plays now or waits behind what plays
     */
    fun appliesTo(episode: EpisodeEntity, isOwnFile: Boolean, isInUpNext: Boolean): Boolean = when (this) {
        DOWNLOAD                -> !isOwnFile && episode.downloadState != DownloadStateEnum.DOWNLOADED && !episode.isOnItsWay
        // A protected episode is never deleted, whoever asks
        DELETE_DOWNLOAD         -> !isOwnFile && episode.downloadState == DownloadStateEnum.DOWNLOADED && !episode.isProtected
        MARK_PLAYED             -> !episode.isFinished
        MARK_UNPLAYED           -> episode.playState != PlayState.NEW
        ADD_TO_MY_EPISODES      -> !episode.isInMyEpisodes
        REMOVE_FROM_MY_EPISODES -> episode.isInMyEpisodes
        ADD_TO_UP_NEXT          -> !isInUpNext
    }
}

/** The files that the user is asked about before they go. [protectedKept] of the selected episodes are protected and stay. */
class BulkDelete(val episodes: List<EpisodeEntity>, val protectedKept: Int) {
    val question: String get() = if (episodes.size == 1) "Delete 1 download?" else "Delete ${episodes.size} downloads?"

    val explanation: String
        get() = listOfNotNull(
            if (episodes.size == 1) "The file of 1 episode is deleted from this phone." else "The files of ${episodes(episodes.size)} are deleted from this phone.",
            "What you played is kept.",
            when (protectedKept) {
                0    -> null
                1    -> "1 protected episode is kept."
                else -> "$protectedKept protected episodes are kept."
            }
        ).joinToString(" ")
}

private val BulkAction.icon: ImageVector
    get() = when (this) {
        BulkAction.DOWNLOAD                -> Icons.Default.Download
        BulkAction.DELETE_DOWNLOAD         -> Icons.Default.Delete
        BulkAction.MARK_PLAYED             -> Icons.Default.CheckCircle
        BulkAction.MARK_UNPLAYED           -> Icons.Default.RadioButtonUnchecked
        BulkAction.ADD_TO_MY_EPISODES      -> Icons.AutoMirrored.Filled.PlaylistAdd
        BulkAction.REMOVE_FROM_MY_EPISODES -> Icons.Default.PlaylistRemove
        BulkAction.ADD_TO_UP_NEXT          -> Icons.AutoMirrored.Filled.QueueMusic
    }

/**
 * In place of the title bar while the user selects episodes: how many are ticked, "Select all", and what to do with them.
 *
 * @param allIds every episode of the list, in its order, also the ones further down that are not loaded
 */
@Composable
fun EpisodeSelectionBar(actions: EpisodeActions, allIds: () -> List<Long>) {
    val selection = actions.selection
    val player = LocalCardPlayer.current
    AppBar(
        "${selection.count} selected", onBack = selection::stop,
        actions = { IconButton(onClick = { selection.selectAll(allIds()) }) { Icon(Icons.Default.SelectAll, contentDescription = "Select all") } },
        menuButton = {
            MoreMenu("Actions for the selected episodes") { close ->
                DropdownMenuItem(
                    text = { Text("Select all") }, leadingIcon = { Icon(Icons.Default.SelectAll, contentDescription = null) },
                    onClick = { close(); selection.selectAll(allIds()) }
                )
                for (action in BulkAction.entries) DropdownMenuItem(
                    text = { Text(action.label) },
                    leadingIcon = {
                        Icon(action.icon, contentDescription = null, tint = if (action == BulkAction.DELETE_DOWNLOAD) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                    enabled = selection.count > 0,
                    onClick = {
                        close()
                        // In the order of the list, which is the order in which they join Up next
                        val ticked = selection.ids.orEmpty()
                        actions.runBulk(action, allIds().filter { it in ticked } + (ticked - allIds().toSet()), player)
                        selection.stop()
                    }
                )
            }
        }
    )
}

/** Asks before the files of several episodes go, and says how many. */
@Composable
internal fun BulkDeleteDialog(delete: BulkDelete, onDelete: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (delete.episodes.isEmpty()) "Nothing to delete" else delete.question) },
        text = { Text(if (delete.episodes.isEmpty()) "The selected episodes are protected, so their downloads are kept." else delete.explanation) },
        confirmButton = {
            if (delete.episodes.isEmpty()) TextButton(onClick = onDismiss) { Text("OK") }
            else TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { if (delete.episodes.isNotEmpty()) TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
