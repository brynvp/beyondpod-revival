package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity

/**
 * Decides how much auto-download may fetch for a feed (§7.7).
 *
 * Auto-download runs again after every finished download ([DownloadRunner.onDownloaded]),
 * so a limit per run is not enough: each rule here has to reach a point where nothing is left to fetch.
 * Pure Kotlin with no Android or database access, so the rules can be unit tested.
 */
object AutoDownloadPolicy {

    /**
     * Number of newest episodes auto-download keeps on the device for GLOBAL and DOWNLOAD_NEWEST feeds.
     *
     * "Downloads to keep per podcast" ([keepCount], null = no limit) can only lower [downloadCount], never raise it. Fetching
     * more than the keep limit would make cleanup delete the extra, and the next older episode would take its
     * place, one by one through the whole feed.
     */
    fun newestWindowSize(downloadCount: Int, keepCount: Int?): Int =
        if (keepCount == null) downloadCount else minOf(downloadCount, keepCount)

    /**
     * Picks the episodes to fetch from [window], the feed's newest [newestWindowSize] episodes.
     * Episodes older than [ageCutoffMs] are skipped, because age cleanup would delete them again.
     */
    fun selectNewest(window: List<EpisodeEntity>, ageCutoffMs: Long?, slots: Int): List<EpisodeEntity> =
        window
            .filter { it.downloadState == DownloadStateEnum.NOT_DOWNLOADED }
            .filter { ageCutoffMs == null || it.pubDate <= 0L || it.pubDate >= ageCutoffMs }
            .take(slots.coerceAtLeast(0))

    /**
     * The episodes of [window] that automatic download wants on the phone, whatever their state is now. An automatic download
     * that still waits and is not one of them is given up: newer episodes came while the phone slept or had no Wi-Fi, and
     * cleanup would delete it right after it arrived.
     */
    fun wantedIds(window: List<EpisodeEntity>, ageCutoffMs: Long?): Set<Long> =
        window.filter { ageCutoffMs == null || it.pubDate <= 0L || it.pubDate >= ageCutoffMs }.map { it.id }.toSet()

    /**
     * Number of episodes a DOWNLOAD_IN_ORDER feed may fetch now. The feed keeps [downloadCount] unplayed
     * episodes ready, so the next one is fetched only after the user has played one.
     */
    fun inOrderSlots(downloadCount: Int, inFlight: Int, unplayedAutoDownloads: Int): Int =
        (downloadCount - inFlight - unplayedAutoDownloads).coerceAtLeast(0)
}
