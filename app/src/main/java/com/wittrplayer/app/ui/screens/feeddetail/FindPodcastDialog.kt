package com.wittrplayer.app.ui.screens.feeddetail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.wittrplayer.app.data.repository.LatestEpisode
import com.wittrplayer.app.data.repository.PodcastSearchResult
import java.text.DateFormat
import java.util.Date

/** Looking for a podcast whose address no longer works. */
sealed interface FindPodcast {
    data object Searching : FindPodcast
    data class Found(val results: List<PodcastSearchResult>) : FindPodcast
    data object Saving : FindPodcast
    data class Failed(val text: String) : FindPodcast
}

/** Shows what the search found. Nothing changes before the user picks a podcast and confirms it. */
@Composable
fun FindPodcastDialog(title: String, state: FindPodcast, onUse: (PodcastSearchResult) -> Unit, onClose: () -> Unit) {
    var picked by remember(state) { mutableStateOf<PodcastSearchResult?>(null) }
    val choice = picked
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (choice != null) "Use this podcast?" else if (state is FindPodcast.Found && state.results.isNotEmpty()) "Possible matches" else "Find this podcast") },
        text = {
            when {
                choice != null -> Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Match(choice)
                    Text(
                        "“$title” will get its episodes from “${choice.trackName}”" +
                            choice.artistName.let { if (it.isBlank()) "" else " by $it" } + ". Its category, settings and history stay."
                    )
                }
                state is FindPodcast.Found -> Results(title, state.results) { picked = it }
                state is FindPodcast.Failed -> Text(state.text)
                else -> CircularProgressIndicator(Modifier.size(28.dp))
            }
        },
        confirmButton = { if (choice != null) TextButton(onClick = { onUse(choice) }) { Text("Use it") } },
        dismissButton = { TextButton(onClick = { if (choice != null) picked = null else onClose() }) { Text(if (choice != null) "Back" else "Close") } }
    )
}

@Composable
private fun Results(title: String, results: List<PodcastSearchResult>, onPick: (PodcastSearchResult) -> Unit) {
    if (results.isEmpty()) return Text("Apple's podcast directory has nothing under “$title”. The podcast may have ended.")
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Different podcasts can have the same name. Compare the publisher and the latest episode.")
        LazyColumn(Modifier.heightIn(max = 360.dp)) {
            items(results, key = { it.feedUrl }) { result ->
                Match(result, Modifier.clickable(role = Role.Button, onClickLabel = "Choose") { onPick(result) })
                HorizontalDivider()
            }
        }
    }
}

/** What tells podcasts with the same name apart. A screen reader reads it as one item. */
@Composable
private fun Match(result: PodcastSearchResult, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
            if (result.artworkUrl.isNotEmpty()) {
                AsyncImage(result.artworkUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(56.dp))
            }
        }
        Column(Modifier.weight(1f)) {
            Text(result.trackName, style = MaterialTheme.typography.titleSmall)
            Text(
                result.artistName.ifBlank { "Publisher not known" },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                latestEpisodeText(result.latestEpisode), maxLines = 3, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

internal fun latestEpisodeText(episode: LatestEpisode?): String {
    if (episode == null) return "Latest episode not known"
    val date = episode.publishedAt?.let { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it)) }
    return "Latest episode" + (if (date == null) "" else ", $date") + ": ${episode.title}"
}
