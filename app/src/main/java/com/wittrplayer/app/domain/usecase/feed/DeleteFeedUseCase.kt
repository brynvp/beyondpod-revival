package com.wittrplayer.app.domain.usecase.feed

import com.wittrplayer.app.data.repository.FeedRepository
import javax.inject.Inject

class DeleteFeedUseCase @Inject constructor(
    private val feedRepository: FeedRepository
) {
    /** Delete a feed and optionally its downloaded files. */
    suspend operator fun invoke(feedId: Long, deleteDownloads: Boolean = true) {
        feedRepository.deleteFeed(feedId, deleteDownloads)
    }
}
