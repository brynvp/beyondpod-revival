package com.wittrplayer.app.domain.usecase.feed

import com.wittrplayer.app.data.repository.FeedRepository
import javax.inject.Inject

class MoveFeedToCategoryUseCase @Inject constructor(
    private val feedRepository: FeedRepository
) {
    suspend operator fun invoke(feedId: Long, categoryId: Long?, isPrimary: Boolean = true) {
        feedRepository.moveFeedToCategory(feedId, categoryId, isPrimary)
    }
}
