package com.wittrplayer.app.data.repository

import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withTimeoutOrNull
import com.wittrplayer.app.service.logErrors
import android.os.Environment
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import com.wittrplayer.app.data.local.dao.EpisodeDao
import com.wittrplayer.app.data.backup.RestoreUndo
import com.wittrplayer.app.data.local.dao.FeedDao
import com.wittrplayer.app.data.local.dao.QueueSnapshotDao
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.EpisodeSummary
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.isDownloadCancelled
import com.wittrplayer.app.data.local.entity.isQueuedForStreaming
import com.wittrplayer.app.data.network.Connection
import com.wittrplayer.app.data.network.NetworkPolicy
import com.wittrplayer.app.data.network.Networks
import com.wittrplayer.app.data.settings.FeedSettings
import com.wittrplayer.app.service.AppLog
import com.wittrplayer.app.service.DownloadErrors
import com.wittrplayer.app.service.DownloadKeeper
import com.wittrplayer.app.service.FailureReasons
import com.wittrplayer.app.service.MobileDataPrompts
import com.wittrplayer.app.service.PlaybackStateHolder
import java.io.File
import javax.inject.Inject

private const val TAG = "WP.Download"

/** How many feed updates in a row try a failed download of the user again. After that only the user does. */
private const val MAX_RETRIES_FOR_USER = 10
private const val PROGRESS_INTERVAL_MS = 1_000L
private const val WAITING_INTERVAL_MS = 10_000L

/** The states in which [EpisodeDao.claimDownload] refuses a new download. */
private val NOT_CLAIMABLE = setOf(DownloadStateEnum.DOWNLOADING, DownloadStateEnum.QUEUED, DownloadStateEnum.DOWNLOADED)

/** Every function that uses files moves to a background thread itself. */
class DownloadRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val episodeDao: EpisodeDao,
    private val feedDao: FeedDao,
    private val dataStore: DataStore<Preferences>,
    private val finishedDownloads: FinishedDownloads,
    private val networks: Networks,
    private val runner: DownloadRunner,
    private val systemDownloads: SystemDownloads,
    private val keeper: DownloadKeeper,
    private val queueSnapshotDao: QueueSnapshotDao
) : DownloadRepository {

    // Per-feed mutex — prevents concurrent autoDownloadNewEpisodes calls for the same feed
    // from double-enqueuing episodes. ConcurrentHashMap is thread-safe for getOrPut.
    private val feedDownloadLocks = ConcurrentHashMap<Long, Mutex>()

    init {
        // The next download of the feed starts while this one still has its place, so the work of Android does not end in between
        runner.onDownloaded = { feedId -> autoDownloadNewEpisodes(feedId, isAfterDownload = true) }
    }

    /** What "Wi-Fi only" means for downloads (§7.7). False on mobile data, a metered hotspot, or no network. */
    private fun isUnmetered(): Boolean = networks.connection() == Connection.UNMETERED

    /** "Download on Wi-Fi only": the feed's own setting first, then the global one. */
    private suspend fun isWifiOnly(feed: FeedEntity?): Boolean =
        settingsOf(feed).downloadOnWifiOnly

    override suspend fun checkMobileDownloadBlocked(feedId: Long): Boolean =
        !isUnmetered() && feedDao.getFeedById(feedId).let { it?.isVirtualFeed != true && isWifiOnly(it) }

    private suspend fun settingsOf(feed: FeedEntity?) = FeedSettings(feed, dataStore.data.first())

    /** Episodes whose file is gone can be downloaded again. */
    private suspend fun resetMissingFiles(feedId: Long) {
        // Reconcile DOWNLOADED episodes whose local file no longer exists.
        // Happens when the user clears app storage externally (Android Settings, file manager).
        // Reset these to NOT_DOWNLOADED so they can be re-downloaded automatically.
        // Protected episodes are skipped — getAllDownloadedNonProtected excludes isProtected=1.
        // With the storage away for a moment (a memory card, a phone that just started), every file looks gone
        if (context.getExternalFilesDir(null) == null || Environment.getExternalStorageState() != Environment.MEDIA_MOUNTED) return
        val downloaded = episodeDao.getAllDownloadedNonProtected(feedId)
        var missingCount = 0
        for (ep in downloaded) {
            val path = ep.localFilePath ?: run {
                // DOWNLOADED but no path — data inconsistency; reset so it can be re-fetched
                AppLog.w(TAG, "reconcile: episode=${ep.id} — DOWNLOADED with null localFilePath, resetting")
                episodeDao.changeDownloadState(ep.id, DownloadStateEnum.DOWNLOADED, DownloadStateEnum.NOT_DOWNLOADED)
                missingCount++
                continue
            }
            if (!File(path).exists()) {
                AppLog.w(TAG, "reconcile: episode=${ep.id} — file is missing, resetting to NOT_DOWNLOADED")
                episodeDao.changeDownloadState(ep.id, DownloadStateEnum.DOWNLOADED, DownloadStateEnum.NOT_DOWNLOADED)
                missingCount++
            }
        }
        if (missingCount > 0) {
            AppLog.w(TAG, "reconcile: feed=$feedId — reset $missingCount DOWNLOADED episode(s) with missing files")
        }
    }

    /**
     * Downloads of [feed] that cleanup would delete now. [CleanupPolicy] holds the rules.
     *
     * The keep window is the newest keepCount episodes in any state, not the newest downloads, so old
     * backlog downloads are evicted (v1.0.11). Downloads whose episode has left the feed count in it
     * ([EpisodeDao.getKeepWindow]). A MANUAL feed that opts in to cleanup has no such target,
     * so it keeps its newest downloads instead.
     */
    private suspend fun selectDownloadsToDelete(stored: FeedEntity): List<EpisodeEntity> {
        val settings = settingsOf(stored)
        val feed = stored.copy(downloadStrategy = settings.downloadStrategy)
        if (!CleanupPolicy.appliesAgeLimit(feed)) return emptyList()
        val downloaded = episodeDao.getAllDownloadedNonProtected(feed.id)
        val keepCount = settings.keepLimit
        val keepWindow = when {
            keepCount == null || !CleanupPolicy.appliesKeepLimit(feed) -> null
            feed.downloadStrategy == DownloadStrategy.MANUAL -> downloaded.take(keepCount)
            else -> episodeDao.getKeepWindow(feed.id, keepCount)
        }
        return CleanupPolicy.selectForDeletion(
            feed        = feed,
            downloaded  = downloaded,
            keepIds     = keepWindow?.map { it.id }?.toSet(),
            ageCutoffMs = settings.ageCutoffMs(System.currentTimeMillis()),
            playingId   = PlaybackStateHolder.currentlyPlayingEpisodeId,
            upNextIds   = queueSnapshotDao.getWaitingEpisodeIds().toSet()
        )
    }

    /**
     * Delete the files that cleanup selects for [feed] and mark the episodes DELETED (the rows are kept).
     * Returns the number of downloads deleted. Callers must hold the feed's lock.
     */
    private suspend fun cleanUpFeed(stale: FeedEntity): Int {
        // As it is now: the caller may have read it a while ago, and the user can have stopped its updates since
        val feed = feedDao.getFeedById(stale.id) ?: return 0
        if (feed.isVirtualFeed) return 0
        var deleted = 0
        for (ep in selectDownloadsToDelete(feed)) {
            // Looked at once more, just before its file goes: the user can have protected it, started to play it or
            // downloaded it again while this was running
            val now = episodeDao.getEpisodeById(ep.id) ?: continue
            if (now.id in queueSnapshotDao.getWaitingEpisodeIds()) continue
            if (now.isProtected || now.id == PlaybackStateHolder.currentlyPlayingEpisodeId || now.downloadState != DownloadStateEnum.DOWNLOADED ||
                now.localFilePath != ep.localFilePath || now.isManualDownload != ep.isManualDownload || now.replayPending != ep.replayPending) continue
            withContext(NonCancellable) {   // the file and its state change together
                ep.localFilePath?.let { File(it).delete() }
                episodeDao.markDownloadDeleted(ep.id)
            }
            deleted++
        }
        if (deleted > 0) AppLog.i(TAG, "cleanUp feed=${feed.id} '${feed.title}' deleted $deleted download(s)")
        return deleted
    }

    /**
     * Claims an episode for one download ([EpisodeDao.claimDownload]). [DownloadRunner] then downloads it, a manual one right away
     * and an automatic one when it is its turn. Safe to call more than once.
     *
     * Returns true when the download was skipped because it has to wait for Wi-Fi.
     */
    private suspend fun enqueue(episodeId: Long, mobileAllowed: Boolean, isManual: Boolean): Boolean {
        val episode = episodeDao.getEpisodeById(episodeId) ?: run {
            AppLog.w(TAG, "enqueue[$episodeId] — episode not found in DB, skipping")
            return false
        }

        val feed = feedDao.getFeedById(episode.feedId)
        if (feed?.isVirtualFeed == true) {
            AppLog.w(TAG, "enqueue[$episodeId] — belongs to a folder feed, skipping")
            if (isManual) DownloadErrors.message.value =
                "\"${episode.title}\" is a file in a folder on this device, so there is nothing to download"
            return false
        }

        // Already on its way or on the device. Checked here so that nothing below runs for it, and again by the claim.
        val fileIsGone = episode.downloadState == DownloadStateEnum.DOWNLOADED &&
            episode.localFilePath?.let { File(it).exists() } != true
        val isClaimable = episode.downloadState !in NOT_CLAIMABLE || (isManual && episode.isQueuedForStreaming)
        if (!isClaimable && !fileIsGone) return skipDuplicate(episode, isManual, mobileAllowed)

        val url = episode.url.trim()
        if (!NetworkPolicy.isHttpUrl(url)) {
            finishedDownloads.fail(episode, FailureReasons.BAD_ADDRESS, isManual)
            return false
        }

        // Enforce Wi-Fi-only constraint. Skip entirely (do NOT enqueue) when:
        //   - Wi-Fi-only is on (per-feed override → global) AND
        //   - not currently on an unmetered network AND
        //   - caller has not explicitly approved mobile download.
        // This prevents episodes from silently stuck in DOWNLOADING state with no progress.
        val wifiOnly = isWifiOnly(feed)
        val unmetered = isUnmetered()
        AppLog.d(TAG, "enqueue[$episodeId] '${episode.title}' — wifiOnly=$wifiOnly unmetered=$unmetered mobileAllowed=$mobileAllowed")
        if (wifiOnly && !unmetered && !mobileAllowed) {
            AppLog.i(TAG, "enqueue[$episodeId] SKIPPED — Wi-Fi-only policy active and not on an unmetered network")
            return true
        }

        if (fileIsGone) episodeDao.updateDownloadState(episodeId, DownloadStateEnum.NOT_DOWNLOADED, null)
        if (isManual) episodeDao.forgetDownloadError(episodeId)
        runner.startsAgain(episodeId)
        if (episodeDao.claimDownload(episodeId, isManual, mobileAllowed) == 0) return skipDuplicate(episode, isManual, mobileAllowed)
        return false
    }

    private suspend fun skipDuplicate(episode: EpisodeEntity, isManual: Boolean, mobileAllowed: Boolean): Boolean {
        AppLog.d(TAG, "enqueue[${episode.id}] '${episode.title}' — already downloading or downloaded, skipping")
        if (isManual) {
            episodeDao.markManualDownload(episode.id, mobileAllowed)
            runner.startsAgain(episode.id)
        }
        return false
    }

    /** The runner looks at the line again, and Android runs the app for as long as something is in it. */
    private suspend fun lineChanged() {
        runner.wake()
        keeper.update()
    }

    override suspend fun enqueueDownload(episodeId: Long, mobileAllowed: Boolean): Unit = withContext(Dispatchers.IO) {
        enqueue(episodeId, mobileAllowed, isManual = true)
        lineChanged()
    }

    override suspend fun cancelDownload(episodeId: Long): Unit = withContext(Dispatchers.IO + NonCancellable) {
        episodeDao.markDownloadCancelled(episodeId)   // does nothing when the file is already complete
        if (episodeDao.getEpisodeById(episodeId)?.isDownloadCancelled == true) runner.forget(listOf(episodeId))
        keeper.update()
    }

    override suspend fun cancelAllDownloads(): Unit = withContext(Dispatchers.IO + NonCancellable) {
        val all = episodeDao.getClaims().map { it.id }
        all.forEach { episodeDao.markDownloadCancelled(it) }
        runner.forget(all.filter { episodeDao.getEpisodeById(it)?.isDownloadCancelled == true })
        keeper.update()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun getActiveDownloads(): Flow<List<ActiveDownload>> = episodeDao.getActiveDownloads()
        .transformLatest { episodes ->
            while (true) {
                val progress = runner.progressOf(episodes)
                emit(episodes.map { ActiveDownload(it, progress.getValue(it.id)) }.sortedBy { it.progress.stage.isWaiting })
                if (episodes.isEmpty()) break
                // While everything waits, only the network or the runner can change something. Asking every second would
                // read the settings of every feed again and again.
                if (progress.values.any { !it.stage.isWaiting }) delay(PROGRESS_INTERVAL_MS)
                else withTimeoutOrNull(WAITING_INTERVAL_MS) { merge(networks.changes, runner.status.drop(1).map { }).first() }
            }
        }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    override fun getFailedDownloads(): Flow<List<EpisodeEntity>> = episodeDao.getFailedDownloads()

    override suspend fun dismissFailedDownload(episodeId: Long) = episodeDao.dismissFailedDownload(episodeId)
    override suspend fun showFailedDownloadAgain(episodeId: Long, error: String?) = episodeDao.showFailedDownloadAgain(episodeId, error)

    override suspend fun continueDownloads(): Unit = withContext(Dispatchers.IO) {
        // Each on its own: trouble with one must not keep the downloads from going on
        logErrors(TAG, "Taking over the downloads of an earlier version") { systemDownloads.takeOver() }
        logErrors(TAG, "Tidying the unfinished downloads") { runner.tidy() }
        lineChanged()
    }

    override suspend fun cancelFeedDownloads(feedId: Long) = withContext(Dispatchers.IO) {
        // A run of autoDownload that began before the setting changed ends first, or it would start new ones after this
        feedDownloadLocks.getOrPut(feedId) { Mutex() }.withLock { cancelAutomaticDownloads(feedId) }
    }

    private suspend fun cancelAutomaticDownloads(feedId: Long) {
        val inFlight = episodeDao.getDownloadingEpisodesForFeed(feedId).filterNot { it.isManualDownload }.map { it.id }
        val released = inFlight.filter { episodeDao.releaseDownload(it) > 0 }
        runner.forget(released)
        keeper.update()
        AppLog.d(TAG, "cancelFeedDownloads feed=$feedId — cancelled ${released.size} downloads")
    }

    /**
     * Delete podcast storage folders that no longer correspond to any feed. Hidden feeds count as feeds, and files the
     * user kept when unsubscribing stay ([PodcastFolders]).
     *
     * 24-hour safety buffer: prevents a race where a feed was just subscribed and its folder is created by
     * enqueueDownload before the feed row is committed.
     */
    private suspend fun scrubOrphanedPodcastFolders() {
        if (RestoreUndo(context).isPossible) return   // undoing the restore needs the files of the replaced podcasts
        val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
        val dayAgo = System.currentTimeMillis() - 24L * 3600L * 1000L
        val downloads = episodeDao.getDownloadedPaths().map { File(it) }
        PodcastFolders.deleteOrphans(File(baseDir, "podcasts"), feedDao.getAllFeedIds().toSet(), downloads, dayAgo)
            .forEach { AppLog.i(TAG, "scrubOrphanedFolders: deleted orphan '${it.name}'") }
        scrubOrphanedFiles(File(baseDir, "podcasts"), dayAgo)
    }

    /** Deletes audio files that no episode refers to, in the folders that stay. See [PodcastFolders.deleteOrphanFiles]. */
    private suspend fun scrubOrphanedFiles(podcastsDir: File, changedBefore: Long) {
        val oldFiles = PodcastFolders.findOldFiles(podcastsDir, changedBefore)
        if (oldFiles.isEmpty()) return
        val protected = episodeDao.getProtectedTitles()
        val use = FilesInUse(
            downloads = episodeDao.getDownloadedPaths().map { File(it) },
            busyEpisodeIds = protected.map { it.id }.toSet() + episodeDao.getActiveDownloads().first().map { it.id },
            protectedTitles = protected.map { it.title },
            folderFeedIds = feedDao.getFolderFeedIds().toSet()
        )
        val deleted = PodcastFolders.deleteOrphanFiles(oldFiles, use)
        if (deleted.isNotEmpty()) AppLog.i(TAG, "Deleted ${deleted.size} files without an episode")
    }

    override fun getDownloadedSummaries(): Flow<List<EpisodeSummary>> = episodeDao.getDownloadedSummaries()

    override fun getDownloadSizes(): Flow<Map<Long, Long>> =
        episodeDao.getDownloadSizes().map { sizes -> sizes.associate { it.id to it.bytes } }.distinctUntilChanged()

    /**
     * Delete a downloaded file and mark its episode as DELETED.
     * isProtected is an absolute veto — refuses with failure result (CLAUDE.md rule #4).
     */
    override suspend fun deleteDownload(episodeId: Long): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val episode = episodeDao.getEpisodeById(episodeId)
                ?: throw NoSuchElementException("Episode $episodeId not found")
            require(!episode.isProtected) {
                "Cannot delete download for protected episode $episodeId"
            }
            require(!isInFolderFeed(episode)) { "Episode $episodeId is the user's own file in a folder feed" }
            episode.localFilePath?.let { path ->
                val file = File(path)
                if (file.exists()) file.delete()
            }
            episodeDao.markDownloadDeleted(episodeId)
        }
    }

    private suspend fun isInFolderFeed(episode: EpisodeEntity): Boolean =
        feedDao.getFeedById(episode.feedId)?.isVirtualFeed == true

    /**
     * Apply auto-download rules for a feed after a feed refresh.
     *
     * CRITICAL ordering (rule #8): cleanup ALWAYS runs before new downloads.
     *   Step A — age cleanup: delete episodes older than global threshold (isProtected veto applies)
     *   Step B — retention count cleanup: keep only newest N (isProtected veto applies)
     *   Step C — enqueue new downloads
     *
     * Effective downloadCount = per-feed override ?? global GLOBAL_DOWNLOAD_COUNT.
     * Effective keepCount = per-feed override ?? global GLOBAL_MAX_KEEP (0 = unlimited).
     * isProtected episodes are NEVER deleted (rule #4, enforced by DAO query).
     */
    override suspend fun autoDownloadNewEpisodes(
        feedId: Long, isManualRefresh: Boolean, mobileAllowed: Boolean, isAfterDownload: Boolean
    ) = withContext(Dispatchers.IO) {
        autoDownload(feedId, isManualRefresh, mobileAllowed, isAfterDownload)
        lineChanged()
    }

    private suspend fun autoDownload(feedId: Long, isManualRefresh: Boolean, mobileAllowed: Boolean, isAfterDownload: Boolean) {
        feedDownloadLocks.getOrPut(feedId) { Mutex() }.withLock {
        val feed = feedDao.getFeedById(feedId) ?: run {
            AppLog.w(TAG, "autoDownload feed=$feedId — feed not found, skipping")
            return
        }

        if (feed.isVirtualFeed) return

        resetMissingFiles(feedId)
        // Keeps the reason, so the same failure is not reported again
        if (!isAfterDownload) episodeDao.getFailedDownloadsOfFeed(feedId).filter { FailureReasons.isTemporary(it.downloadError) }.forEach {
            when {
                !it.isManualDownload -> episodeDao.changeDownloadState(it.id, DownloadStateEnum.FAILED, DownloadStateEnum.NOT_DOWNLOADED)
                // The user asked for this one, whatever the settings of the feed are
                !checkMobileDownloadBlocked(feedId) -> if (episodeDao.retryFailedDownload(it.id, MAX_RETRIES_FOR_USER) == 0) {
                    AppLog.d(TAG, "episode=${it.id} failed at ${it.downloadRetries} updates in a row and is left alone")
                }
            }
        }

        if (feed.isUpdateStopped) return   // what the user downloads there themselves goes on

        val settings = settingsOf(feed)
        val effectiveStrategy = settings.downloadStrategy
        val keepCount = settings.keepLimit
        val downloadCount = settings.downloadCount
        // downloadCount is always the per-cycle cap — respected for both background and manual
        // refresh. The user set this value for bandwidth/storage reasons; a manual tap should
        // not override it by silently downloading up to keepCount instead.
        // keepCount is the storage ceiling, enforced independently by Step B cleanup.
        // isManualRefresh is kept in the log for debugging but no longer affects download cap.
        val downloadLimit = downloadCount
        val ageCutoff = settings.ageCutoffMs(System.currentTimeMillis())
        val newestWindow = when (effectiveStrategy) {
            DownloadStrategy.GLOBAL, DownloadStrategy.DOWNLOAD_NEWEST ->
                episodeDao.getNewestEpisodesForWindow(feedId, AutoDownloadPolicy.newestWindowSize(downloadCount, keepCount))
            else -> emptyList()
        }
        // Before the places are counted: what is given up makes room for what is wanted now
        if (effectiveStrategy == DownloadStrategy.GLOBAL || effectiveStrategy == DownloadStrategy.DOWNLOAD_NEWEST) {
            releaseUnwanted(feedId, AutoDownloadPolicy.wantedIds(newestWindow, ageCutoff))
        }
        val inFlightCheck = episodeDao.countInFlightDownloads(feedId)
        val slots = (downloadLimit - inFlightCheck).coerceAtLeast(0)
        AppLog.d(TAG, "autoDownload feed=$feedId '${feed.title}' strategy=$effectiveStrategy manual=$isManualRefresh " +
            "keepCount=$keepCount downloadCount=$downloadCount downloadLimit=$downloadLimit inFlight=$inFlightCheck slots=$slots")
        // Steps A and B — age and keep-limit cleanup, always before new downloads (rule #8)
        cleanUpFeed(feed)

        var waitsForWifi = false
        when (effectiveStrategy) {
            DownloadStrategy.GLOBAL,
            DownloadStrategy.DOWNLOAD_NEWEST -> {
                // Step C — auto window: the newest downloadCount episodes, with or without a keep limit.
                // CRITICAL: the window is sized by downloadCount, not keepCount (v1.0.17), and is a fixed
                // target, not a number per run. DownloadRunner calls this again after every
                // download, so anything else would work through the whole back catalogue.
                // DELETED episodes never appear in the window (excluded by the DAO query) —
                // deleting an episode causes the next older episode to slide in automatically.
                val toDownload = AutoDownloadPolicy.selectNewest(newestWindow, ageCutoff, slots)
                waitsForWifi = toDownload.map { ep -> enqueue(ep.id, mobileAllowed, isManual = false) }.any { it }
            }

            DownloadStrategy.DOWNLOAD_IN_ORDER -> {
                // Step C — no cleanup for this strategy, so stop once downloadCount unplayed episodes are ready
                val inOrderSlots = AutoDownloadPolicy.inOrderSlots(
                    downloadCount         = downloadCount,
                    inFlight              = inFlightCheck,
                    unplayedAutoDownloads = episodeDao.countUnplayedAutoDownloads(feedId)
                )
                waitsForWifi = episodeDao.getNotDownloadedOldest(feedId, inOrderSlots)
                    .map { ep -> enqueue(ep.id, mobileAllowed, isManual = false) }.any { it }
            }

            DownloadStrategy.STREAM_NEWEST -> {
                // Window-based streaming management — mirrors DOWNLOAD_NEWEST/GLOBAL logic but
                // marks episodes as QUEUED (streaming placeholder) instead of enqueuing a download.
                //
                // No slot arithmetic: countInFlightDownloads includes these QUEUED placeholders, which
                // caused starvation — slots→0 after the first few refreshes. Instead, manage the window
                // directly: clear stale placeholders, then queue whatever is still NOT_DOWNLOADED.

                if (downloadCount > 0) {
                    // Step B — clear QUEUED placeholders that have fallen out of the window.
                    // A placeholder becomes stale when a newer episode arrives and pushes it beyond
                    // position downloadCount by pubDate. Reset to NOT_DOWNLOADED so it's no longer
                    // counted as in-flight and the slot is freed.
                    val autoWindow = episodeDao.getNewestEpisodesForWindow(feedId, downloadCount)
                    val autoIds    = autoWindow.map { it.id }.toSet()
                    val stale      = episodeDao.getStreamQueuedForFeed(feedId)
                    for (ep in stale) {
                        if (ep.id !in autoIds) {
                            episodeDao.changeDownloadState(ep.id, DownloadStateEnum.QUEUED, DownloadStateEnum.NOT_DOWNLOADED)
                        }
                    }

                    // Step C — mark NOT_DOWNLOADED episodes in the window as QUEUED for streaming.
                    // DELETED episodes are already excluded by getNewestEpisodesForWindow (the DAO
                    // query filters them), so user-deleted episodes don't re-enter the window.
                    val toQueue = autoWindow.filter { it.downloadState == DownloadStateEnum.NOT_DOWNLOADED }
                    toQueue.forEach { ep ->
                        episodeDao.changeDownloadState(ep.id, DownloadStateEnum.NOT_DOWNLOADED, DownloadStateEnum.QUEUED)
                    }
                }
            }

            DownloadStrategy.MANUAL -> Unit  // never auto-download
        }
        // Scheduled updates just wait for Wi-Fi. After a refresh the user started, say why nothing downloads.
        if (waitsForWifi && isManualRefresh) MobileDataPrompts.downloadsWaiting.value = true
        } // end feedDownloadLocks.withLock
    }

    /**
     * Automatic downloads of a feed that still wait and are no longer wanted, see [AutoDownloadPolicy.wantedIds]. One that runs
     * finishes: most of its data may be there already.
     */
    private suspend fun releaseUnwanted(feedId: Long, wantedIds: Set<Long>) {
        val unwanted = episodeDao.getDownloadingEpisodesForFeed(feedId)
            .filter { !it.isManualDownload && it.id !in wantedIds && !runner.isRunning(it.id) }
        val released = unwanted.map { it.id }.filter { episodeDao.releaseAutomaticDownload(it) > 0 }
        if (released.isEmpty()) return
        runner.forget(released)
        AppLog.i(TAG, "feed=$feedId: ${released.size} waiting download(s) are no longer among the newest and were given up")
    }

    override suspend fun previewGlobalRetentionCleanup(): CleanupPreview = withContext(Dispatchers.IO) {
        val countPerFeed = feedDao.getAllFeedsList().map { selectDownloadsToDelete(it).size }
        CleanupPreview(downloads = countPerFeed.sum(), feeds = countPerFeed.count { it > 0 })
    }

    /**
     * Runs age and keep-limit cleanup across every feed, with the same rules as a feed refresh
     * ([CleanupPolicy]): each feed's strategy and own limits are respected, and protected episodes are
     * never deleted (rule #4). No new downloads are enqueued.
     */
    override suspend fun runGlobalRetentionCleanup(): Int = withContext(Dispatchers.IO) {
        var totalDeleted = 0
        for (feed in feedDao.getAllFeedsList()) {
            totalDeleted += feedDownloadLocks.getOrPut(feed.id) { Mutex() }.withLock { cleanUpFeed(feed) }
        }

        // Scavenge orphaned podcast folders (feeds deleted and re-added get new feedIds,
        // leaving old podcasts/{oldFeedId}/ directories on disk with no DB reference).
        scrubOrphanedPodcastFolders()
        runner.tidy()

        totalDeleted
    }
}
