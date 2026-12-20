package mobi.beyondpod.revival.data.repository

import mobi.beyondpod.revival.data.local.entity.FeedEntity
import java.io.IOException

/** The server answered a feed request with an error status. */
class FeedHttpException(val code: Int) : IOException("The server answered with error $code")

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
        isTemporary(error) && now - maxOf(feed.lastUpdated, feed.createdAt) < DEAD_AFTER_MS

    /**
     * Network trouble, an overloaded server (5xx, 429) and a timeout can pass. A missing or forbidden feed, a bad
     * address and a file that is not a feed stay the same within an hour.
     */
    private fun isTemporary(error: Throwable?): Boolean = when (error) {
        is FeedHttpException -> error.code >= 500 || error.code == 408 || error.code == 429
        else                 -> error is IOException
    }
}
