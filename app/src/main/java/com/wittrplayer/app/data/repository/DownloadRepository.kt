package com.wittrplayer.app.data.repository

import kotlinx.coroutines.flow.Flow
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.EpisodeSummary

interface DownloadRepository {
    /**
     * Download an episode at the user's request. It is marked as a manual download, so automatic
     * cleanup never deletes it before it has been played.
     *
     * Skipped when Wi-Fi only is on and the network is metered, unless [mobileAllowed] is true. Pass true
     * only after the user has confirmed (see [checkMobileDownloadBlocked]).
     */
    suspend fun enqueueDownload(episodeId: Long, mobileAllowed: Boolean = false)

    /**
     * Marks downloads as downloaded that finished while the app missed the system's broadcast. Run at every app start.
     * Each cleanup does the same first.
     */
    suspend fun recordFinishedDownloads()

    /**
     * Cancel an in-progress or queued download at the user's request. One that has already finished is kept. Auto-download
     * does not start it again; the user can.
     */
    suspend fun cancelDownload(episodeId: Long)

    /** [cancelDownload] for everything in [getActiveDownloads]. */
    suspend fun cancelAllDownloads()

    /** The downloads that wait or run now, of all feeds. Asks for their progress every second while it is collected. */
    fun getActiveDownloads(): Flow<List<ActiveDownload>>

    /** Stops the automatic downloads of a feed that are under way. The user's own go on, and finished ones are kept. */
    suspend fun cancelFeedDownloads(feedId: Long)

    fun getDownloadedSummaries(): Flow<List<EpisodeSummary>>

    /** Downloads that failed, until they are tried again or dismissed. */
    fun getFailedDownloads(): Flow<List<EpisodeEntity>>

    /** Takes a failed download off the list. Auto-download leaves the episode alone; the user can still download it. */
    suspend fun dismissFailedDownload(episodeId: Long)

    /** "Undo" for [dismissFailedDownload], with the [error] it had. */
    suspend fun showFailedDownloadAgain(episodeId: Long, error: String?)

    /**
     * Ends downloads that make no progress, starts waiting ones ([startWaiting]), and records results whose broadcast was missed, so no episode keeps
     * downloading forever. Runs for as long as the app does.
     */
    suspend fun watchDownloads()

    /**
     * Hands waiting downloads to Android until every place is taken. A download that is slow, waits or fails never holds
     * up the others, and one that the user asked for goes first.
     */
    suspend fun startWaiting()

    /** True while downloads wait in the app for their turn. */
    fun hasWaitingDownloads(): Flow<Boolean>

    /**
     * Delete the downloaded file and set downloadState = DELETED.
     * Returns failure if [episodeId] has isProtected = true (absolute veto — no exceptions).
     */
    suspend fun deleteDownload(episodeId: Long): Result<Unit>

    /**
     * Apply the auto-download rule for a feed after a feed refresh.
     * Cleanup always runs BEFORE new downloads are enqueued (§7.7, §9 rule).
     * isProtected episodes are never deleted during cleanup.
     *
     * [AutoDownloadPolicy] caps what is fetched: a manual refresh downloads no more than a scheduled one. With
     * [isManualRefresh] the user is told when the new episodes have to wait for Wi-Fi.
     *
     * A feed update also tries downloads again that failed for a reason that can pass. With [isAfterDownload],
     * right after another download of the feed, it does not: the server would be asked over and over.
     */
    suspend fun autoDownloadNewEpisodes(
        feedId: Long, isManualRefresh: Boolean = false, mobileAllowed: Boolean = false, isAfterDownload: Boolean = false
    )

    /**
     * Returns true when the user has Wi-Fi-only enabled (per-feed or global) but the device
     * is currently on mobile data or another metered network. The caller should show a confirmation dialog before
     * proceeding with downloads and pass [mobileAllowed]=true if the user approves.
     *
     * Always returns false for background/worker callers — the check is only meaningful
     * for manual user-triggered refreshes.
     */
    suspend fun checkMobileDownloadBlocked(feedId: Long): Boolean

    /** Counts what [runGlobalRetentionCleanup] would delete now, without deleting anything. */
    suspend fun previewGlobalRetentionCleanup(): CleanupPreview

    /**
     * Apply the age and keep limits across ALL feeds immediately. Does NOT enqueue any new downloads.
     * isProtected episodes are never deleted (rule #4).
     * Returns the total number of episode files deleted.
     *
     * Call this only after the user has confirmed the count from [previewGlobalRetentionCleanup].
     * Changing a cleanup setting must not call it: the next feed update applies the new limit.
     */
    suspend fun runGlobalRetentionCleanup(): Int
}

/** Number of downloads a cleanup would delete, and the number of feeds they belong to. */
data class CleanupPreview(val downloads: Int, val feeds: Int)
