package com.wittrplayer.app.data.local.entity

import com.wittrplayer.app.data.parser.ParsedFeed
import com.wittrplayer.app.data.repository.FeedHealth

/**
 * The columns of [FeedEntity] that a successful refresh may write. Room updates only these, so category
 * membership and every per-feed setting keep the value they have in the database, even when the user changes
 * them while the feed is being fetched.
 *
 * Never add a column the user can set. The feed URL is one of those, so redirects are stored separately by
 * [com.wittrplayer.app.data.local.dao.FeedDao.replaceFeedUrl].
 */
data class FeedRssUpdate(
    val id: Long,
    val title: String,
    val description: String,
    val imageUrl: String?,
    val author: String,
    val website: String,
    val lastUpdated: Long,
    val lastUpdateFailed: Boolean,
    val lastUpdateError: String?,
    val problem: FeedProblem?,
    val failingSince: Long?,
    val problemCheckedAt: Long?,
    val fundingUrl: String?,
    val fundingText: String?
) {
    companion object {
        /** Values missing from the RSS keep what [feed] already has. */
        fun from(feed: FeedEntity, parsed: ParsedFeed, now: Long) = FeedRssUpdate(
            id               = feed.id,
            title            = parsed.title.ifEmpty { feed.title },
            description      = parsed.description.ifEmpty { feed.description },
            imageUrl         = parsed.imageUrl ?: feed.imageUrl,
            author           = parsed.author.ifEmpty { feed.author },
            website          = parsed.website.ifEmpty { feed.website },
            lastUpdated      = now,
            lastUpdateFailed = false,
            lastUpdateError  = null,
            problem          = FeedHealth.afterSuccess(parsed.episodes),
            failingSince     = null,
            problemCheckedAt = null,
            // As the feed has it now: a link that the publisher took out goes
            fundingUrl       = parsed.funding?.url,
            fundingText      = parsed.funding?.text
        )
    }
}
