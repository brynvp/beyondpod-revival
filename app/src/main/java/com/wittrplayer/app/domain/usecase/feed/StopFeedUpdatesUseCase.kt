package com.wittrplayer.app.domain.usecase.feed

import com.wittrplayer.app.data.repository.DownloadRepository
import com.wittrplayer.app.data.repository.FeedRepository
import javax.inject.Inject

/** The user keeps a podcast as it is: no more feed checks or automatic downloads. What the user downloads there themselves goes on. */
class StopFeedUpdatesUseCase @Inject constructor(
    private val feedRepository: FeedRepository,
    private val downloadRepository: DownloadRepository
) {
    suspend operator fun invoke(feedId: Long) {
        feedRepository.setUpdatesStopped(feedId, true)   // first, so that nothing new starts after the rest is cancelled
        downloadRepository.cancelFeedDownloads(feedId)
    }
}
