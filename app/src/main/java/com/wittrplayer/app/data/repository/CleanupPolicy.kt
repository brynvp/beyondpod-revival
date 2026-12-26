package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.PlayState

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
     * Folder feeds, podcasts with a problem and podcasts whose updates are stopped keep everything, see [FeedEntity.keepsAllDownloads].
     */
    fun appliesAgeLimit(feed: FeedEntity): Boolean = !feed.keepsAllDownloads && when (feed.downloadStrategy) {
        DownloadStrategy.GLOBAL,
        DownloadStrategy.DOWNLOAD_NEWEST,
        DownloadStrategy.STREAM_NEWEST     -> true
        DownloadStrategy.MANUAL            -> feed.allowCleanupForManual
        DownloadStrategy.DOWNLOAD_IN_ORDER -> false
    }

    /** True when "Downloads to keep per podcast" applies to [feed]. */
    fun appliesKeepLimit(feed: FeedEntity): Boolean =
        appliesAgeLimit(feed) && feed.downloadStrategy != DownloadStrategy.STREAM_NEWEST

    /**
     * Returns the episodes in [downloaded] whose files should be deleted.
     *
     * @param keepIds     episodes inside the feed's keep window, or null when there is no keep limit
     * @param ageCutoffMs episodes published before this time are too old, or null when there is no age limit
     * @param playingId   the episode being played, which is never deleted (Q9)
     * @param upNextIds   the episodes that wait in Up next. They stay while they are there, also beyond a limit (the owner's
     *                    choice of 2026-12-25). This is not [EpisodeEntity.isProtected]: it ends when they leave Up next.
     */
    fun selectForDeletion(
        feed: FeedEntity,
        downloaded: List<EpisodeEntity>,
        keepIds: Set<Long>?,
        ageCutoffMs: Long?,
        playingId: Long,
        upNextIds: Set<Long> = emptySet()
    ): List<EpisodeEntity> {
        val ageLimit = ageCutoffMs.takeIf { appliesAgeLimit(feed) }
        val keepLimit = keepIds.takeIf { appliesKeepLimit(feed) }
        return downloaded.filter { ep ->
            ep.downloadState == DownloadStateEnum.DOWNLOADED &&
                !ep.isProtected &&              // absolute veto (rule #4)
                ep.id != playingId &&
                ep.id !in upNextIds &&
                !isUnplayedManualDownload(ep) &&
                (isTooOld(ep, ageLimit) || isBeyondKeepLimit(ep, keepLimit))
        }
    }

    /**
     * The user asked for this file and has not played it yet, so neither limit may delete it (§0.4). Once it has
     * been played, the same rules apply as for any other download.
     */
    private fun isUnplayedManualDownload(ep: EpisodeEntity): Boolean =
        ep.isManualDownload && (ep.playState != PlayState.PLAYED || ep.replayPending)

    /** An episode with no publish date (0) is never too old. */
    private fun isTooOld(ep: EpisodeEntity, ageCutoffMs: Long?): Boolean =
        ageCutoffMs != null && ep.pubDate > 0L && ep.pubDate < ageCutoffMs

    private fun isBeyondKeepLimit(ep: EpisodeEntity, keepIds: Set<Long>?): Boolean =
        keepIds != null && ep.id !in keepIds
}
