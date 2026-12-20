package mobi.beyondpod.revival.ui.screens.feeddetail

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mobi.beyondpod.revival.data.local.entity.CategoryEntity
import mobi.beyondpod.revival.data.local.entity.DownloadStrategy
import mobi.beyondpod.revival.data.local.entity.EpisodeEntity
import mobi.beyondpod.revival.data.local.entity.FeedEntity
import mobi.beyondpod.revival.data.repository.CategoryRepository
import mobi.beyondpod.revival.data.repository.DuplicateFeedException
import mobi.beyondpod.revival.data.repository.EpisodeRepository
import mobi.beyondpod.revival.data.repository.FeedPlayOrder
import mobi.beyondpod.revival.data.repository.FeedRepository
import mobi.beyondpod.revival.data.repository.newerEpisodeNext
import mobi.beyondpod.revival.data.repository.DownloadRepository
import mobi.beyondpod.revival.data.settings.MyEpisodesPlace
import mobi.beyondpod.revival.data.settings.manualDownloadPlace
import mobi.beyondpod.revival.domain.usecase.download.EnqueueDownloadUseCase
import mobi.beyondpod.revival.domain.usecase.feed.DeleteFeedUseCase
import mobi.beyondpod.revival.domain.usecase.category.CreateCategoryUseCase
import mobi.beyondpod.revival.domain.usecase.feed.MoveFeedToCategoryUseCase
import mobi.beyondpod.revival.service.FeedUpdateWorker
import mobi.beyondpod.revival.ui.navigation.Screen
import javax.inject.Inject

sealed interface FeedDetailUiState {
    data object Loading : FeedDetailUiState
    data class Success(
        val feed: FeedEntity,
        val episodes: List<EpisodeEntity>,
        val isNewerNext: Boolean
    ) : FeedDetailUiState
    data class Error(val message: String) : FeedDetailUiState
}

/**
 * ViewModel for FeedDetailScreen.
 *
 * Loads a single feed by [feedId] (from [SavedStateHandle]) and its episodes via
 * [EpisodeRepository.getEpisodesForFeed]. Exposes actions: mark all played,
 * update feed properties, and unsubscribe (delete feed).
 */
@HiltViewModel
class FeedDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val feedRepository: FeedRepository,
    private val episodeRepository: EpisodeRepository,
    private val categoryRepository: CategoryRepository,
    private val downloadRepository: DownloadRepository,
    private val deleteFeedUseCase: DeleteFeedUseCase,
    private val enqueueDownloadUseCase: EnqueueDownloadUseCase,
    private val moveFeedToCategoryUseCase: MoveFeedToCategoryUseCase,
    private val createCategoryUseCase: CreateCategoryUseCase,
    private val workManager: WorkManager,
    dataStore: DataStore<Preferences>
) : ViewModel() {

    val feedId: Long = checkNotNull(savedStateHandle[Screen.FeedEpisodes.ARG_FEED_ID])

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing

    private val _showMobileWarning = MutableStateFlow(false)
    val showMobileWarning: StateFlow<Boolean> = _showMobileWarning

    /**
     * When the user taps the download button while on mobile for a WiFi-only feed,
     * we store the episode ID here and raise the warning dialog. On confirm, this ID
     * is downloaded directly. Null = bulk-refresh path (autoDownloadNewEpisodes).
     */
    private var pendingMobileEpisodeId: Long? = null

    val categories: StateFlow<List<CategoryEntity>> = categoryRepository.getAllCategories()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    val uiState: StateFlow<FeedDetailUiState> = combine(
        feedRepository.getFeedByIdFlow(feedId),   // live Room Flow — re-emits on every DB write
        episodeRepository.getEpisodesForFeed(feedId),
        dataStore.data.map { it.newerEpisodeNext }.distinctUntilChanged()
    ) { feed, episodes, globalNewerNext ->
        if (feed == null) {
            FeedDetailUiState.Error("Feed not found")
        } else {
            FeedDetailUiState.Success(feed, episodes, FeedPlayOrder.isNewerNext(feed, globalNewerNext))
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = FeedDetailUiState.Loading
    )

    fun refresh() {
        // Route through WorkManager so this never runs concurrently with the periodic
        // FeedUpdateWorker for the same feed. KEEP = if a worker is already running for
        // this feed, drop the new request rather than cancelling the in-progress one.
        // Previously this called feedRepository.refreshFeed() directly on viewModelScope,
        // which raced with the WorkManager job: concurrent upserts caused duplicate episode
        // rows and concurrent archiveRemovedEpisodes calls incorrectly archived valid episodes.
        workManager.enqueueUniqueWork(
            "refresh_feed_$feedId",
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<FeedUpdateWorker>()
                .setInputData(workDataOf(
                    FeedUpdateWorker.KEY_FEED_ID  to feedId,
                    FeedUpdateWorker.KEY_IS_MANUAL to true
                ))
                .build()
        )
        // Spinner: show briefly, reactive Room flows update the UI automatically when done.
        viewModelScope.launch {
            _isRefreshing.value = true
            kotlinx.coroutines.delay(1_500)
            _isRefreshing.value = false
        }
    }

    /**
     * User approved downloading over mobile data.
     * - Single-episode path: pendingMobileEpisodeId is set → download just that episode.
     * - Bulk path: pendingMobileEpisodeId is null → run autoDownloadNewEpisodes (pull-to-refresh).
     */
    fun confirmMobileDownload() {
        viewModelScope.launch {
            _showMobileWarning.value = false
            val episodeId = pendingMobileEpisodeId
            pendingMobileEpisodeId = null
            if (episodeId != null) {
                enqueueDownloadUseCase(episodeId, mobileAllowed = true)
            } else {
                downloadRepository.autoDownloadNewEpisodes(feedId, isManualRefresh = true, mobileAllowed = true)
            }
        }
    }

    fun dismissMobileWarning() {
        _showMobileWarning.value = false
        pendingMobileEpisodeId = null
    }

    /** Mark every episode in this feed as played. */
    fun markAllPlayed() {
        viewModelScope.launch {
            val state = uiState.value as? FeedDetailUiState.Success ?: return@launch
            episodeRepository.batchMarkPlayed(state.episodes.map { it.id })
        }
    }

    /** Persist changes to feed properties (title, category, settings, etc.).
     *  A lower "Keep at most" is only stored here. The next feed update applies it, so a mistaken
     *  choice can still be corrected before anything is deleted. */
    fun updateFeedProperties(feed: FeedEntity) {
        viewModelScope.launch {
            val existing = feedRepository.getFeedById(feedId)
            // If switching TO MANUAL — cancel all in-flight downloads for this feed.
            // MANUAL = the user owns all download decisions; no automated activity should continue.
            if (existing != null &&
                existing.downloadStrategy != DownloadStrategy.MANUAL &&
                feed.downloadStrategy == DownloadStrategy.MANUAL) {
                withContext(Dispatchers.IO) {
                    downloadRepository.cancelFeedDownloads(feed.id)
                }
            }
            feedRepository.updateFeedProperties(feed).onFailure { e ->
                _problem.value = if (e is DuplicateFeedException) "You already follow \"${e.feedTitle}\" with this address."
                                 else "The change could not be saved."
            }
        }
    }

    private val _problem = MutableStateFlow<String?>(null)

    /** Why the last change of the feed was not stored, until the user has seen it. */
    val problem: StateFlow<String?> = _problem

    fun dismissProblem() { _problem.value = null }

    fun assignCategory(categoryId: Long?) {
        viewModelScope.launch {
            moveFeedToCategoryUseCase(feedId, categoryId)
        }
    }

    /**
     * Create a new category with [name] and immediately assign this feed to it.
     * No-ops silently if [name] is blank (UI button is disabled, but guard defensively).
     */
    fun createAndAssignCategory(name: String) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return
        viewModelScope.launch {
            val newId = createCategoryUseCase(CategoryEntity(name = trimmed))
            moveFeedToCategoryUseCase(feedId, newId)
        }
    }

    /** The global setting, shown next to the one for automatic downloads. */
    val manualDownloadPlace: StateFlow<MyEpisodesPlace?> = dataStore.data.map { it.manualDownloadPlace }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MyEpisodesPlace.TOP)

    /**
     * Download a single episode. If the feed is WiFi-only and we are on mobile,
     * raises the warning dialog instead of silently doing nothing (#14).
     */
    fun downloadEpisode(episodeId: Long) {
        viewModelScope.launch {
            if (downloadRepository.checkMobileDownloadBlocked(feedId)) {
                pendingMobileEpisodeId = episodeId
                _showMobileWarning.value = true
            } else {
                enqueueDownloadUseCase(episodeId)
            }
        }
    }

    /**
     * Delete the downloaded file for an episode and reset its state to NOT_DOWNLOADED.
     * isProtected episodes are silently ignored (rule #4 — absolute veto).
     */
    fun deleteEpisodeDownload(episodeId: Long) {
        viewModelScope.launch {
            downloadRepository.deleteDownload(episodeId)
        }
    }

    /**
     * Toggle the favourite (starred + protected) state for an episode.
     * Starred  = heart icon shown in the episode row.
     * Protected = absolute veto on all auto-deletion (rule #4).
     * Both flags are toggled together so a favourite is always deletion-safe.
     */
    fun toggleFavourite(episodeId: Long) {
        viewModelScope.launch {
            // toggleStar and toggleProtected each read current state and flip it.
            // Calling them together keeps both flags in sync.
            episodeRepository.toggleStar(episodeId)
            episodeRepository.toggleProtected(episodeId)
        }
    }

    /** Adds the episode to My Episodes, or removes it when it is in there. */
    fun toggleMyEpisodes(episode: EpisodeEntity) {
        viewModelScope.launch {
            if (episode.isInMyEpisodes) episodeRepository.removeFromMyEpisodes(episode.id)
            else episodeRepository.addToMyEpisodes(episode.id)
        }
    }

    /**
     * Unsubscribe from this feed. Deletes the FeedEntity and all downloaded files.
     * The [onDeleted] callback is invoked on success so the UI can pop back.
     */
    fun deleteFeed(deleteDownloads: Boolean = true, onDeleted: () -> Unit) {
        viewModelScope.launch {
            deleteFeedUseCase(feedId, deleteDownloads)
            onDeleted()
        }
    }
}
