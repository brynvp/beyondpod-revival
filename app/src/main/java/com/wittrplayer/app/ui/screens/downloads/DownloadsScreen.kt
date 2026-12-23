package com.wittrplayer.app.ui.screens.downloads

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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.wittrplayer.app.data.repository.DownloadProgress.Stage
import com.wittrplayer.app.ui.components.rememberEpisodeActions

/** Every download that waits or runs now, with its progress, and those that failed, with the reason and a retry. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(navController: NavController, viewModel: DownloadsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()   // nothing asks for progress in the background
    val actions = rememberEpisodeActions(navController)
    var isAsking by remember { mutableStateOf(false) }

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
            TopAppBar(
                title = { Text("Downloads", fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (!state?.active.isNullOrEmpty()) TextButton(onClick = { isAsking = true }) { Text("Cancel all") }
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
                    Text("Nothing is downloading", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Downloads appear here until they have finished.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp)
                    )
                }
            }
            else -> LazyColumn(Modifier.fillMaxSize().padding(innerPadding)) {
                if (shown.active.isNotEmpty()) item(key = "active") { SectionTitle("Coming next", shown.active.size) }
                items(shown.active, key = { it.download.episode.id }) { row ->
                    DownloadItem(row, onCancel = { viewModel.cancel(row.download.episode.id) })
                    HorizontalDivider(thickness = 0.5.dp)
                }
                if (shown.failed.isNotEmpty()) item(key = "failed") { SectionTitle("Failed", shown.failed.size) }
                items(shown.failed, key = { it.episode.id }) { row ->
                    FailedItem(
                        row,
                        onClick = { actions.showDetails(row.episode) },
                        onRetry = { actions.download(row.episode) },
                        onDismiss = { viewModel.dismiss(row.episode.id) }
                    )
                    HorizontalDivider(thickness = 0.5.dp)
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
            Text(
                "Failed: ${row.episode.downloadError ?: "the reason was not recorded"}.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error
            )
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
