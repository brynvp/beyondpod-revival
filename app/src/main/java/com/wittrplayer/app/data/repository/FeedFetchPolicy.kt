package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.network.FeedMark

/**
 * Decides when an update asks the server whether the feed has changed, in place of fetching all of it. Most feeds are the same
 * at most updates, so this saves nearly all the data and battery of the updates.
 *
 * A server can answer wrongly, and say "nothing has changed" for ever. So the feed is fetched in full at least once a day, and
 * always when the user refreshes this one podcast (the owner's choice of 2026-12-25). Pure Kotlin, so the rule can be unit tested.
 */
object FeedFetchPolicy {

    private const val FOLDER_SCAN_EVERY_MS = 24 * 3_600_000L
    private const val JUST_SCANNED_MS = 60_000L

    /**
     * Whether an update looks through the folder of [feed] again. Once a day: a large library on a memory card or in a cloud
     * app is a lot of work every few hours. "Rescan folder" does not ask this. [FeedEntity.lastUpdated] is the last scan.
     */
    fun isFolderScanDue(feed: FeedEntity, now: Long): Boolean = now - feed.lastUpdated !in 0 until FOLDER_SCAN_EVERY_MS

    /** The same when the user opens the folder: always, unless it was looked through a moment ago. */
    fun isFolderScanDueOnOpen(feed: FeedEntity, now: Long): Boolean = now - feed.lastUpdated !in 0 until JUST_SCANNED_MS

    const val FULL_FETCH_EVERY_MS = 24 * 3_600_000L

    /**
     * The mark to send with the request, or null to fetch the feed in full.
     *
     * @param isByHand the user refreshed this one podcast
     */
    fun markToSend(feed: FeedEntity, isByHand: Boolean, now: Long): FeedMark? {
        if (isByHand || feed.lastUpdated == 0L) return null
        // After trouble of any kind the whole feed says most
        if (feed.lastUpdateError != null || feed.lastUpdateFailed || feed.problem != null) return null
        val fullFetchAt = feed.lastFullFetchAt ?: return null
        if (now - fullFetchAt !in 0 until FULL_FETCH_EVERY_MS) return null   // also when the clock went back
        return FeedMark.of(feed.etag, feed.lastModified)
    }
}
