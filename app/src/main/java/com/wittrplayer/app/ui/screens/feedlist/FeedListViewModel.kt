package com.wittrplayer.app.ui.screens.feedlist

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.wittrplayer.app.data.repository.EpisodeRepository
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.data.settings.closedCategories
import com.wittrplayer.app.data.settings.remembersClosedCategories
import com.wittrplayer.app.data.settings.showsUnplayedCounts
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import com.wittrplayer.app.service.FeedUpdateScheduler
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.wittrplayer.app.data.local.entity.CategoryEntity
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.repository.CategoryRepository
import com.wittrplayer.app.data.repository.FeedRepository
import com.wittrplayer.app.service.FeedUpdateWorker
import javax.inject.Inject

data class CategoryWithFeeds(
    val category: CategoryEntity?,   // null = Uncategorized group
    val feeds: List<FeedEntity>,
    val isExpanded: Boolean = true
)

sealed interface FeedListUiState {
    data object Loading : FeedListUiState
    data class Success(val groups: List<CategoryWithFeeds>) : FeedListUiState
    data class Error(val message: String) : FeedListUiState
}

/**
 * ViewModel for FeedListScreen.
 *
 * Groups feeds by primary category. Feeds with no primary category (or whose
 * primary category no longer exists) appear under the implicit "Uncategorized" group.
 *
 * Collapsible state is tracked in [collapsedIds] — a set of category IDs (Long) that
 * are currently collapsed. Null in the set = Uncategorized group is collapsed.
 */
@HiltViewModel
class FeedListViewModel @Inject constructor(
    private val feedRepository: FeedRepository,
    private val categoryRepository: CategoryRepository,
    private val workManager: WorkManager,
    private val episodeRepository: EpisodeRepository,
    private val dataStore: DataStore<Preferences>
) : ViewModel() {

    /** What is closed while "Remember which categories are closed" is off: until the app is closed. */
    private val closedForNow    = MutableStateFlow<Set<Long>>(emptySet())

    /** The closed categories: the remembered ones, or else those of this run of the app. */
    private val collapsedIds: Flow<Set<Long>> = combine(
        dataStore.data.map { it.remembersClosedCategories to it.closedCategories }.distinctUntilChanged(), closedForNow
    ) { (remembers, remembered), forNow -> if (remembers) remembered else forNow }

    private val _isRefreshing   = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing
    private val UNCATEGORIZED_SENTINEL = UNCATEGORIZED

    val uiState: StateFlow<FeedListUiState> = combine(
        categoryRepository.getAllCategories(),
        feedRepository.getAllFeeds(),
        collapsedIds
    ) { categories, feeds, collapsed ->
        buildGroups(categories, feeds, collapsed)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = FeedListUiState.Loading
    )

    fun refresh() {
        // Route through FeedUpdateWorker (ALL_FEEDS) so every feed goes through the full
        // pipeline: fetch → parse → upsert → autoDownloadNewEpisodes.
        // The worker also starts the downloads. KEEP: an update that runs already goes on, and a second pull, here or on
        // My Episodes, does not fetch every podcast once more.
        workManager.enqueueUniqueWork(
            FeedUpdateScheduler.REFRESH_ALL,
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<FeedUpdateWorker>()
                .setInputData(workDataOf(
                    FeedUpdateWorker.KEY_FEED_ID  to FeedUpdateWorker.ALL_FEEDS,
                    FeedUpdateWorker.KEY_IS_MANUAL to true
                ))
                .build()
        )
        // Spinner: show briefly, Room Flows update the UI as each feed completes.
        viewModelScope.launch {
            _isRefreshing.value = true
            delay(1_500)
            _isRefreshing.value = false
        }
    }

    private val _selected = MutableStateFlow<Set<Long>?>(null)

    /** The entries that the user ticked, or null when nothing is being selected. */
    val selected: StateFlow<Set<Long>?> = _selected

    /** Ticks an entry or takes the tick away. The first one starts the selection. */
    fun toggleSelected(feedId: Long) { _selected.value = _selected.value.orEmpty().let { if (feedId in it) it - feedId else it + feedId } }

    fun stopSelecting() { _selected.value = null }

    fun toggleCategory(categoryId: Long?) {
        val key = categoryId ?: UNCATEGORIZED_SENTINEL
        viewModelScope.launch {
            dataStore.edit { prefs ->
                if (prefs.remembersClosedCategories) prefs[AppSettings.CLOSED_CATEGORIES] = toggled(prefs.closedCategories, key).map { it.toString() }.toSet()
                else closedForNow.value = toggled(closedForNow.value, key)
            }
        }
    }

    private fun toggled(closed: Set<Long>, key: Long): Set<Long> = if (key in closed) closed - key else closed + key

    /**
     * "Show unplayed counts on podcasts": for each entry of the list, how many of its episodes are on the phone and not finished. A
     * folder counts the books in it. Empty while the setting is off, and nothing is counted then.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val unplayedCounts: StateFlow<Map<Long, Int>> = dataStore.data.map { it.showsUnplayedCounts }.distinctUntilChanged()
        .flatMapLatest { shows ->
            if (!shows) flowOf(emptyMap())
            else combine(episodeRepository.getUnplayedOnPhoneCounts(), feedRepository.getAllFeeds()) { counts, feeds -> unplayedPerEntry(counts, feeds) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private fun buildGroups(categories: List<CategoryEntity>, all: List<FeedEntity>, collapsed: Set<Long>): FeedListUiState =
        FeedListUiState.Success(podcastGroups(categories, all, collapsed))
}

/** Stands for the podcasts without a category, where a category has its ID. */
const val UNCATEGORIZED = -1L

/**
 * The lists of podcasts: one group per category that has any, in the order of the categories, then the podcasts without one. The car
 * shows the same groups.
 */
fun podcastGroups(categories: List<CategoryEntity>, all: List<FeedEntity>, collapsed: Set<Long> = emptySet()): List<CategoryWithFeeds> {
    // The books in a folder are shown there. One whose folder entry is gone must not get lost.
    val ids = all.map { it.id }.toSet()
    val feeds = all.filter { it.inFolder == null || it.inFolder !in ids }
    val categoryIdSet = categories.map { it.id }.toSet()
    val groups = mutableListOf<CategoryWithFeeds>()

    // One group per category, in sortOrder
    for (category in categories) {
        val catFeeds = feeds.filter { it.primaryCategoryId == category.id }
        if (catFeeds.isNotEmpty()) {
            groups += CategoryWithFeeds(
                category = category,
                feeds = catFeeds,
                isExpanded = category.id !in collapsed
            )
        }
    }

    // Uncategorized = feeds whose primaryCategoryId is null or points to a deleted category
    val uncategorized = feeds.filter {
        it.primaryCategoryId == null || it.primaryCategoryId !in categoryIdSet
    }
    if (uncategorized.isNotEmpty()) {
        groups += CategoryWithFeeds(
            category = null,
            feeds = uncategorized,
            isExpanded = UNCATEGORIZED !in collapsed
        )
    }

    return groups
}

/** The numbers of [counts] per entry of the list: a book in a folder is counted with the entry of that folder. */
internal fun unplayedPerEntry(counts: Map<Long, Int>, feeds: List<FeedEntity>): Map<Long, Int> {
    val ids = feeds.map { it.id }.toSet()
    val entryOf = feeds.associate { it.id to (it.inFolder?.takeIf { folder -> folder in ids } ?: it.id) }
    return counts.entries.groupBy({ entryOf[it.key] ?: it.key }, { it.value }).mapValues { it.value.sum() }
}

/** "12", and "99+" for anything above that. Null for nothing, which is not shown. */
internal fun unplayedLabel(count: Int?): String? = when {
    count == null || count <= 0 -> null
    count > 99                  -> "99+"
    else                        -> count.toString()
}
