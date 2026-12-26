package com.wittrplayer.app.ui.screens.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import coil3.compose.AsyncImage
import com.wittrplayer.app.data.parser.Timecodes
import com.wittrplayer.app.ui.components.CARD_GAP
import com.wittrplayer.app.ui.components.EpisodeAction
import com.wittrplayer.app.ui.components.EpisodeActions
import com.wittrplayer.app.ui.components.LocalCardPlayer
import com.wittrplayer.app.ui.navigation.navigateOnce

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.wittrplayer.app.ui.frame.AppBar
import com.wittrplayer.app.data.parser.HtmlText
import com.wittrplayer.app.data.parser.LinkedText
import com.wittrplayer.app.ui.components.TextWithLinks
import com.wittrplayer.app.ui.components.FailureMessage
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
import kotlinx.coroutines.launch
import android.content.Context
import com.wittrplayer.app.data.local.dao.QueueSnapshotDao
import com.wittrplayer.app.service.NewQueue
import com.wittrplayer.app.service.PlaybackService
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
import com.wittrplayer.app.ui.frame.clearOfPlayer

data class EpisodeDetails(val episode: EpisodeEntity?, val feed: FeedEntity?)

@HiltViewModel
class EpisodeNotesViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    episodeRepository: EpisodeRepository,
    feedRepository: FeedRepository,
    private val queueSnapshotDao: QueueSnapshotDao
) : ViewModel() {

    private val episodeId: Long = checkNotNull(savedStateHandle[Screen.EpisodeNotes.ARG_EPISODE_ID])

    /** Null while loading. Follows the episode, so a retry shows its result here. */
    val details: StateFlow<EpisodeDetails?> = episodeRepository.getEpisodeFlow(episodeId)
        .map { EpisodeDetails(it, it?.let { episode -> feedRepository.getFeedById(episode.feedId) }) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * Plays the episode where it is in the queue, or by itself when it is not there.
     *
     * @param fromMs a timecode from its notes: play from there. Whatever else was playing keeps its position, as with every start
     */
    fun playAgain(context: Context, fromMs: Long? = null) {
        viewModelScope.launch {
            val snapshot = queueSnapshotDao.getActiveSnapshotOnce()
            val index = snapshot?.let { queueSnapshotDao.getSnapshotItemsList(it.id) }.orEmpty().indexOfFirst { it.episodeId == episodeId }
            val intent = if (index >= 0) PlaybackService.playQueueItemIntent(context, episodeId, index)
            else PlaybackService.playListIntent(context, NewQueue(listOf(episodeId)))
            context.startService(if (fromMs == null) intent else PlaybackService.playFromIntent(intent, fromMs))
        }
    }
}

/**
 * The details of one episode (§8): what it is, the buttons to play it, to download it and to put it in My Episodes, why a download or
 * playback failed, and its notes. The links in the notes open in the browser, and the times in them play the episode from there.
 */
@Composable
fun EpisodeNotesScreen(
    navController: NavController,
    viewModel: EpisodeNotesViewModel = hiltViewModel()
) {
    val details by viewModel.details.collectAsState()
    val episode = details?.episode
    val actions = rememberEpisodeActions(navController)
    val context = LocalContext.current

    Scaffold(
        topBar = {
            AppBar(
                "Episode details", onBack = { navController.popBackStack() },
                menuButton = { if (episode != null) EpisodeMenu(episode, actions) }
            )
        }
    ) { innerPadding ->
        when {
            details == null -> Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            episode == null -> Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) { Text("Episode not found.") }
            else -> Column(
                modifier = Modifier.fillMaxSize().padding(innerPadding).verticalScroll(rememberScrollState()).clearOfPlayer().padding(vertical = CARD_GAP / 2)
            ) {
                val feed = details?.feed
                DetailsCard {
                    EpisodeHeader(episode, feed, onOpenFeed = { feed?.let { navController.navigateOnce(Screen.FeedEpisodes.createRoute(it.id)) } })
                    EpisodeButtons(episode, isOwnFile = feed?.isVirtualFeed == true, actions, onPlay = { viewModel.playAgain(context) })
                    EpisodeStatus(episode, feed)
                }
                DetailsCard {
                    val notes = remember(episode.description, episode.descriptionLinks) {
                        if (episode.descriptionLinks != null) LinkedText.of(episode.description, episode.descriptionLinks)
                        else HtmlText.linked(episode.description)
                    }
                    val timecodes = remember(notes, episode.duration) { Timecodes.find(notes.text, episode.duration, notes.links) }
                    if (notes.text.isEmpty()) Text("No episode notes available.", style = MaterialTheme.typography.bodyMedium)
                    // The text can be selected and copied. Links and times in it still answer to a tap
                    else SelectionContainer {
                        TextWithLinks(
                            notes, style = MaterialTheme.typography.bodyLarge, timecodes = timecodes,
                            onTimecode = { position -> viewModel.playAgain(context, fromMs = position) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailsCard(content: @Composable ColumnScope.() -> Unit) = Surface(
    color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(10.dp),
    modifier = Modifier.fillMaxWidth().padding(horizontal = CARD_GAP, vertical = CARD_GAP / 2)
) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content) }

/** The artwork, the whole title, the podcast, which opens it, and the date and the length. */
@Composable
private fun EpisodeHeader(episode: EpisodeEntity, feed: FeedEntity?, onOpenFeed: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row {
        Box(Modifier.size(96.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
            (episode.imageUrl ?: feed?.imageUrl)?.let {
                AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(episode.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            if (feed != null) Text(
                feed.title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold, textDecoration = TextDecoration.Underline,
                modifier = Modifier.heightIn(min = 48.dp).clickable(onClickLabel = "Open the podcast", role = Role.Button, onClick = onOpenFeed)
                    .wrapContentHeight(Alignment.CenterVertically)
            )
            val date = if (episode.pubDate > 0) DateFormat.getDateInstance(DateFormat.LONG).format(Date(episode.pubDate)) else null
            val length = episode.duration.takeIf { it > 0 }?.let(::playingTime)
            Text(listOfNotNull(date, length).joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = muted)
        }
    }
}

/** Play or Pause, Download or Delete download, and My Episodes. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EpisodeButtons(episode: EpisodeEntity, isOwnFile: Boolean, actions: EpisodeActions, onPlay: () -> Unit) {
    val player = LocalCardPlayer.current
    val isCurrent = player.playingId() == episode.id
    val isPlaying = isCurrent && player.isPlaying()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(onClick = { if (isCurrent) player.playPause() else onPlay() }, Modifier.heightIn(min = 48.dp)) {
            Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text(if (isPlaying) "Pause" else "Play")
        }
        if (!isOwnFile) {   // a file of the user's own: nothing to download or delete
            val (label, action) = when {
                episode.isOnItsWay                                     -> "Cancel download" to EpisodeAction.CANCEL_DOWNLOAD
                episode.downloadState == DownloadStateEnum.DOWNLOADED  -> "Delete download" to EpisodeAction.DELETE_DOWNLOAD
                episode.shownDownloadState == DownloadStateEnum.FAILED -> "Try again" to EpisodeAction.DOWNLOAD
                else                                                   -> "Download" to EpisodeAction.DOWNLOAD
            }
            val isVetoed = action == EpisodeAction.DELETE_DOWNLOAD && episode.isProtected
            OutlinedButton(onClick = { actions.run(action, episode) }, Modifier.heightIn(min = 48.dp), enabled = !isVetoed) {
                Text(if (isVetoed) "Delete download (protected)" else label)
            }
        }
        OutlinedButton(
            onClick = { actions.run(if (episode.isInMyEpisodes) EpisodeAction.REMOVE_FROM_MY_EPISODES else EpisodeAction.ADD_TO_MY_EPISODES, episode) },
            Modifier.heightIn(min = 48.dp)
        ) { Text(if (episode.isInMyEpisodes) "Remove from My Episodes" else "Add to My Episodes") }
    }
}

/** Where the episode is, and why its download or playback failed. */
@Composable
private fun EpisodeStatus(episode: EpisodeEntity, feed: FeedEntity?) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    if (episode.isArchived) Text("The podcast no longer lists this episode.", style = MaterialTheme.typography.bodyMedium, color = muted)
    episode.playbackError?.let { FailureMessage("Could not be played", it) }
    if (feed?.isVirtualFeed == true) {
        if (episode.downloadState == DownloadStateEnum.DELETED) Text("The file is no longer in the folder.", style = MaterialTheme.typography.bodyMedium)
        return
    }
    if (episode.shownDownloadState == DownloadStateEnum.FAILED && !episode.isDownloadCancelled) {
        FailureMessage("Download failed", episode.downloadError ?: "the reason was not recorded")
    } else Text(downloadStatus(episode), style = MaterialTheme.typography.bodyMedium, color = muted)
}

private fun downloadStatus(episode: EpisodeEntity): String = when {
    episode.isDownloadCancelled -> "Download cancelled"
    episode.downloadState == DownloadStateEnum.DOWNLOADED -> "Downloaded"
    episode.isOnItsWay -> "Downloading"
    episode.isQueuedForStreaming -> "Ready to stream. This podcast is set to stream its newest episodes."
    else -> "Not downloaded"
}
