package com.wittrplayer.app.domain.usecase.feed

import com.wittrplayer.app.data.repository.FeedRepository
import javax.inject.Inject

class DeleteFeedUseCase @Inject constructor(
    private val feedRepository: FeedRepository
) {
    /** Deletes a feed with its downloads. See [FeedRepository.deleteFeed] for [includingProtected]. */
    suspend operator fun invoke(feedId: Long, includingProtected: Boolean) {
        feedRepository.deleteFeed(feedId, deleteDownloads = true, includingProtected)
    }
}
