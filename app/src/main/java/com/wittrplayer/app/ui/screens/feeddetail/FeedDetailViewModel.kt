package com.wittrplayer.app.ui.screens.feeddetail

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import com.wittrplayer.app.data.settings.FeedSettings
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wittrplayer.app.data.local.entity.CategoryEntity
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.repository.CategoryRepository
import com.wittrplayer.app.data.repository.DuplicateFeedException
import com.wittrplayer.app.data.repository.EpisodePager
import com.wittrplayer.app.data.repository.EpisodeRepository
import com.wittrplayer.app.data.repository.FeedRepository
import com.wittrplayer.app.data.repository.FeedRetryPolicy
import com.wittrplayer.app.data.repository.PodcastSearchRepository
import com.wittrplayer.app.data.repository.PodcastSearchResult
import com.wittrplayer.app.data.network.FeedUrl
import com.wittrplayer.app.service.FailureReasons
import com.wittrplayer.app.data.repository.DownloadRepository
import com.wittrplayer.app.domain.usecase.feed.DeleteFeedUseCase
import com.wittrplayer.app.domain.usecase.feed.ScanFolderFeedUseCase
import com.wittrplayer.app.domain.usecase.category.CreateCategoryUseCase
import com.wittrplayer.app.domain.usecase.feed.MoveFeedToCategoryUseCase
import com.wittrplayer.app.service.FeedUpdateWorker
import com.wittrplayer.app.ui.navigation.Screen
import javax.inject.Inject

sealed interface FeedDetailUiState {
    data object Loading : FeedDetailUiState
    data class Success(
        val feed: FeedEntity,
        val episodes: FeedEpisodeList,
        /** What applies to this feed, and what it would follow without settings of its own. */
        val settings: FeedSettings,
        val global: FeedSettings
    ) : FeedDetailUiState
    data class Error(val message: String) : FeedDetailUiState
}

/**
 * ViewModel for FeedDetailScreen.
 *
 * Loads a single feed by [feedId] (from [SavedStateHandle]) and its episodes via
 * [EpisodeRepository.getSummariesForFeed]. The rows on screen come from the pagers. Exposes actions: mark all played,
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
    private val moveFeedToCategoryUseCase: MoveFeedToCategoryUseCase,
    private val createCategoryUseCase: CreateCategoryUseCase,
    private val scanFolderFeedUseCase: ScanFolderFeedUseCase,
    private val podcastSearch: PodcastSearchRepository,
    private val workManager: WorkManager,
    private val dataStore: DataStore<Preferences>
) : ViewModel() {

    val feedId: Long = checkNotNull(savedStateHandle[Screen.FeedEpisodes.ARG_FEED_ID])

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing

    val categories: StateFlow<List<CategoryEntity>> = categoryRepository.getAllCategories()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    private val currentPager = EpisodePager(episodeRepository::getEpisodesByIds, viewModelScope)
    private val olderPager = EpisodePager(episodeRepository::getEpisodesByIds, viewModelScope)
    private val collapsedPager = EpisodePager(episodeRepository::getEpisodesByIds, viewModelScope)

    /** The rows of the three parts of [FeedEpisodeList]. */
    val currentRows: Flow<PagingData<EpisodeEntity>> = currentPager.episodes
    val olderRows: Flow<PagingData<EpisodeEntity>> = olderPager.episodes
    val collapsedRows: Flow<PagingData<EpisodeEntity>> = collapsedPager.episodes

    private val episodeList: Flow<FeedEpisodeList> = episodeRepository.getSummariesForFeed(feedId)
        .map { FeedEpisodeList.of(it) }
        .flowOn(Dispatchers.Default)
        .onEach { list ->
            currentPager.show(list.current.map { it.id })
            olderPager.show(list.older.map { it.id })
            collapsedPager.show(list.collapsed.map { it.id })
        }

    val uiState: StateFlow<FeedDetailUiState> = combine(
        feedRepository.getFeedByIdFlow(feedId),   // live Room Flow — re-emits on every DB write
        episodeList,
        dataStore.data
    ) { feed, episodes, prefs ->
        if (feed == null) {
            FeedDetailUiState.Error("Feed not found")
        } else {
            FeedDetailUiState.Success(feed, episodes, FeedSettings(feed, prefs), FeedSettings(null, prefs))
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
        val name = "refresh_feed_$feedId"
        val startedAt = System.currentTimeMillis()
        workManager.enqueueUniqueWork(
            name,
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<FeedUpdateWorker>()
                .setInputData(workDataOf(
                    FeedUpdateWorker.KEY_FEED_ID  to feedId,
                    FeedUpdateWorker.KEY_IS_MANUAL to true
                ))
                .build()
        )
        // Until the feed is stored or has failed. The work itself goes on, with the downloads.
        viewModelScope.launch {
            _isRefreshing.value = true
            withTimeoutOrNull(60_000) {
                merge(
                    workManager.getWorkInfosForUniqueWorkFlow(name).filter { work -> work.isNotEmpty() && work.all { it.state.isFinished } },
                    feedRepository.getFeedByIdFlow(feedId).filter { it == null || it.lastUpdated >= startedAt }
                ).first()
            }
            _isRefreshing.value = false
        }
    }

    private val _findPodcast = MutableStateFlow<FindPodcast?>(null)

    /** The search for a podcast that is gone from its address, or null. */
    val findPodcast: StateFlow<FindPodcast?> = _findPodcast
    private var findJob: Job? = null

    /** Searches by title. Only offered when [FeedRetryPolicy.canSearchForIt] says so. */
    fun searchForIt() {
        val feed = (uiState.value as? FeedDetailUiState.Success)?.feed ?: return
        if (!FeedRetryPolicy.canSearchForIt(feed, System.currentTimeMillis())) return
        _findPodcast.value = FindPodcast.Searching
        findJob = viewModelScope.launch {
            _findPodcast.value = podcastSearch.search(feed.title).fold(
                onSuccess = { results ->
                    FindPodcast.Found(results.distinctBy { it.feedUrl }.filter { FeedUrl.key(it.feedUrl) != FeedUrl.key(feed.url) })
                },
                onFailure = { FindPodcast.Failed("The search did not work. Check your connection and try again.") }
            )
        }
    }

    /** The user confirmed [result]. [onMerged] gets the podcast to show instead, when that one was in the list already. */
    fun useFoundPodcast(result: PodcastSearchResult, onMerged: (feedId: Long) -> Unit) {
        _findPodcast.value = FindPodcast.Saving
        findJob = viewModelScope.launch {
            feedRepository.replaceAddress(feedId, result.feedUrl).fold(
                onSuccess = { id ->
                    _findPodcast.value = null
                    if (id == feedId) refresh() else onMerged(id)   // refresh() starts the downloads
                },
                onFailure = { _findPodcast.value = FindPodcast.Failed(FailureReasons.sentence("This one does not load either", FailureReasons.forFeed(it))) }
            )
        }
    }

    fun closeFindPodcast() {
        findJob?.cancel()
        _findPodcast.value = null
    }

    private val _message = MutableStateFlow<String?>(null)

    /** Something to tell the user briefly, until it was shown. */
    val message: StateFlow<String?> = _message

    fun messageShown() { _message.value = null }

    /** For a folder feed: looks for new and removed files, and reads the title, artist and length of all files again. */
    fun rescanFolder() {
        if (_isRefreshing.value) return
        viewModelScope.launch {
            _isRefreshing.value = true
            _message.value = scanFolderFeedUseCase(feedId, readTagsAgain = true).fold(
                onSuccess = { it.describe() },
                onFailure = { "This folder cannot be read. Nothing was changed." }
            )
            _isRefreshing.value = false
        }
    }

    /** Mark every episode in this feed as played. */
    fun markAllPlayed() {
        viewModelScope.launch {
            val state = uiState.value as? FeedDetailUiState.Success ?: return@launch
            episodeRepository.batchMarkPlayed(state.episodes.shown(isExpanded = true).map { it.id })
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
            val prefs = dataStore.data.first()
            fun isManual(feed: FeedEntity) = FeedSettings(feed, prefs).downloadStrategy == DownloadStrategy.MANUAL
            if (existing != null && !isManual(existing) && isManual(feed)) {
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
