package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.network.FeedFetcher
import com.wittrplayer.app.data.network.PrivateFeed
import com.wittrplayer.app.service.FailureReasons

/**
 * Decides whether a failed feed refresh is tried again before the next scheduled update (§9). Each failure gets at
 * most [MAX_RETRIES] retries, 10, 20 and 40 minutes apart. Pure Kotlin, so the rules can be unit tested.
 */
object FeedRetryPolicy {

    const val MAX_RETRIES = 3
    const val FIRST_DELAY_MINUTES = 10L

    /** WorkManager doubles this after every retry. */
    const val BACKOFF_MINUTES = 20L

    /** After this long without one successful refresh a feed counts as dead: only scheduled updates still try it. */
    private const val DEAD_AFTER_MS = 3 * 86_400_000L

    fun shouldRetry(feed: FeedEntity, error: Throwable?, now: Long): Boolean =
        FeedFetcher.isTemporary(error) && !isDead(feed, now)

    private fun isDead(feed: FeedEntity, now: Long) = now - maxOf(feed.lastUpdated, feed.createdAt) >= DEAD_AFTER_MS

    /**
     * True when the podcast really is gone from its address, so the app offers to search for it. A server that cannot be
     * found may only be down, so that takes a few days. Never for a private feed: its title goes to a search service, and
     * a public feed would replace what the user pays for.
     */
    fun canSearchForIt(feed: FeedEntity, now: Long): Boolean {
        val reason = feed.lastUpdateError ?: return false
        if (feed.isVirtualFeed || PrivateFeed.isPrivate(feed.url)) return false
        return FailureReasons.isGone(reason) || (FailureReasons.isUnknownServer(reason) && isDead(feed, now))
    }
}
