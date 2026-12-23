package com.wittrplayer.app.ui.screens.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.repository.ActiveDownload
import com.wittrplayer.app.data.repository.DownloadRepository
import com.wittrplayer.app.data.repository.FeedRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class DownloadRow(val download: ActiveDownload, val feedTitle: String)
data class EpisodeRow(val episode: EpisodeEntity, val feedTitle: String)

data class DownloadsUiState(val active: List<DownloadRow>, val failed: List<EpisodeRow>) {
    val isEmpty get() = active.isEmpty() && failed.isEmpty()
}

@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val downloadRepository: DownloadRepository,
    feedRepository: FeedRepository
) : ViewModel() {

    /** Null while loading. */
    val state: StateFlow<DownloadsUiState?> = combine(
        downloadRepository.getActiveDownloads(), downloadRepository.getFailedDownloads(), feedRepository.getAllFeeds()
    ) { active, failed, feeds ->
            val titles = feeds.associate { it.id to it.title }
            fun titleOf(episode: EpisodeEntity) = titles[episode.feedId].orEmpty()
            DownloadsUiState(
                active = active.map { DownloadRow(it, titleOf(it.episode)) },
                failed = failed.map { EpisodeRow(it, titleOf(it)) }
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(1_000), null)

    fun cancel(episodeId: Long) {
        viewModelScope.launch { downloadRepository.cancelDownload(episodeId) }
    }

    fun dismiss(episodeId: Long) {
        viewModelScope.launch { downloadRepository.dismissFailedDownload(episodeId) }
    }

    fun cancelAll() {
        viewModelScope.launch { downloadRepository.cancelAllDownloads() }
    }
}
