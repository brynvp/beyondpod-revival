package com.wittrplayer.app.domain.usecase.feed

import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.repository.FeedRepository
import javax.inject.Inject

class SubscribeToFeedUseCase @Inject constructor(
    private val feedRepository: FeedRepository
) {
    suspend operator fun invoke(url: String): Result<FeedEntity> =
        feedRepository.subscribeToFeed(url)
}
