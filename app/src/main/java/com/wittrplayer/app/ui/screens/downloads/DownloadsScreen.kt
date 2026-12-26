package com.wittrplayer.app.ui.screens.downloads

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.wittrplayer.app.data.repository.DownloadProgress.Stage
import com.wittrplayer.app.service.NewQueue
import com.wittrplayer.app.service.PlaybackService
import com.wittrplayer.app.ui.components.CARD_GAP
import com.wittrplayer.app.ui.components.EpisodeListItem
import com.wittrplayer.app.ui.components.FailureMessage
import com.wittrplayer.app.ui.components.FeedCover
import com.wittrplayer.app.ui.components.MiddleText
import com.wittrplayer.app.ui.components.OptionPickerDialog
import com.wittrplayer.app.ui.components.EpisodeSelectionBar
import com.wittrplayer.app.ui.components.rememberEpisodeActions
import com.wittrplayer.app.ui.frame.AppBar
import com.wittrplayer.app.ui.frame.MoreMenu
import com.wittrplayer.app.ui.frame.episodes
import com.wittrplayer.app.ui.frame.clearOfPlayer

/**
 * Downloads, from top to bottom: the space they take, what needs attention, what downloads now, and what is on the phone, by podcast.
 * The folders that the user added are not here: those files are their own.
 */
@Composable
fun DownloadsScreen(navController: NavController, viewModel: DownloadsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val active by viewModel.active.collectAsStateWithLifecycle()   // nothing asks for progress in the background
    val open by viewModel.open.collectAsStateWithLifecycle()
    val openEpisodes by viewModel.openEpisodes.collectAsStateWithLifecycle()
    val actions = rememberEpisodeActions(navController, canSelect = true)
    val context = LocalContext.current
    var isCancelling by rememberSaveable { mutableStateOf(false) }
    var isSorting by rememberSaveable { mutableStateOf(false) }
    var cleanUp by remember { mutableStateOf<CleanUp?>(null) }

    if (isCancelling) AlertDialog(
        onDismissRequest = { isCancelling = false },
        title = { Text("Cancel all downloads") },
        text = { Text("Stop every download that waits or runs? Episodes that are already downloaded are kept.") },
        confirmButton = {
            TextButton(onClick = { viewModel.cancelAll(); isCancelling = false }) { Text("Cancel all", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { isCancelling = false }) { Text("Keep downloading") } }
    )
    cleanUp?.let { asked -> CleanUpDialog(asked, onDelete = { viewModel.run(asked); cleanUp = null }, onDismiss = { cleanUp = null }) }
    state?.takeIf { isSorting }?.let { shown ->
        OptionPickerDialog(
            title = "Sort podcasts by", options = GroupSort.entries, current = shown.sort, label = { it.label },
            onSelect = viewModel::sortBy, onDismiss = { isSorting = false }
        )
    }

    Scaffold(
        topBar = {
            // "Select all" takes the episodes of the podcasts that are open, which are the ones on screen
            if (actions.selection.isSelecting) EpisodeSelectionBar(actions) {
                state?.groups.orEmpty().filter { it.feedId in open }.flatMap { group -> group.episodes.map { it.id } }
            } else AppBar(
                "Downloads", onBack = { navController.popBackStack() },
                menuButton = {
                    MoreMenu { close ->
                        DropdownMenuItem(
                            text = { Text("Delete played downloads") }, enabled = !state?.downloaded.isNullOrEmpty(),
                            onClick = { close(); state?.let { cleanUp = DownloadGroups.played(it.downloaded, it.sizes) } }
                        )
                        DropdownMenuItem(
                            text = { Text("Cancel all downloads") }, enabled = !active.isNullOrEmpty(), onClick = { close(); isCancelling = true }
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        val shown = state
        val running = active
        if (shown == null || running == null) {
            Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        LazyColumn(Modifier.fillMaxSize().padding(innerPadding), contentPadding = PaddingValues(vertical = CARD_GAP / 2).clearOfPlayer()) {
            item(key = "space") { SpaceLine(shown.usedBytes, shown.freeBytes) }

            if (shown.failed.isNotEmpty()) item(key = "failed") { SectionTitle("Needs attention") }
            // A download that fails is in both parts for a moment: the two lists do not change in the same instant
            items(shown.failed, key = { "failed-${it.episode.id}" }) { row ->
                FailedItem(
                    row, onClick = { actions.showDetails(row.episode) }, onRetry = { actions.download(row.episode) },
                    onDismiss = { viewModel.dismiss(row.episode) }
                )
            }

            if (running.isNotEmpty()) item(key = "active") { SectionTitle("Downloading now") }
            items(running, key = { "active-${it.download.episode.id}" }) { row ->
                DownloadItem(row, onCancel = { viewModel.cancel(row.download.episode.id) })
            }

            if (shown.groups.isNotEmpty()) item(key = "phone") {
                SectionTitle("On this phone") {
                    TextButton(onClick = { isSorting = true }) {
                        Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Sort by: ${shown.sort.label}")
                    }
                }
            }
            shown.groups.forEach { group ->
                val isOpen = group.feedId in open
                item(key = "group-${group.feedId}", contentType = "group") { GroupHeader(group, isOpen) { viewModel.toggle(group.feedId) } }
                if (!isOpen) return@forEach
                item(key = "delete-${group.feedId}") {
                    TextButton(
                        onClick = { cleanUp = DownloadGroups.all(group, shown.sizes) },
                        modifier = Modifier.padding(horizontal = CARD_GAP).heightIn(min = 48.dp)
                    ) { Text("Delete all downloads of this podcast", color = MaterialTheme.colorScheme.error) }
                }
                val rows = openEpisodes[group.feedId].orEmpty()
                items(rows, key = { "phone-${it.id}" }, contentType = { "episode" }) { episode ->
                    EpisodeListItem(
                        episode, actions = actions, feedImageUrl = group.feed?.imageUrl, feedTitle = group.title,
                        onClick = { context.startService(PlaybackService.playListIntent(context, NewQueue(group.episodes.map { it.id }), episode.id)) }
                    )
                }
            }

            if (shown.failed.isEmpty() && running.isEmpty() && shown.groups.isEmpty()) item(key = "empty") {
                Column(Modifier.fillParentMaxHeight(0.7f).fillMaxWidth().padding(horizontal = 32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                    Text("No downloads", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Episodes appear here while they download and as long as they are on this phone.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun CleanUpDialog(cleanUp: CleanUp, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val kept = when (cleanUp.kept) {
        0    -> null
        1    -> "1 protected episode stays on this phone."
        else -> "${cleanUp.kept} protected episodes stay on this phone."
    }
    if (cleanUp.episodeIds.isEmpty()) AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nothing to delete") },
        text = { Text(kept ?: "No download on this phone has been played to the end.") },
        confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } }
    ) else AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(cleanUp.title) },
        text = {
            Text(listOfNotNull("${cleanUp.amount}. The files are deleted from this phone. What you played is kept.", kept).joinToString("\n\n"))
        },
        confirmButton = { TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun SpaceLine(usedBytes: Long, freeBytes: Long?) {
    val text = listOfNotNull("Downloads use ${DownloadGroups.size(usedBytes)}", freeBytes?.let { "${DownloadGroups.size(it)} free" }).joinToString(" · ")
    Text(
        text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
    )
}

@Composable
private fun SectionTitle(title: String, action: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f).semantics { heading() }
        )
        action()
    }
}

@Composable
private fun DownloadCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) = Surface(
    color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(10.dp),
    modifier = modifier.fillMaxWidth().padding(horizontal = CARD_GAP, vertical = CARD_GAP / 2), content = content
)

@Composable
private fun GroupHeader(group: DownloadGroup, isOpen: Boolean, onToggle: () -> Unit) = DownloadCard {
    Row(
        Modifier.clickable(onClickLabel = if (isOpen) "Hide the episodes" else "Show the episodes", onClick = onToggle)
            .semantics { stateDescription = if (isOpen) "Expanded" else "Collapsed" }.padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FeedCover(group.feed, 44.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            MiddleText(group.title, style = MaterialTheme.typography.titleSmall, maxLines = 2)
            Text(
                "${episodes(group.episodes.size)} · ${DownloadGroups.size(group.bytes)}",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(if (isOpen) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun EpisodeTitles(feedTitle: String, title: String) {
    MiddleText(feedTitle, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    MiddleText(title, style = MaterialTheme.typography.titleSmall, maxLines = 3)
}

@Composable
private fun FailedItem(row: EpisodeRow, onClick: () -> Unit, onRetry: () -> Unit, onDismiss: () -> Unit) = DownloadCard {
    Column {
        Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Episode details", onClick = onClick).padding(start = 12.dp, end = 12.dp, top = 12.dp)) {
            EpisodeTitles(row.feedTitle, row.episode.title)
            FailureMessage(
                "Failed", row.episode.downloadError ?: "the reason was not recorded", Modifier.padding(top = 4.dp), MaterialTheme.typography.bodyMedium
            )
        }
        Row(Modifier.padding(horizontal = 4.dp)) {
            TextButton(onClick = onRetry, Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Try again to download ${row.episode.title}" }) {
                Text("Try again")
            }
            TextButton(onClick = onDismiss, Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Dismiss the failed download of ${row.episode.title}" }) {
                Text("Dismiss")
            }
        }
    }
}

/** Why a download waits, in the words of this screen. */
private fun Stage.reason(): String = if (this == Stage.WAITING) "Waiting for its turn" else label

@Composable
private fun DownloadItem(row: DownloadRow, onCancel: () -> Unit) = DownloadCard {
    val episode = row.download.episode
    val progress = row.download.progress
    Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 12.dp)) {
        Column(Modifier.padding(end = 8.dp)) {
            EpisodeTitles(row.feedTitle, episode.title)
            val fraction = progress.fraction
            val bar = Modifier.fillMaxWidth().padding(top = 8.dp)
            when {
                fraction != null                -> LinearProgressIndicator(progress = { fraction }, modifier = bar)
                progress.stage == Stage.RUNNING -> LinearProgressIndicator(bar)
                else                            -> LinearProgressIndicator(progress = { 0f }, modifier = bar)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                progress.text.replaceFirst(progress.stage.label, progress.stage.reason()), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onCancel, Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Cancel download of ${episode.title}" }) {
                Text("Cancel")
            }
        }
    }
}
