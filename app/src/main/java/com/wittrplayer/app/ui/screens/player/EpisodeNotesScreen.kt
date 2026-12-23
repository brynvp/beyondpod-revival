package com.wittrplayer.app.ui.screens.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.isDownloadCancelled
import com.wittrplayer.app.data.local.entity.isOnItsWay
import com.wittrplayer.app.data.local.entity.isQueuedForStreaming
import com.wittrplayer.app.data.local.entity.shownDownloadState
import com.wittrplayer.app.data.repository.EpisodeRepository
import com.wittrplayer.app.data.repository.FeedRepository
import com.wittrplayer.app.ui.components.EpisodeMenu
import com.wittrplayer.app.ui.components.rememberEpisodeActions
import com.wittrplayer.app.ui.navigation.Screen
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

data class EpisodeDetails(val episode: EpisodeEntity?, val feed: FeedEntity?)

@HiltViewModel
class EpisodeNotesViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    episodeRepository: EpisodeRepository,
    feedRepository: FeedRepository
) : ViewModel() {

    private val episodeId: Long = checkNotNull(savedStateHandle[Screen.EpisodeNotes.ARG_EPISODE_ID])

    /** Null while loading. Follows the episode, so a retry shows its result here. */
    val details: StateFlow<EpisodeDetails?> = episodeRepository.getEpisodeFlow(episodeId)
        .map { EpisodeDetails(it, it?.let { episode -> feedRepository.getFeedById(episode.feedId) }) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

}

/** The details of one episode: whether it is on the device and, if its download failed, why. Below that its notes. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EpisodeNotesScreen(
    navController: NavController,
    viewModel: EpisodeNotesViewModel = hiltViewModel()
) {
    val details by viewModel.details.collectAsState()
    val episode = details?.episode
    val actions = rememberEpisodeActions(navController)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = episode?.title ?: "Episode Details",
                        maxLines = 1,
                        style = MaterialTheme.typography.titleMedium
                    )
                },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = { if (episode != null) EpisodeMenu(episode, actions) }
            )
        }
    ) { innerPadding ->
        when {
            details == null -> Box(
                Modifier.fillMaxSize().padding(innerPadding),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }

            episode == null -> Box(
                Modifier.fillMaxSize().padding(innerPadding),
                contentAlignment = Alignment.Center
            ) { Text("Episode not found.") }

            else -> Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                EpisodeStatus(episode, details?.feed, onDownload = { actions.download(episode) })
                HorizontalDivider()
                Text(
                    text = when {
                        episode.htmlDescription.isNotBlank() -> episode.htmlDescription
                        episode.description.isNotBlank()     -> episode.description
                        else                                 -> "No episode notes available."
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

@Composable
private fun EpisodeStatus(episode: EpisodeEntity, feed: FeedEntity?, onDownload: () -> Unit) {
    val date = if (episode.pubDate > 0) DateFormat.getDateInstance(DateFormat.LONG).format(Date(episode.pubDate)) else null
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Text(
        listOfNotNull(feed?.title, date).joinToString("  •  "),
        style = MaterialTheme.typography.bodySmall, color = muted
    )
    if (episode.isArchived) {
        Text("This episode is no longer in the podcast's feed.", style = MaterialTheme.typography.bodySmall, color = muted)
    }
    if (feed?.isVirtualFeed == true) {   // a file of the user's own: nothing to download
        if (episode.downloadState == DownloadStateEnum.DELETED) {
            Text("The file is no longer in the folder.", style = MaterialTheme.typography.bodyMedium)
        }
        return
    }

    val hasFailed = episode.shownDownloadState == DownloadStateEnum.FAILED
    Text(
        downloadStatus(episode),
        style = MaterialTheme.typography.bodyMedium,
        color = if (hasFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    )
    if (episode.downloadState != DownloadStateEnum.DOWNLOADED && (!episode.isOnItsWay)) {
        OutlinedButton(onClick = onDownload) { Text(if (hasFailed) "Try again" else "Download") }
    }
}

private fun downloadStatus(episode: EpisodeEntity): String = when {
    episode.isDownloadCancelled -> "Download cancelled"
    episode.downloadState == DownloadStateEnum.FAILED ->
        "Download failed: ${episode.downloadError ?: "the reason was not recorded"}."
    episode.downloadState == DownloadStateEnum.DOWNLOADED -> "Downloaded"
    episode.isOnItsWay -> "Downloading"
    episode.isQueuedForStreaming -> "Ready to stream. This podcast is set to stream its newest episodes."
    else -> "Not downloaded"
}
