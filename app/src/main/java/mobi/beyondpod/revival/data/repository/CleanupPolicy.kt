package mobi.beyondpod.revival.data.repository

import mobi.beyondpod.revival.data.local.entity.DownloadStateEnum
import mobi.beyondpod.revival.data.local.entity.DownloadStrategy
import mobi.beyondpod.revival.data.local.entity.EpisodeEntity
import mobi.beyondpod.revival.data.local.entity.FeedEntity

/**
 * Decides which downloads automatic cleanup may delete (§7.7).
 *
 * Every automatic cleanup path goes through [selectForDeletion]: the refresh of a single feed and the
 * cleanup of all feeds. Pure Kotlin with no Android or database access, so the rules can be unit tested.
 */
object CleanupPolicy {

    /**
     * True when "Delete episodes older than" applies to [feed].
     *
     * DOWNLOAD_IN_ORDER feeds have no automatic cleanup. MANUAL feeds are cleaned only when they opt in.
     * Virtual folder feeds list the user's own files, which the app did not download.
     */
    fun appliesAgeLimit(feed: FeedEntity): Boolean = !feed.isVirtualFeed && when (feed.downloadStrategy) {
        DownloadStrategy.GLOBAL,
        DownloadStrategy.DOWNLOAD_NEWEST,
        DownloadStrategy.STREAM_NEWEST     -> true
        DownloadStrategy.MANUAL            -> feed.allowCleanupForManual
        DownloadStrategy.DOWNLOAD_IN_ORDER -> false
    }

    /** True when "Keep at most" applies to [feed]. */
    fun appliesKeepLimit(feed: FeedEntity): Boolean =
        appliesAgeLimit(feed) && feed.downloadStrategy != DownloadStrategy.STREAM_NEWEST

    /**
     * Returns the episodes in [downloaded] whose files should be deleted.
     *
     * @param keepIds     episodes inside the feed's keep window, or null when there is no keep limit
     * @param ageCutoffMs episodes published before this time are too old, or null when there is no age limit
     * @param playingId   the episode being played, which is never deleted (Q9)
     */
    fun selectForDeletion(
        feed: FeedEntity,
        downloaded: List<EpisodeEntity>,
        keepIds: Set<Long>?,
        ageCutoffMs: Long?,
        playingId: Long
    ): List<EpisodeEntity> {
        val ageLimit = ageCutoffMs.takeIf { appliesAgeLimit(feed) }
        val keepLimit = keepIds.takeIf { appliesKeepLimit(feed) }
        return downloaded.filter { ep ->
            ep.downloadState == DownloadStateEnum.DOWNLOADED &&
                !ep.isProtected &&              // absolute veto (rule #4)
                ep.id != playingId &&
                (isTooOld(ep, ageLimit) || isBeyondKeepLimit(ep, keepLimit))
        }
    }

    /**
     * An episode with no publish date (0) is never too old. A manual download ages from the day it was
     * downloaded. Otherwise an old episode the user just asked for would be deleted as soon as it finished.
     */
    private fun isTooOld(ep: EpisodeEntity, ageCutoffMs: Long?): Boolean {
        if (ageCutoffMs == null || ep.pubDate <= 0L || ep.pubDate >= ageCutoffMs) return false
        return !ep.isManualDownload || (ep.downloadedAt != null && ep.downloadedAt < ageCutoffMs)
    }

    /** Manual downloads are exempt: the limit only manages what auto-download fetched (§0.4). */
    private fun isBeyondKeepLimit(ep: EpisodeEntity, keepIds: Set<Long>?): Boolean =
        keepIds != null && !ep.isManualDownload && ep.id !in keepIds
}
