package com.wittrplayer.app.ui.screens.feeddetail

import kotlinx.coroutines.NonCancellable
import com.wittrplayer.app.ui.components.UndoMessages
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import com.wittrplayer.app.data.settings.FeedSettings
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wittrplayer.app.data.local.entity.CategoryEntity
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.EpisodeFilter
import com.wittrplayer.app.data.local.entity.EpisodeSortOrder
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.repository.FeedFetchPolicy
import com.wittrplayer.app.data.repository.BookCovers
import com.wittrplayer.app.data.repository.BookFolder
import com.wittrplayer.app.data.repository.CategoryRepository
import com.wittrplayer.app.data.repository.DuplicateFeedException
import com.wittrplayer.app.data.repository.EpisodePager
import com.wittrplayer.app.data.repository.EpisodeRepository
import com.wittrplayer.app.data.repository.FeedRepository
import com.wittrplayer.app.data.repository.FeedSort
import com.wittrplayer.app.data.repository.FolderFeeds
import com.wittrplayer.app.data.repository.FolderLevel
import com.wittrplayer.app.data.repository.FolderUnavailableException
import com.wittrplayer.app.data.repository.DownloadRepository
import com.wittrplayer.app.domain.usecase.feed.ScanFolderFeedUseCase
import com.wittrplayer.app.domain.usecase.category.CreateCategoryUseCase
import com.wittrplayer.app.domain.usecase.feed.MoveFeedToCategoryUseCase
import com.wittrplayer.app.service.FeedUpdateScheduler
import com.wittrplayer.app.ui.navigation.Screen
import javax.inject.Inject

sealed interface FeedDetailUiState {
    data object Loading : FeedDetailUiState
    data class Success(
        val feed: FeedEntity,
        val episodes: FeedEpisodeList,
        /** What applies to this feed, and what it would follow without settings of its own. */
        val settings: FeedSettings,
        val global: FeedSettings,
        /** The subfolders and progress of a folder on the phone. */
        val level: FolderLevel? = null,
        /** How many episodes the podcast has, whatever [FeedEntity.episodeFilter] leaves of them in [episodes]. */
        val total: Int = episodes.size
    ) : FeedDetailUiState
    data class Error(val message: String) : FeedDetailUiState
}

/**
 * ViewModel for FeedDetailScreen.
 *
 * Loads a single feed by [feedId] (from [SavedStateHandle]) and its episodes via
 * [EpisodeRepository.getSummariesForFeed]. The rows on screen come from the pagers. Exposes actions: mark all played,
 * and update feed properties. Finding a podcast again and unsubscribing are in FeedFixViewModel.
 */
@HiltViewModel
class FeedDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val feedRepository: FeedRepository,
    private val episodeRepository: EpisodeRepository,
    private val categoryRepository: CategoryRepository,
    private val downloadRepository: DownloadRepository,
    private val moveFeedToCategoryUseCase: MoveFeedToCategoryUseCase,
    private val createCategoryUseCase: CreateCategoryUseCase,
    private val scanFolderFeedUseCase: ScanFolderFeedUseCase,
    private val folderFeeds: FolderFeeds,
    private val bookFolder: BookFolder,
    private val covers: BookCovers,
    private val feedUpdateScheduler: FeedUpdateScheduler,
    private val dataStore: DataStore<Preferences>
) : ViewModel() {

    val feedId: Long = checkNotNull(savedStateHandle[Screen.FeedEpisodes.ARG_FEED_ID])

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing

    init {
        // A folder is looked through when the user opens it, and otherwise once a day. Quietly: only "Rescan folder" reports.
        viewModelScope.launch {
            val feed = feedRepository.getFeedById(feedId)?.takeIf { it.isVirtualFeed } ?: return@launch
            if (!FeedFetchPolicy.isFolderScanDueOnOpen(feed, System.currentTimeMillis())) return@launch
            if (scanFolderFeedUseCase(feedId, readTagsAgain = false).isSuccess) feed.folderRoot?.let { folderFeeds.addNewBooks(listOf(it)) }
        }
    }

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

    /** The list as the user asked for it: sorted, and only what the filter of the podcast lets through. With the number of all episodes. */
    private val episodeList: Flow<Pair<FeedEpisodeList, Int>> = combine(
        episodeRepository.getSummariesForFeed(feedId),
        feedRepository.getFeedByIdFlow(feedId).map { FeedSort.of(it) to it?.episodeFilter }.distinctUntilChanged()
    ) { episodes, (order, filter) -> FeedEpisodeList.of(EpisodeFilter.apply(FeedSort.sort(episodes, order), filter)) to episodes.size }
        .flowOn(Dispatchers.Default)
        .onEach { (list, _) ->
            currentPager.show(list.current.map { it.id })
            olderPager.show(list.older.map { it.id })
            collapsedPager.show(list.collapsed.map { it.id })
        }

    /** A book in a folder can hold other books, so its place there decides what is below it. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val level: Flow<FolderLevel?> = feedRepository.getFeedByIdFlow(feedId)
        .map { feed -> feed?.takeIf { it.isVirtualFeed }?.let { (it.inFolder ?: it.id) to (it.pathInFolder.orEmpty()) } }
        .distinctUntilChanged()
        .flatMapLatest { place -> if (place == null) flowOf(null) else bookFolder.level(place.first, place.second) }

    val uiState: StateFlow<FeedDetailUiState> = combine(
        feedRepository.getFeedByIdFlow(feedId),   // live Room Flow — re-emits on every DB write
        episodeList,
        dataStore.data,
        level
    ) { feed, (episodes, total), prefs, level ->
        if (feed == null) {
            FeedDetailUiState.Error("Podcast not found")
        } else {
            FeedDetailUiState.Success(feed, episodes, FeedSettings(feed, prefs), FeedSettings(null, prefs), level, total)
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = FeedDetailUiState.Loading
    )

    fun refresh() {
        viewModelScope.launch {
            _isRefreshing.value = true
            feedUpdateScheduler.refreshByHand(feedId, feedRepository.getFeedByIdFlow(feedId))
            _isRefreshing.value = false
        }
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
            feedRepository.getFeedById(feedId)?.let { covers.lookAgain(it) }
            _message.value = scanFolderFeedUseCase(feedId, readTagsAgain = true).fold(
                onSuccess = { scan ->
                    val root = feedRepository.getFeedById(feedId)?.folderRoot
                    scan.copy(books = scan.books + if (root == null) 0 else folderFeeds.addNewBooks(listOf(root))).describe()
                },
                onFailure = { (it as? FolderUnavailableException)?.message ?: "This folder cannot be read. Nothing was changed." }
            )
            _isRefreshing.value = false
        }
    }

    /** What this list shows, remembered with the podcast. Null shows every episode. Nothing else changes. */
    fun filterBy(filter: EpisodeFilter?) {
        viewModelScope.launch { feedRepository.setEpisodeFilter(feedId, filter) }
    }

    /** Only changes this list. What is playing, Up next and My Episodes stay as they are. */
    fun sortBy(order: EpisodeSortOrder) {
        viewModelScope.launch { feedRepository.setEpisodeSortOrder(feedId, order) }
    }

    /** Mark every episode in this feed as played. */
    fun markAllPlayed() {
        viewModelScope.launch {
            val state = uiState.value as? FeedDetailUiState.Success ?: return@launch
            // It also takes the episodes out of My Episodes, so it can be undone like any removal from a list
            val marked = withContext(NonCancellable) { episodeRepository.markAllPlayed(state.episodes.shown(isExpanded = true).map { it.id }) }
            if (marked.count > 0) UndoMessages.show(if (marked.count == 1) "Marked 1 episode as played" else "Marked ${marked.count} episodes as played") {
                episodeRepository.undoMarkPlayed(marked)
            }
        }
    }

    /** Persist changes to feed properties (title, category, settings, etc.).
     *  A lower "Downloads to keep per podcast" is only stored here. The next feed update applies it, so a mistaken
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
}
