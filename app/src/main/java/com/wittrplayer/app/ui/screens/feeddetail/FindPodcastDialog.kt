package com.wittrplayer.app.ui.screens.feeddetail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wittrplayer.app.data.repository.PodcastSearchResult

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
        title = { Text(if (choice == null) "Find this podcast" else "Use this podcast?") },
        text = {
            when {
                choice != null -> Text(
                    "“$title” will get its episodes from “${choice.trackName}”" +
                        choice.artistName.let { if (it.isBlank()) "" else " by $it" } + ". Its category, settings and history stay."
                )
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
        Text("Which of these is it?")
        LazyColumn(Modifier.heightIn(max = 360.dp)) {
            items(results, key = { it.feedUrl }) { result ->
                Column(Modifier.fillMaxWidth().clickable { onPick(result) }.padding(vertical = 10.dp)) {
                    Text(result.trackName, style = MaterialTheme.typography.titleSmall)
                    Text(result.artistName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider()
            }
        }
    }
}
