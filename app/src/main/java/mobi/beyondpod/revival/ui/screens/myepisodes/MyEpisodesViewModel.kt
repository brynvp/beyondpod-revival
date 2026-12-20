package mobi.beyondpod.revival.ui.screens.myepisodes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import mobi.beyondpod.revival.data.local.entity.FeedEntity
import kotlinx.coroutines.launch
import mobi.beyondpod.revival.data.local.entity.EpisodeEntity
import mobi.beyondpod.revival.data.repository.DownloadRepository
import mobi.beyondpod.revival.data.repository.EpisodeRepository
import mobi.beyondpod.revival.data.repository.FeedRepository
import mobi.beyondpod.revival.data.repository.PlaylistRepository
import mobi.beyondpod.revival.domain.usecase.download.EnqueueDownloadUseCase
import mobi.beyondpod.revival.domain.usecase.episode.GetMyEpisodesUseCase
import mobi.beyondpod.revival.service.FeedUpdateWorker
import javax.inject.Inject

sealed interface MyEpisodesUiState {
    data object Loading : MyEpisodesUiState
    data class Success(val episodes: List<EpisodeEntity>) : MyEpisodesUiState
    data class Error(val message: String) : MyEpisodesUiState
}

@HiltViewModel
class MyEpisodesViewModel @Inject constructor(
    private val feedRepository: FeedRepository,
    private val getMyEpisodesUseCase: GetMyEpisodesUseCase,
    private val episodeRepository: EpisodeRepository,
    private val enqueueDownloadUseCase: EnqueueDownloadUseCase,
    private val downloadRepository: DownloadRepository,
    private val playlistRepository: PlaylistRepository,
    private val workManager: WorkManager
) : ViewModel() {

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    /** My Episodes in the user's own order (§7.5). */
    val uiState: StateFlow<MyEpisodesUiState> = getMyEpisodesUseCase()
        .map { episodes -> MyEpisodesUiState.Success(episodes) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = MyEpisodesUiState.Loading
        )

    /** Recorded as the source of a queue built from this list (§7.5). */
    val myEpisodesPlaylistId: StateFlow<Long?> = playlistRepository.getAllPlaylists()
        .map { playlistRepository.getMyEpisodesPlaylist()?.id }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // Single shared Room observer for feeds — both maps derive from this, not from two
    // separate getAllFeeds() calls (which would create two DB observers for the same table).
    private val _feeds: StateFlow<List<FeedEntity>> = feedRepository.getAllFeeds()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val feedImageUrls: StateFlow<Map<Long, String?>> = _feeds
        .map { list -> list.associate { it.id to it.imageUrl } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val feedTitles: StateFlow<Map<Long, String>> = _feeds
        .map { list -> list.associate { it.id to it.title } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** The episode and its download stay. Only the list changes, and the queue if it was started from the list. */
    fun remove(episodeId: Long) {
        viewModelScope.launch { episodeRepository.removeFromMyEpisodes(episodeId) }
    }

    /** Saves the order after a drag. Call it on drop, not while dragging. */
    fun reorder(episodeIds: List<Long>) {
        viewModelScope.launch { episodeRepository.reorderMyEpisodes(episodeIds) }
    }

    fun clear() {
        viewModelScope.launch { episodeRepository.clearMyEpisodes() }
    }

    private val _pendingMobileEpisodeId = MutableStateFlow<Long?>(null)

    /** Set while a download waits for the user to allow mobile data. */
    val pendingMobileEpisodeId: StateFlow<Long?> = _pendingMobileEpisodeId.asStateFlow()

    /** Download an episode, asking first when Wi-Fi only is on and the network is metered. */
    fun downloadEpisode(episode: EpisodeEntity) {
        viewModelScope.launch {
            if (downloadRepository.checkMobileDownloadBlocked(episode.feedId)) {
                _pendingMobileEpisodeId.value = episode.id
            } else {
                enqueueDownloadUseCase(episode.id)
            }
        }
    }

    fun confirmMobileDownload() {
        val episodeId = _pendingMobileEpisodeId.value ?: return
        _pendingMobileEpisodeId.value = null
        viewModelScope.launch { enqueueDownloadUseCase(episodeId, mobileAllowed = true) }
    }

    fun dismissMobileWarning() {
        _pendingMobileEpisodeId.value = null
    }

    /**
     * Pull-to-refresh: enqueue a one-time FeedUpdateWorker for ALL feeds.
     * The spinner dismisses after a brief delay — reactive flows update automatically.
     */
    fun refresh() {
        viewModelScope.launch {
            _isRefreshing.value = true
            workManager.enqueueUniqueWork(
                "manual_refresh_all",
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<FeedUpdateWorker>()
                    .setInputData(workDataOf(
                        FeedUpdateWorker.KEY_FEED_ID  to FeedUpdateWorker.ALL_FEEDS,
                        FeedUpdateWorker.KEY_IS_MANUAL to true
                    ))
                    .build()
            )
            delay(1_500)
            _isRefreshing.value = false
        }
    }
}
