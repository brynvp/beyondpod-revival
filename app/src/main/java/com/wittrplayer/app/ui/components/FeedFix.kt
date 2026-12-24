package com.wittrplayer.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.wittrplayer.app.domain.usecase.feed.DeleteFeedUseCase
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
    data class Remove(override val feed: FeedEntity, val protectedDownloads: Int) : FeedFix
}

/** What the user can do about a podcast that does not work, for its own screen and for the summary of an import. */
@HiltViewModel
class FeedFixViewModel @Inject constructor(
    private val feedRepository: FeedRepository,
    private val podcastSearch: PodcastSearchRepository,
    private val deleteFeed: DeleteFeedUseCase,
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
                    FindPodcast.Found(results.distinctBy { it.feedUrl }.filter { FeedUrl.key(it.feedUrl) != FeedUrl.key(feed.url) })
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
        job = viewModelScope.launch { _fix.value = FeedFix.Remove(feed, feedRepository.countProtectedDownloads(feed.id)) }
    }

    fun remove(feed: FeedEntity, onRemoved: () -> Unit) {
        _fix.value = null
        viewModelScope.launch {
            deleteFeed(feed.id)
            onRemoved()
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
        is FeedFix.Remove -> AlertDialog(
            onDismissRequest = viewModel::close,
            title = { Text("Unsubscribe from “${current.feed.title}”?") },
            text = { Text(removalText(current.feed.isVirtualFeed, current.protectedDownloads)) },
            confirmButton = {
                TextButton(onClick = { viewModel.remove(current.feed, onRemoved) }) { Text("Unsubscribe", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = viewModel::close) { Text("Cancel") } }
        )
    }
}

fun removalText(isFolder: Boolean, protectedDownloads: Int): String = when {
    isFolder                -> "It goes from your list, with what you played. The files in the folder stay."
    protectedDownloads == 0 -> "It goes from your list, with what you played. Its downloaded episodes are deleted too."
    else -> "It goes from your list, with what you played. Its downloaded episodes are deleted too, except " +
        (if (protectedDownloads == 1) "the protected one. That file stays" else "the $protectedDownloads protected ones. Those files stay") +
        " on your phone, but the app can no longer play " + (if (protectedDownloads == 1) "it." else "them.")
}
