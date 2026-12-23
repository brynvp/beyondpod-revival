package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.network.FeedFetcher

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
        FeedFetcher.isTemporary(error) && now - maxOf(feed.lastUpdated, feed.createdAt) < DEAD_AFTER_MS
}
