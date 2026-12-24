package com.wittrplayer.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.network.FeedUrl
import com.wittrplayer.app.data.repository.FeedRepository
import com.wittrplayer.app.data.repository.FeedRetryPolicy
import com.wittrplayer.app.data.repository.PodcastSearchRepository
import com.wittrplayer.app.data.repository.PodcastSearchResult
import com.wittrplayer.app.data.repository.ProtectedEpisodesException
import com.wittrplayer.app.domain.usecase.feed.DeleteFeedUseCase
import com.wittrplayer.app.domain.usecase.feed.StopFeedUpdatesUseCase
import com.wittrplayer.app.service.FailureReasons
import com.wittrplayer.app.service.FeedUpdateScheduler
import com.wittrplayer.app.ui.screens.feeddetail.FindPodcast
import com.wittrplayer.app.ui.screens.feeddetail.FindPodcastDialog
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What the user is doing about a podcast. */
sealed interface FeedFix {
    val feed: FeedEntity
    data class Find(override val feed: FeedEntity, val search: FindPodcast) : FeedFix
    data class Remove(override val feed: FeedEntity, val protectedEpisodes: Int) : FeedFix
}

/** What the user can do about a podcast that does not work, for its own screen and for the summary of an import. */
@HiltViewModel
class FeedFixViewModel @Inject constructor(
    private val feedRepository: FeedRepository,
    private val podcastSearch: PodcastSearchRepository,
    private val deleteFeed: DeleteFeedUseCase,
    private val stopFeedUpdates: StopFeedUpdatesUseCase,
    private val scheduler: FeedUpdateScheduler
) : ViewModel() {

    private val _fix = MutableStateFlow<FeedFix?>(null)
    val fix: StateFlow<FeedFix?> = _fix
    private var job: Job? = null

    private val _retrying = MutableStateFlow<Set<Long>>(emptySet())

    /** The podcasts that [retry] is busy with. */
    val retrying: StateFlow<Set<Long>> = _retrying

    fun retry(feedId: Long) {
        if (feedId in _retrying.value) return
        _retrying.update { it + feedId }
        viewModelScope.launch {
            scheduler.refreshByHand(feedId, feedRepository.getFeedByIdFlow(feedId))
            _retrying.update { it - feedId }
        }
    }

    /** Searches by title. Only offered when [FeedRetryPolicy.canSearchForIt] says so. */
    fun find(feed: FeedEntity) {
        if (!FeedRetryPolicy.canSearchForIt(feed)) return
        _fix.value = FeedFix.Find(feed, FindPodcast.Searching)
        job = viewModelScope.launch {
            _fix.value = FeedFix.Find(feed, podcastSearch.search(feed.title).fold(
                onSuccess = { results ->
                    FindPodcast.Found(podcastSearch.withLatestEpisodes(
                        results.distinctBy { it.feedUrl }.filter { FeedUrl.key(it.feedUrl) != FeedUrl.key(feed.url) }
                    ))
                },
                onFailure = { FindPodcast.Failed("The search did not work. Check your connection and try again.") }
            ))
        }
    }

    /** The user confirmed [result]. [onMerged] gets the podcast to show instead, when that one was in the list already. */
    fun use(feed: FeedEntity, result: PodcastSearchResult, onMerged: (feedId: Long) -> Unit) {
        _fix.value = FeedFix.Find(feed, FindPodcast.Saving)
        job = viewModelScope.launch {
            feedRepository.replaceAddress(feed.id, result.feedUrl).fold(
                onSuccess = { id ->
                    _fix.value = null
                    if (id == feed.id) retry(id) else onMerged(id)   // this starts the downloads
                },
                onFailure = {
                    val reason = FailureReasons.forFeed(it)
                    _fix.value = FeedFix.Find(feed, FindPodcast.Failed(FailureReasons.sentence("This one does not load either", reason)))
                }
            )
        }
    }

    fun askToRemove(feed: FeedEntity) {
        job = viewModelScope.launch { _fix.value = FeedFix.Remove(feed, feedRepository.countProtectedEpisodes(feed.id)) }
    }

    /** The user confirmed [removal], with the protected episodes that it mentions. */
    fun remove(removal: FeedFix.Remove, onRemoved: () -> Unit) {
        _fix.value = null
        viewModelScope.launch {
            try {
                deleteFeed(removal.feed.id, includingProtected = removal.protectedEpisodes > 0)
                onRemoved()
            } catch (e: ProtectedEpisodesException) {
                _fix.value = removal.copy(protectedEpisodes = e.count)   // protected since the question was asked, so ask again
            }
        }
    }

    fun stopUpdates(feed: FeedEntity) {
        _fix.value = null
        viewModelScope.launch { stopFeedUpdates(feed.id) }
    }

    /** Also looks for new episodes at once. */
    fun turnOnUpdates(feed: FeedEntity) {
        viewModelScope.launch {
            feedRepository.setUpdatesStopped(feed.id, false)
            retry(feed.id)
        }
    }

    fun close() {
        job?.cancel()
        _fix.value = null
    }
}

/** "Find this podcast" where it makes sense, "Try again" and "Remove". */
@Composable
fun FeedFixButtons(feed: FeedEntity, isRetrying: Boolean, onRetry: () -> Unit, viewModel: FeedFixViewModel, modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (FeedRetryPolicy.canSearchForIt(feed)) TextButton(onClick = { viewModel.find(feed) }) { Text("Find this podcast") }
        TextButton(onClick = onRetry, enabled = !isRetrying) { Text(if (isRetrying) "Trying again" else "Try again") }
        TextButton(onClick = { viewModel.askToRemove(feed) }) { Text("Remove") }
    }
}

/** The dialogs of [viewModel]. Nothing changes before the user confirms. */
@Composable
fun FeedFixDialogs(viewModel: FeedFixViewModel, onMerged: (feedId: Long) -> Unit = {}, onRemoved: () -> Unit = {}) {
    val fix by viewModel.fix.collectAsState()
    when (val current = fix) {
        null              -> Unit
        is FeedFix.Find   -> FindPodcastDialog(
            title = current.feed.title, state = current.search, onUse = { viewModel.use(current.feed, it, onMerged) }, onClose = viewModel::close
        )
        is FeedFix.Remove -> RemoveDialog(
            current, onKeep = { viewModel.stopUpdates(current.feed) }, onRemove = { viewModel.remove(current, onRemoved) }, onClose = viewModel::close
        )
    }
}

/** Protected episodes are only deleted when the user picks that here, so then keeping the podcast is the first choice. */
@Composable
internal fun RemoveDialog(removal: FeedFix.Remove, onKeep: () -> Unit, onRemove: () -> Unit, onClose: () -> Unit) {
    val (feed, protectedEpisodes) = removal
    val hasProtected = protectedEpisodes > 0
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (hasProtected) "Remove “${feed.title}”?" else "Unsubscribe from “${feed.title}”?") },
        text = { Text(removalText(feed.isVirtualFeed, protectedEpisodes, feed.isUpdateStopped), Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            if (!hasProtected) TextButton(onClick = onRemove) { Text("Unsubscribe", color = MaterialTheme.colorScheme.error) }
            else Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                if (!feed.isUpdateStopped) Button(onClick = onKeep) { Text("Keep podcast, stop updates") }
                TextButton(onClick = onRemove) { Text("Remove anyway", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onClose) { Text("Cancel") }
            }
        },
        dismissButton = if (hasProtected) null else ({ TextButton(onClick = onClose) { Text("Cancel") } })
    )
}

/** On the screen of a podcast whose updates the user stopped. */
@Composable
fun UpdatesStoppedCard(onTurnOn: () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(12.dp)) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)) {
            Text("Updates are stopped. The app does not look for new episodes of this podcast, and downloads none by itself.")
            TextButton(onClick = onTurnOn) { Text("Turn on updates") }
        }
    }
}

fun removalText(isFolder: Boolean, protectedEpisodes: Int, isStopped: Boolean): String {
    if (protectedEpisodes == 0) return "It goes from your list, with what you played. " +
        if (isFolder) "The files in the folder stay." else "Its downloaded episodes are deleted too."
    val isOne = protectedEpisodes == 1
    val has = "This podcast has " + if (isOne) "1 protected episode." else "$protectedEpisodes protected episodes."
    val keep = if (isStopped) "Its updates are stopped already, and you can still play all its episodes."
    else "If you keep it and stop updates, all its episodes stay here and you can still play them."
    val remove = "“Remove anyway” deletes the podcast with everything in it, " + when {
        isFolder -> "also the protected episode${if (isOne) "" else "s"}. The files in the folder stay."
        isOne    -> "also the protected episode and its file."
        else     -> "also the $protectedEpisodes protected episodes and their files."
    }
    return "$has $keep\n\n$remove"
}
