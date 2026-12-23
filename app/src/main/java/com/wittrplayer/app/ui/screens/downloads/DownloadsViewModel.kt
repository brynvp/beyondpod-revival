package com.wittrplayer.app.ui.screens.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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

@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val downloadRepository: DownloadRepository,
    feedRepository: FeedRepository
) : ViewModel() {

    /** Null while loading. */
    val downloads: StateFlow<List<DownloadRow>?> =
        combine(downloadRepository.getActiveDownloads(), feedRepository.getAllFeeds()) { downloads, feeds ->
            val titles = feeds.associate { it.id to it.title }
            downloads.map { DownloadRow(it, titles[it.episode.feedId].orEmpty()) }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(1_000), null)

    fun cancel(episodeId: Long) {
        viewModelScope.launch { downloadRepository.cancelDownload(episodeId) }
    }

    fun cancelAll() {
        viewModelScope.launch { downloadRepository.cancelAllDownloads() }
    }
}
