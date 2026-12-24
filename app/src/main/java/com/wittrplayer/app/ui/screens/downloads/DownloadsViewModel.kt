package com.wittrplayer.app.ui.screens.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.EpisodeSummary
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.repository.ActiveDownload
import com.wittrplayer.app.data.repository.DownloadRepository
import com.wittrplayer.app.data.repository.EpisodePager
import com.wittrplayer.app.data.repository.EpisodeRepository
import com.wittrplayer.app.data.repository.FeedRepository
import com.wittrplayer.app.ui.components.UndoMessages
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class DownloadRow(val download: ActiveDownload, val feedTitle: String)
data class EpisodeRow(val episode: EpisodeEntity, val feedTitle: String)

/** @param feeds by ID, for the titles and artwork */
data class DownloadsUiState(
    val active: List<DownloadRow>, val failed: List<EpisodeRow>, val downloaded: List<EpisodeSummary>, val feeds: Map<Long, FeedEntity>
) {
    val isEmpty get() = active.isEmpty() && failed.isEmpty() && downloaded.isEmpty()
}

@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val downloadRepository: DownloadRepository,
    episodeRepository: EpisodeRepository,
    feedRepository: FeedRepository
) : ViewModel() {

    private val pager = EpisodePager(episodeRepository::getEpisodesByIds, viewModelScope)

    /** The rows of [DownloadsUiState.downloaded]. */
    val downloadedRows: Flow<PagingData<EpisodeEntity>> = pager.episodes

    /** Null while loading. */
    val state: StateFlow<DownloadsUiState?> = combine(
        downloadRepository.getActiveDownloads(), downloadRepository.getFailedDownloads(),
        downloadRepository.getDownloadedSummaries().onEach { list -> pager.show(list.map { it.id }) },
        feedRepository.getAllFeeds()
    ) { active, failed, downloaded, feeds ->
        val byId = feeds.associateBy { it.id }
        fun titleOf(episode: EpisodeEntity) = byId[episode.feedId]?.title.orEmpty()
        DownloadsUiState(
            active.map { DownloadRow(it, titleOf(it.episode)) }, failed.map { EpisodeRow(it, titleOf(it)) }, downloaded, byId
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(1_000), null)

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
}
