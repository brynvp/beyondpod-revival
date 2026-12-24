package com.wittrplayer.app.ui.screens.downloads

import androidx.compose.runtime.saveable.rememberSaveable
import com.wittrplayer.app.ui.frame.AppBar
import com.wittrplayer.app.ui.frame.MoreMenu
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wittrplayer.app.ui.components.FailureMessage
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.wittrplayer.app.data.repository.DownloadProgress.Stage
import androidx.compose.ui.platform.LocalContext
import androidx.paging.compose.collectAsLazyPagingItems
import com.wittrplayer.app.service.NewQueue
import com.wittrplayer.app.service.PlaybackService
import com.wittrplayer.app.ui.components.EpisodeListItem
import com.wittrplayer.app.ui.components.pagedEpisodes
import com.wittrplayer.app.ui.components.rememberEpisodeActions

/** What is on the phone and what is coming next: running and waiting downloads, failed ones, and finished ones. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(navController: NavController, viewModel: DownloadsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()   // nothing asks for progress in the background
    val actions = rememberEpisodeActions(navController)
    val context = LocalContext.current
    val downloaded = viewModel.downloadedRows.collectAsLazyPagingItems()
    var isAsking by rememberSaveable { mutableStateOf(false) }

    if (isAsking) {
        AlertDialog(
            onDismissRequest = { isAsking = false },
            title = { Text("Cancel all downloads") },
            text = { Text("Stop every download that waits or runs? Episodes that are already downloaded are kept.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.cancelAll()
                    isAsking = false
                }) { Text("Cancel all", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { isAsking = false }) { Text("Keep downloading") } }
        )
    }

    Scaffold(
        topBar = {
            AppBar(
                "Downloads", onBack = { navController.popBackStack() },
                menuButton = {
                    if (!state?.active.isNullOrEmpty()) MoreMenu { close ->
                        DropdownMenuItem(text = { Text("Cancel all downloads") }, onClick = { close(); isAsking = true })
                    }
                }
            )
        }
    ) { innerPadding ->
        val shown = state
        when {
            shown == null -> Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            shown.isEmpty -> Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No downloads", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "New episodes appear here while they download and as long as they are on this phone.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp)
                    )
                }
            }
            else -> LazyColumn(Modifier.fillMaxSize().padding(innerPadding)) {
                if (shown.active.isNotEmpty()) item(key = "active") { SectionTitle("Coming next", shown.active.size) }
                // A download that fails is in both parts for a moment: the two lists do not change in the same instant
                items(shown.active, key = { "active-${it.download.episode.id}" }) { row ->
                    DownloadItem(row, onCancel = { viewModel.cancel(row.download.episode.id) })
                    HorizontalDivider(thickness = 0.5.dp)
                }
                if (shown.failed.isNotEmpty()) item(key = "failed") { SectionTitle("Failed", shown.failed.size) }
                items(shown.failed, key = { "failed-${it.episode.id}" }) { row ->
                    FailedItem(
                        row,
                        onClick = { actions.showDetails(row.episode) },
                        onRetry = { actions.download(row.episode) },
                        onDismiss = { viewModel.dismiss(row.episode) }
                    )
                    HorizontalDivider(thickness = 0.5.dp)
                }
                if (shown.downloaded.isNotEmpty()) {
                    item(key = "downloaded") { SectionTitle("On this phone", shown.downloaded.size) }
                    pagedEpisodes(downloaded, "phone-") { episode ->
                        val feed = shown.feeds[episode.feedId]
                        EpisodeListItem(
                            episode, actions = actions, feedImageUrl = feed?.imageUrl, feedTitle = feed?.title,
                            onClick = {
                                val queue = NewQueue(shown.downloaded.map { it.id })
                                context.startService(PlaybackService.playListIntent(context, queue, episode.id))
                            },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
                        )
                        HorizontalDivider(modifier = Modifier.padding(start = 76.dp), thickness = 0.5.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(title: String, count: Int) {
    Text(
        "$title ($count)", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp)
    )
}

@Composable
private fun FailedItem(row: EpisodeRow, onClick: () -> Unit, onRetry: () -> Unit, onDismiss: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = "Episode details", onClick = onClick).padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            EpisodeTitles(row.feedTitle, row.episode.title)
            Spacer(Modifier.height(4.dp))
            FailureMessage("Failed", row.episode.downloadError ?: "the reason was not recorded", style = MaterialTheme.typography.bodySmall)
        }
        IconButton(onClick = onRetry) { Icon(Icons.Default.Refresh, contentDescription = "Try again to download ${row.episode.title}") }
        IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Dismiss the failed download of ${row.episode.title}") }
    }
}

@Composable
private fun EpisodeTitles(feedTitle: String, title: String) {
    Text(
        feedTitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary,
        maxLines = 1, overflow = TextOverflow.Ellipsis
    )
    Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun DownloadItem(row: DownloadRow, onCancel: () -> Unit) {
    val episode = row.download.episode
    val progress = row.download.progress
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            EpisodeTitles(row.feedTitle, episode.title)
            Spacer(Modifier.height(6.dp))
            val fraction = progress.fraction
            when {
                fraction != null                -> LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                progress.stage == Stage.RUNNING -> LinearProgressIndicator(Modifier.fillMaxWidth())
                else                            -> LinearProgressIndicator(progress = { 0f }, modifier = Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(4.dp))
            Text(progress.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onCancel) { Icon(Icons.Default.Close, contentDescription = "Cancel download of ${episode.title}") }
    }
}
