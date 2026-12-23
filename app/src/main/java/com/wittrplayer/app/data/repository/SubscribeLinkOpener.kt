package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.network.SubscribeLink
import javax.inject.Inject

/** Turns what the user typed, tapped or shared into the preview of a feed. Stores nothing, see [FeedRepository.previewFeed]. */
class SubscribeLinkOpener @Inject constructor(
    private val feedRepository: FeedRepository,
    private val directory: PodcastSearchRepository
) {
    suspend fun preview(text: String): Result<FeedPreview> {
        val addresses = when (val link = SubscribeLink.of(text)) {
            null -> return Result.failure(IllegalArgumentException("There is no link to a podcast in this text."))
            is SubscribeLink.Feed -> link.addresses
            is SubscribeLink.ApplePodcast -> listOf(directory.findFeedUrl(link.id).getOrElse { return Result.failure(it) })
        }
        var result = feedRepository.previewFeed(addresses.first())
        for (address in addresses.drop(1)) if (result.isFailure) result = feedRepository.previewFeed(address)
        return result
    }
}
