package mobi.beyondpod.revival.data.repository

import mobi.beyondpod.revival.data.local.entity.DownloadStateEnum
import mobi.beyondpod.revival.data.local.entity.EpisodeEntity

/**
 * Decides how much auto-download may fetch for a feed (§7.7).
 *
 * Auto-download runs again after every finished download ([mobi.beyondpod.revival.service.DownloadCompleteReceiver]),
 * so a limit per run is not enough: each rule here has to reach a point where nothing is left to fetch.
 * Pure Kotlin with no Android or database access, so the rules can be unit tested.
 */
object AutoDownloadPolicy {

    /**
     * Number of newest episodes auto-download keeps on the device for GLOBAL and DOWNLOAD_NEWEST feeds.
     *
     * "Keep at most" ([keepCount], null = no limit) can only lower [downloadCount], never raise it. Fetching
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
     * Number of episodes a DOWNLOAD_IN_ORDER feed may fetch now. The feed keeps [downloadCount] unplayed
     * episodes ready, so the next one is fetched only after the user has played one.
     */
    fun inOrderSlots(downloadCount: Int, inFlight: Int, unplayedAutoDownloads: Int): Int =
        (downloadCount - inFlight - unplayedAutoDownloads).coerceAtLeast(0)
}
