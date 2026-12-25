package com.wittrplayer.app.ui.screens.downloads

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wittrplayer.app.data.local.dao.MAX_SQL_LIST
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.EpisodeSummary
import com.wittrplayer.app.data.repository.ActiveDownload
import com.wittrplayer.app.data.repository.DownloadRepository
import com.wittrplayer.app.data.repository.EpisodeRepository
import com.wittrplayer.app.data.repository.FeedRepository
import com.wittrplayer.app.ui.components.UndoMessages
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class DownloadRow(val download: ActiveDownload, val feedTitle: String)
data class EpisodeRow(val episode: EpisodeEntity, val feedTitle: String)

/**
 * What changes rarely: the failures and what is on the phone.
 *
 * @param sizes of each downloaded file, by episode
 * @param freeBytes on the storage that holds the downloads, or null when it cannot be told
 */
data class DownloadsUiState(
    val failed: List<EpisodeRow>, val downloaded: List<EpisodeSummary>, val groups: List<DownloadGroup>, val sizes: Map<Long, Long>,
    val usedBytes: Long, val freeBytes: Long?, val sort: GroupSort
)

@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val downloadRepository: DownloadRepository,
    private val episodeRepository: EpisodeRepository,
    feedRepository: FeedRepository,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val feeds = feedRepository.getAllFeeds().map { list -> list.associateBy { it.id } }
    private val sort = MutableStateFlow(GroupSort.SIZE)
    private val _open = MutableStateFlow<Set<Long>>(emptySet())

    /** The podcasts whose downloads are shown. All are closed at first. */
    val open: StateFlow<Set<Long>> = _open

    /**
     * What waits or runs, on its own: it changes every second while something downloads, and the rest of the screen does not have to be
     * worked out again for that. Null while loading.
     */
    val active: StateFlow<List<DownloadRow>?> = combine(downloadRepository.getActiveDownloads(), feeds) { active, feeds ->
        active.map { DownloadRow(it, feeds[it.episode.feedId]?.title.orEmpty()) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(1_000), null)

    /** Null while loading. */
    val state: StateFlow<DownloadsUiState?> = combine(
        downloadRepository.getFailedDownloads(), downloadRepository.getDownloadedSummaries(), downloadRepository.getDownloadSizes(), feeds, sort
    ) { failed, downloaded, sizes, feeds, sort ->
        DownloadsUiState(
            failed.map { EpisodeRow(it, feeds[it.feedId]?.title.orEmpty()) }, downloaded, DownloadGroups.of(downloaded, sizes, feeds, sort), sizes,
            usedBytes = downloaded.sumOf { sizes[it.id] ?: 0L }, freeBytes = freeBytes(), sort = sort
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(1_000), null)

    /** The full rows of the open groups, by podcast and in the order of the group. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val openEpisodes: StateFlow<Map<Long, List<EpisodeEntity>>> = combine(state, _open) { state, open ->
        state?.groups.orEmpty().filter { it.feedId in open }.associate { group -> group.feedId to group.episodes }
    }.distinctUntilChanged().mapLatest { groups ->
        groups.mapValues { (_, summaries) ->
            val rows = summaries.map { it.id }.chunked(MAX_SQL_LIST).flatMap { episodeRepository.getEpisodesByIds(it) }.associateBy { it.id }
            summaries.mapNotNull { rows[it.id] }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(1_000), emptyMap())

    private suspend fun freeBytes(): Long? = withContext(Dispatchers.IO) {
        runCatching { (context.getExternalFilesDir(null) ?: context.filesDir).usableSpace }.getOrNull()
    }

    fun toggle(feedId: Long) = _open.update { if (feedId in it) it - feedId else it + feedId }

    fun sortBy(choice: GroupSort) { sort.value = choice }

    fun cancel(episodeId: Long) {
        viewModelScope.launch { downloadRepository.cancelDownload(episodeId) }
    }

    fun dismiss(episode: EpisodeEntity) {
        viewModelScope.launch {
            downloadRepository.dismissFailedDownload(episode.id)
            UndoMessages.show("Removed from the failed downloads") {
                downloadRepository.showFailedDownloadAgain(episode.id, episode.downloadError)
            }
        }
    }

    fun cancelAll() {
        viewModelScope.launch { downloadRepository.cancelAllDownloads() }
    }

    /**
     * Deletes what the user confirmed, with the same step as "Delete download" in the menu of an episode. That step refuses an episode
     * that is protected, also one that became so after the question. Returns how many files went.
     */
    suspend fun delete(cleanUp: CleanUp): Int = withContext(NonCancellable) {   // leaving the screen does not stop it halfway
        cleanUp.episodeIds.count { downloadRepository.deleteDownload(it).isSuccess }
    }

    fun run(cleanUp: CleanUp) {
        viewModelScope.launch { delete(cleanUp) }
    }
}
