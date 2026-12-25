package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.FeedProblem
import com.wittrplayer.app.data.network.FeedFetcher
import com.wittrplayer.app.data.network.PrivateFeed

/**
 * Decides whether a failed feed refresh is tried again before the next scheduled update (§9). Each failure gets at
 * most [MAX_RETRIES] retries, after 2, 10, 20 and 40 minutes. Many servers have a problem for just a moment, so the first comes soon. Pure Kotlin, so the rules can be unit tested.
 */
object FeedRetryPolicy {

    const val MAX_RETRIES = 4
    const val FIRST_DELAY_MINUTES = 2L

    /** WorkManager doubles this after every retry. */
    const val BACKOFF_MINUTES = 10L

    /** After this long without one successful refresh a feed counts as dead: only scheduled updates still try it. */
    private const val DEAD_AFTER_MS = 3 * 86_400_000L

    fun shouldRetry(feed: FeedEntity, error: Throwable?, now: Long): Boolean =
        FeedFetcher.isTemporary(error) && !feed.isUpdateStopped && !isDead(feed, now) && FeedHealth.isDue(feed, now)

    private fun isDead(feed: FeedEntity, now: Long) = now - maxOf(feed.lastUpdated, feed.createdAt) >= DEAD_AFTER_MS

    /**
     * True when the app offers to search for the podcast, because it is certain that there is nothing to play at its address.
     * Never for a private feed: its title goes to a search service, and a public feed would replace what the user pays for.
     * Nor when access was refused, which mostly means the same.
     */
    fun canSearchForIt(feed: FeedEntity): Boolean =
        feed.problem in setOf(FeedProblem.CLOSED, FeedProblem.NOT_FOUND, FeedProblem.MOVED, FeedProblem.NO_EPISODES) &&
            !feed.isVirtualFeed && !PrivateFeed.isPrivate(feed.url)
}
