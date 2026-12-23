package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.network.LastHost
import com.wittrplayer.app.data.network.USER_AGENT
import android.app.DownloadManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import com.wittrplayer.app.data.local.dao.EpisodeDao
import com.wittrplayer.app.data.backup.RestoreUndo
import com.wittrplayer.app.data.local.dao.FeedDao
import com.wittrplayer.app.data.local.dao.MAX_SQL_LIST
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.EpisodeSummary
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.isDownloadCancelled
import com.wittrplayer.app.data.local.entity.isOnItsWay
import com.wittrplayer.app.data.local.entity.isQueuedForStreaming
import com.wittrplayer.app.data.network.Connection
import com.wittrplayer.app.data.network.NetworkPolicy
import com.wittrplayer.app.data.network.SNIFF_BYTES
import com.wittrplayer.app.data.network.awaitFinalUrl
import com.wittrplayer.app.data.network.currentConnection
import com.wittrplayer.app.data.settings.FeedSettings
import com.wittrplayer.app.service.AppLog
import com.wittrplayer.app.service.DownloadErrors
import com.wittrplayer.app.service.FailureReasons
import com.wittrplayer.app.service.MobileDataPrompts
import com.wittrplayer.app.service.PlaybackStateHolder
import android.os.StatFs
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject

private const val TAG = "WP.Download"

/** Minimum free storage required before starting a download (50 MB). */
private const val MIN_FREE_BYTES_FOR_DOWNLOAD = 50L * 1024L * 1024L
private const val PROGRESS_INTERVAL_MS = 1_000L
private const val WATCH_INTERVAL_MS = 5_000L
/** Two minutes without a new byte, in checks of [WATCH_INTERVAL_MS]. By then Android has tried again twice. */
private const val STALLED_AFTER_CHECKS = 24
/** A quarter of a minute, when another download could use the place. */
private const val GIVES_WAY_AFTER_CHECKS = 3
/** How often a download may give way before it counts as failed. */
private const val MAX_TURNS = 3
/**
 * How many automatic downloads the app gives to DownloadManager at a time. Android downloads about a dozen files of one
 * app at once, so this leaves room for those that the user starts.
 */
private const val AUTOMATIC_PLACES = 5

/** The states in which [EpisodeDao.claimDownload] refuses a new download. */
private val NOT_CLAIMABLE = setOf(DownloadStateEnum.DOWNLOADING, DownloadStateEnum.QUEUED, DownloadStateEnum.DOWNLOADED)

/** Every function that uses files or DownloadManager moves to a background thread itself. */
class DownloadRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val episodeDao: EpisodeDao,
    private val feedDao: FeedDao,
    private val downloadManager: DownloadManager,
    private val dataStore: DataStore<Preferences>,
    private val okHttpClient: okhttp3.OkHttpClient,
    private val finishedDownloads: FinishedDownloads
) : DownloadRepository {

    // Per-feed mutex — prevents concurrent autoDownloadNewEpisodes calls for the same feed
    // from double-enqueuing episodes. ConcurrentHashMap is thread-safe for getOrPut.
    private val feedDownloadLocks = ConcurrentHashMap<Long, Mutex>()

    /** Episodes whose download is being started right now, true for manual ones. Guarded by [claimLock]. */
    private val starting = mutableMapOf<Long, Boolean>()

    /** How often a download gave way to others, by episode. Those that did wait behind those that did not. */
    private val turnsTaken = ConcurrentHashMap<Long, Int>()

    /** Episodes for which mobile data was allowed just now. */
    private val mobileApproved: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    /** Only held briefly. */
    private val claimLock = Mutex()

    /** How long each request of the check before a download may take. Shorter in tests. */
    internal var checkTimeoutMs = 10_000L
    internal var watchIntervalMs = WATCH_INTERVAL_MS

    /** Has its own dispatcher: the shared one runs five requests to a server at a time, and slow ones hold up the rest. */
    private val checkClient by lazy {
        okHttpClient.newBuilder().dispatcher(okhttp3.Dispatcher().apply { maxRequestsPerHost = maxRequests }).build()
    }

    /** @param problem why the episode cannot be downloaded from here, or null */
    private class ResolvedUrl(val url: String, val problem: String? = null)

    /**
     * Follow HTTP redirects via OkHttp and return the final resolved URL.
     *
     * Android's DownloadManager caps at 5 redirects. Many podcast feeds chain through
     * multiple tracking proxies (podtrac, podsights, chartable, etc.) — a single episode
     * URL can easily chain 5+ hops before reaching the actual MP3. Passing the raw RSS
     * URL to DownloadManager causes ERROR_TOO_MANY_REDIRECTS while ExoPlayer (no cap)
     * can stream the same URL without issue.
     *
     * Strategy:
     *   1. Try HEAD — fast, no data transfer. Some tracking proxies block HEAD (403/405).
     *   2. If HEAD returns 4xx/5xx or claims to be a web page, fall back to GET for the first few
     *      bytes — nearly zero data transferred, but tracking proxies that block HEAD allow GET. The
     *      final URL is read from response.request.url after OkHttp has followed all redirects.
     *      An episode that the server refuses, or that turns out to be a web page, is a problem: DownloadManager would
     *      try again for a quarter of an hour, or store the page as if it were the episode.
     *   3. A server that cannot be reached or does not answer is a problem too. Only without any connection does the
     *      original URL go to DownloadManager, which waits until there is one.
     *
     * Each of the two requests gets [checkTimeoutMs] for the whole chain.
     */
    private suspend fun resolveRedirects(url: String): ResolvedUrl {
        val host = LastHost()
        val client = checkClient.newBuilder().callTimeout(checkTimeoutMs, TimeUnit.MILLISECONDS).eventListener(host).build()
        val request = try {
            okhttp3.Request.Builder().url(url).addHeader("User-Agent", USER_AGENT)
        } catch (e: IllegalArgumentException) {
            AppLog.w(TAG, "resolveRedirects: not a valid address", e)
            return ResolvedUrl(url)
        }

        // 1. Try HEAD first
        try {
            val end = client.newCall(request.head().build()).awaitFinalUrl()
            if (end.status in 200..399 && !end.isWebPage) {
                return ResolvedUrl(end.url)
            }
            AppLog.d(TAG, "resolveRedirects: HEAD returned ${end.status}, web page=${end.isWebPage}, falling back to GET range")
        } catch (e: IOException) {
            AppLog.d(TAG, "resolveRedirects: HEAD failed (${e.javaClass.simpleName}), falling back to GET range")
        }

        // 2. Fallback: GET with Range header, which minimises transfer
        //    Most tracking proxies (podtrac, podsights, chartable, etc.) allow GET.
        return try {
            val end = client.newCall(request.get().addHeader("Range", "bytes=0-${SNIFF_BYTES - 1}").build()).awaitFinalUrl()
            val problem = when {
                FailureReasons.isRefusal(end.status) -> FailureReasons.forHttpStatus(end.status)
                end.status in 200..299 && end.isWebPage -> FailureReasons.WEB_PAGE
                else -> null   // DownloadManager may still succeed, and otherwise it reports the status
            }
            ResolvedUrl(end.url, problem)
        } catch (e: IOException) {
            AppLog.w(TAG, "resolveRedirects: both HEAD and GET failed", e)
            ResolvedUrl(url, FailureReasons.forNoAnswer(e, host.name, host.isUnknown).takeIf { context.currentConnection() != Connection.NONE })
        }
    }

    /** True when the active network uses Wi-Fi or Ethernet, metered or not. */
    private fun isOnWifi(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
               caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    /** What "Wi-Fi only" means for downloads (§7.7). False on mobile data, a metered hotspot, or no network. */
    private fun isUnmetered(): Boolean = context.currentConnection() == Connection.UNMETERED

    /** "Download on Wi-Fi only": the feed's own setting first, then the global one. */
    private suspend fun isWifiOnly(feed: FeedEntity?): Boolean =
        settingsOf(feed).downloadOnWifiOnly

    override suspend fun checkMobileDownloadBlocked(feedId: Long): Boolean =
        !isUnmetered() && feedDao.getFeedById(feedId).let { it?.isVirtualFeed != true && isWifiOnly(it) }

    private suspend fun settingsOf(feed: FeedEntity?) = FeedSettings(feed, dataStore.data.first())

    /**
     * Brings the episodes in flight in line with Android's DownloadManager. A finished download is marked DOWNLOADED
     * ([FinishedDownloads]); one that failed, stalled or is no longer tracked is reset, so it can start again.
     *
     * Episodes get stuck in DOWNLOADING when:
     *   - The app was killed while a download was running (DownloadCompleteReceiver never fired)
     *   - The user cleared the DownloadManager's history externally
     *   - A previous app build failed to handle the completion broadcast
     *
     * Ghost rows block future downloads by consuming all available slots in countInFlightDownloads.
     * This reconciliation runs before the slot calculation in autoDownloadNewEpisodes.
     */
    private suspend fun reconcileStalledDownloads(feedId: Long) {
        val downloading = episodeDao.getDownloadingEpisodesForFeed(feedId)
        if (downloading.isEmpty()) return
        val now = System.currentTimeMillis()
        // A network this feed may use. On metered Wi-Fi a Wi-Fi-only download is right to wait.
        val onWifi = isUnmetered() || (isOnWifi() && !isWifiOnly(feedDao.getFeedById(feedId)))
        for (episode in downloading) {
            // Must come first: remove() below deletes the file too.
            if (finishedDownloads.record(episode)) continue
            val dmId = episode.downloadId ?: continue   // excluded by the query
            val cursor = downloadManager.query(DownloadManager.Query().setFilterById(dmId))
            var failure: Int? = null
            val stalled = cursor.use { c ->
                if (!c.moveToFirst()) return@use true   // not in DM at all → ghost
                val status       = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val reason       = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                val bytesDown    = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                val lastModified = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_LAST_MODIFIED_TIMESTAMP))
                val ageMs        = now - lastModified

                when (status) {
                    DownloadManager.STATUS_RUNNING -> false   // actively downloading — keep
                    DownloadManager.STATUS_SUCCESSFUL -> true // recorded above, unless its file is gone
                    DownloadManager.STATUS_FAILED  -> {       // terminal — receiver missed it
                        failure = reason
                        true
                    }
                    DownloadManager.STATUS_PENDING -> {
                        // PENDING with no bytes for > 15 min = DownloadManager has forgotten it
                        // or is permanently throttled. Cancel and retry fresh next refresh.
                        val stale = bytesDown == 0L && ageMs > 15 * 60_000L
                        if (stale) AppLog.w(TAG, "reconcile: episode=${episode.id} dmId=$dmId PENDING ${ageMs/1000}s with 0 bytes — stale")
                        stale
                    }
                    DownloadManager.STATUS_PAUSED  -> {
                        // PAUSED_WAITING_FOR_NETWORK while on Wi-Fi = network flag mismatch or stale
                        // PAUSED_WAITING_TO_RETRY is up to watchDownloads
                        val networkStall = onWifi && (reason == DownloadManager.PAUSED_WAITING_FOR_NETWORK ||
                                                       reason == DownloadManager.PAUSED_QUEUED_FOR_WIFI)
                        // Also catch generic PENDING-like stall: 0 bytes, > 15 min old
                        val ageStall     = bytesDown == 0L && ageMs > 15 * 60_000L
                        if (networkStall || ageStall)
                            AppLog.w(TAG, "reconcile: episode=${episode.id} dmId=$dmId PAUSED reason=$reason age=${ageMs/1000}s bytes=$bytesDown onWifi=$onWifi — stale")
                        networkStall || ageStall
                    }
                    else -> true  // unknown status — reset to be safe
                }
            }
            val failureCode = failure
            if (failureCode != null) {
                downloadManager.remove(dmId)
                finishedDownloads.fail(episode, FailureReasons.forDownload(failureCode))
            } else if (stalled) {
                AppLog.w(TAG, "reconcile: episode=${episode.id} '${episode.title}' dmId=$dmId stalled — cancelling DM entry")
                downloadManager.remove(dmId)
                if (episode.isManualDownload) {   // nothing would start it again, so the user has to know
                    finishedDownloads.fail(episode, FailureReasons.CONNECTION_LOST)
                    continue
                }
                episodeDao.updateDownloadState(episode.id, DownloadStateEnum.NOT_DOWNLOADED, null)
            }
        }

        // Reconcile DOWNLOADED episodes whose local file no longer exists.
        // Happens when the user clears app storage externally (Android Settings, file manager).
        // Reset these to NOT_DOWNLOADED so they can be re-downloaded automatically.
        // Protected episodes are skipped — getAllDownloadedNonProtected excludes isProtected=1.
        val downloaded = episodeDao.getAllDownloadedNonProtected(feedId)
        var missingCount = 0
        for (ep in downloaded) {
            val path = ep.localFilePath ?: run {
                // DOWNLOADED but no path — data inconsistency; reset so it can be re-fetched
                AppLog.w(TAG, "reconcile: episode=${ep.id} '${ep.title}' — DOWNLOADED with null localFilePath, resetting")
                episodeDao.updateDownloadState(ep.id, DownloadStateEnum.NOT_DOWNLOADED, null)
                missingCount++
                continue
            }
            if (!File(path).exists()) {
                AppLog.w(TAG, "reconcile: episode=${ep.id} '${ep.title}' — file is missing, resetting to NOT_DOWNLOADED")
                episodeDao.updateDownloadState(ep.id, DownloadStateEnum.NOT_DOWNLOADED, null)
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
     * backlog downloads are evicted (v1.0.11). A MANUAL feed that opts in to cleanup has no such target,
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
            else -> episodeDao.getNewestEpisodesForWindow(feed.id, keepCount)
        }
        return CleanupPolicy.selectForDeletion(
            feed        = feed,
            downloaded  = downloaded,
            keepIds     = keepWindow?.map { it.id }?.toSet(),
            ageCutoffMs = settings.ageCutoffMs(System.currentTimeMillis()),
            playingId   = PlaybackStateHolder.currentlyPlayingEpisodeId
        )
    }

    /**
     * Delete the files that cleanup selects for [feed] and mark the episodes DELETED (the rows are kept).
     * Returns the number of downloads deleted. Callers must hold the feed's lock.
     */
    private suspend fun cleanUpFeed(feed: FeedEntity): Int {
        if (feed.isVirtualFeed) return 0
        finishedDownloads.recordAll(feed.id)
        val toDelete = selectDownloadsToDelete(feed)
        for (ep in toDelete) {
            withContext(NonCancellable) {   // the file and its state change together
                ep.localFilePath?.let { File(it).delete() }
                episodeDao.markDownloadDeleted(ep.id)
            }
        }
        if (toDelete.isNotEmpty()) AppLog.i(TAG, "cleanUp feed=${feed.id} '${feed.title}' deleted ${toDelete.size} download(s)")
        return toDelete.size
    }

    /**
     * Claims an episode for one download ([EpisodeDao.claimDownload]). [startWaiting] then hands it to Android's
     * [DownloadManager], a manual one right away and an automatic one when it is its turn. Safe to call more than once.
     *
     * The download runs entirely in the Android system process — no foreground service,
     * no WorkManager worker, no risk of ANR or app responsiveness impact. The system
     * shows its own download notification and handles retries, redirects, and resume.
     *
     * The returned system download ID is stored in [EpisodeEntity.downloadId] so we can
     * cancel or query the download later, and so [DownloadCompleteReceiver] can match
     * the completion broadcast back to the episode.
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
        if (!isClaimable && !fileIsGone) return skipDuplicate(episode, isManual)

        val url = episode.url.trim()
        if (!NetworkPolicy.isHttpUrl(url)) {
            finishedDownloads.fail(episode, "its address is not a web link (http or https)", isManual)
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
        if (mobileAllowed) mobileApproved += episodeId
        turnsTaken -= episodeId
        if (episodeDao.claimDownload(episodeId, isManual) == 0) return skipDuplicate(episode, isManual)
        return false
    }

    private suspend fun skipDuplicate(episode: EpisodeEntity, isManual: Boolean): Boolean {
        AppLog.d(TAG, "enqueue[${episode.id}] '${episode.title}' — already downloading or downloaded, skipping")
        if (isManual) episodeDao.markManualDownload(episode.id)
        return false
    }

    /**
     * Starts claimed downloads until every place is taken or none waits. Android downloads a limited number of files at
     * once, and one that hangs keeps its place there, so the app hands over few automatic downloads at a time. Those that
     * the user asked for do not wait.
     *
     * Any number of callers may run this at once. When one is cancelled, its download goes back to waiting. The next call
     * takes it up: [watchDownloads] makes one every few seconds, and DownloadLineWorker keeps the app alive for it.
     */
    override suspend fun startWaiting(): Unit = withContext(Dispatchers.IO) {
        coroutineScope {
            repeat(AUTOMATIC_PLACES) {
                launch { while (true) startClaimed(takeNext() ?: break) }
            }
        }
    }

    private suspend fun takeNext(): EpisodeEntity? = claimLock.withLock {
        val waiting = episodeDao.getClaimedEpisodes().filter { it.id !in starting }
        val next = waiting.minWithOrNull(compareBy({ !it.isManualDownload }, { turnsTaken[it.id] ?: 0 }, { it.id })) ?: return null
        val waitsItsTurn = !next.isManualDownload || turnsTaken[next.id] != null
        if (waitsItsTurn && placesTaken() >= AUTOMATIC_PLACES) return null
        starting[next.id] = next.isManualDownload
        next
    }

    /** A download that waits for Wi-Fi, a connection or a new attempt takes no place in the system. */
    private suspend fun placesTaken(): Int {
        val inSystem = queryProgress(episodeDao.getAllDownloadingEpisodes().filterNot { it.isManualDownload }.mapNotNull { it.downloadId })
        return starting.values.count { isManual -> !isManual } +
            inSystem.values.count { it.stage == DownloadProgress.Stage.RUNNING || it.stage == DownloadProgress.Stage.WAITING }
    }

    private suspend fun startClaimed(episode: EpisodeEntity) {
        try {
            val unmeteredOnly = isWifiOnly(feedDao.getFeedById(episode.feedId)) && episode.id !in mobileApproved
            start(episode, unmeteredOnly)
        } catch (e: CancellationException) {
            throw e   // the claim stays
        } catch (e: Exception) {
            AppLog.e(TAG, "Starting the download of episode ${episode.id} failed", e)
            episodeDao.releaseDownload(episode.id)
        } finally {
            withContext(NonCancellable) { claimLock.withLock { starting -= episode.id } }
        }
    }

    override fun hasWaitingDownloads(): Flow<Boolean> = episodeDao.hasClaimedEpisodes().distinctUntilChanged()

    /**
     * Links a claimed [episode] to a system download that already exists for it, so there is never a second one.
     * The episode ID is in the address ([withEpisodeId]). The title is compared too, because IDs start again at 1
     * when the user clears the app's data, while the system keeps its list.
     */
    private suspend fun adoptSystemDownload(episode: EpisodeEntity): Boolean {
        val active = DownloadManager.STATUS_PENDING or DownloadManager.STATUS_RUNNING or
            DownloadManager.STATUS_PAUSED or DownloadManager.STATUS_SUCCESSFUL
        val dmId = downloadManager.query(DownloadManager.Query().setFilterByStatus(active))?.use { c ->
            val id = c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)
            val uri = c.getColumnIndexOrThrow(DownloadManager.COLUMN_URI)
            val title = c.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)
            val status = c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
            val finished = mutableListOf<Long>()
            var running: Long? = null
            while (c.moveToNext()) {
                if (Uri.parse(c.getString(uri) ?: "").fragment != episodeFragment(episode.id)) continue
                if (c.getString(title) != episode.title) continue
                if (c.getInt(status) == DownloadManager.STATUS_SUCCESSFUL) finished += c.getLong(id) else running = c.getLong(id)
            }
            // A running download first: it may be writing to the path of one that finished long ago.
            running ?: finished.firstOrNull { finishedDownloads.hasFile(it) }
        } ?: return false
        if (episodeDao.attachDownload(episode.id, dmId) == 0) return false
        AppLog.i(TAG, "episode=${episode.id} '${episode.title}' is already in DownloadManager as dmId=$dmId")
        finishedDownloads.record(episode.copy(downloadId = dmId))
        return true
    }

    private fun episodeFragment(episodeId: Long) = "wittrplayer-episode-$episodeId"

    /** Marks the address with the episode it is for. A fragment is never sent to the server. */
    private fun Uri.withEpisodeId(episodeId: Long): Uri = buildUpon().fragment(episodeFragment(episodeId)).build()

    /** Hands a claimed [episode] to DownloadManager, or marks it FAILED. */
    private suspend fun start(episode: EpisodeEntity, unmeteredOnly: Boolean) {
        val episodeId = episode.id
        val isManual = episode.isManualDownload
        if (adoptSystemDownload(episode)) return

        // Build destination path — fall back to internal storage if external unavailable.
        val ext = episode.url.substringAfterLast('.').substringBefore('?').lowercase()
            .let { if (it.length in 2..4 && it.all { c -> c.isLetter() }) it else "mp3" }
        val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
        val dir = File(baseDir, "podcasts/${episode.feedId}").also { it.mkdirs() }
        val outputFile = File(dir, PodcastFolders.fileName(episode.title, episode.id, ext))

        // When Wi-Fi-only is set and the user has NOT explicitly approved mobile data,
        // constrain DownloadManager to unmetered Wi-Fi. setAllowedOverMetered(false) is its equivalent of
        // WorkManager's NetworkType.UNMETERED.  This means:
        //   - Downloads enqueued on Wi-Fi will PAUSE if Wi-Fi drops and RESUME when it returns.
        //   - They will NOT silently continue over mobile data.
        // When mobileAllowed=true (user approved via dialog), both networks are permitted.
        val networkTypes = if (unmeteredOnly)
            DownloadManager.Request.NETWORK_WIFI
        else
            DownloadManager.Request.NETWORK_WIFI or DownloadManager.Request.NETWORK_MOBILE

        // Pre-flight: check available disk space.
        // DownloadManager fails silently when the disk fills mid-transfer, leaving the episode stuck
        // in DOWNLOADING until the next reconcile. Better to fail fast with a clear state change.
        val availableBytes = try {
            val stat = StatFs(outputFile.parentFile?.absolutePath ?: context.filesDir.absolutePath)
            stat.availableBlocksLong * stat.blockSizeLong
        } catch (e: Exception) {
            Long.MAX_VALUE  // can't determine — proceed and let DownloadManager handle it
        }
        if (availableBytes < MIN_FREE_BYTES_FOR_DOWNLOAD) {
            val availableMb = availableBytes / (1024L * 1024L)
            finishedDownloads.fail(episode, "only $availableMb MB of storage is free", isManual)
            return
        }

        // Resolve redirect chain before handing to DownloadManager.
        // DownloadManager caps at 5 redirects; podcast tracking URLs (podtrac, podsights,
        // chartable, etc.) often chain 5+ hops. OkHttp follows all redirects and returns
        // the final CDN URL, which DownloadManager can then fetch directly.
        val resolved = resolveRedirects(episode.url.trim())
        resolved.problem?.let {
            if (episodeDao.releaseDownload(episodeId) > 0) finishedDownloads.fail(episode, it, isManual)   // unless cancelled meanwhile
            return
        }
        val resolvedUrl = resolved.url

        // NonCancellable: DownloadManager must never hold a download that the database does not know about.
        withContext(NonCancellable) {
            // Building the request and enqueue() can both throw (bad URI, bad MIME type, destination conflict).
            // normalizeScheme: DownloadManager rejects "HTTP://".
            AppLog.i(TAG, "enqueue[$episodeId] → DownloadManager")
            val dmId = try {
                downloadManager.enqueue(
                    DownloadManager.Request(Uri.parse(resolvedUrl).normalizeScheme().withEpisodeId(episodeId))
                        .setTitle(episode.title)
                        .setDescription("WittrPlayer")
                        .setMimeType(episode.mimeType.trim().ifEmpty { "audio/mpeg" })
                        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                        .setDestinationUri(Uri.fromFile(outputFile))
                        .addRequestHeader("User-Agent", USER_AGENT)
                        .setAllowedNetworkTypes(networkTypes)
                        .setAllowedOverMetered(!unmeteredOnly)
                )
            } catch (e: Exception) {
                AppLog.e(TAG, "enqueue[$episodeId] FAILED — DownloadManager refused the request", e)
                finishedDownloads.fail(episode, "Android refused the download", isManual)
                return@withContext
            }
            if (episodeDao.attachDownload(episodeId, dmId) == 0) {
                AppLog.i(TAG, "enqueue[$episodeId] was cancelled while it was starting, removing dmId=$dmId")
                downloadManager.remove(dmId)
                return@withContext
            }
            AppLog.i(TAG, "enqueue[$episodeId] SUCCESS — dmId=$dmId")
        }
    }

    override suspend fun enqueueDownload(episodeId: Long, mobileAllowed: Boolean): Unit = withContext(Dispatchers.IO) {
        enqueue(episodeId, mobileAllowed, isManual = true)
        startWaiting()
    }

    override suspend fun cancelDownload(episodeId: Long) = withContext(Dispatchers.IO) {
        val episode = episodeDao.getEpisodeById(episodeId) ?: return@withContext
        if (!episode.isOnItsWay) return@withContext
        if (finishedDownloads.record(episode)) return@withContext   // too late to cancel: the file is complete
        withContext(NonCancellable) {
            episodeDao.markDownloadCancelled(episodeId)
            // Read again: a download that was only starting may have got its number just now
            val dmId = episodeDao.getEpisodeById(episodeId)?.takeIf { it.isDownloadCancelled }?.downloadId
            if (dmId != null) downloadManager.remove(dmId)
        }
    }

    /** The last one first: Android starts the next download as soon as one goes. */
    override suspend fun cancelAllDownloads() = withContext(Dispatchers.IO) {
        episodeDao.getActiveDownloads().first().asReversed().forEach { cancelDownload(it.id) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun getActiveDownloads(): Flow<List<ActiveDownload>> = episodeDao.getActiveDownloads()
        .transformLatest { episodes ->
            while (true) {
                val progress = queryProgress(episodes.mapNotNull { it.downloadId })
                val beingStarted = claimLock.withLock { starting.keys.toSet() }
                emit(episodes.map {
                    val isWaiting = it.downloadId == null && it.id !in beingStarted
                    val stage = if (isWaiting) DownloadProgress.Stage.WAITING else DownloadProgress.Stage.STARTING
                    ActiveDownload(it, progress[it.downloadId] ?: DownloadProgress(stage))
                })
                if (episodes.isEmpty()) break
                delay(PROGRESS_INTERVAL_MS)
            }
        }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    private fun queryProgress(dmIds: List<Long>): Map<Long, DownloadProgress> = buildMap {
        dmIds.chunked(MAX_SQL_LIST).forEach { ids ->
            downloadManager.query(DownloadManager.Query().setFilterById(*ids.toLongArray()))?.use { c ->
                fun column(name: String) = c.getColumnIndexOrThrow(name)
                while (c.moveToNext()) put(
                    c.getLong(column(DownloadManager.COLUMN_ID)),
                    DownloadProgress.of(
                        c.getInt(column(DownloadManager.COLUMN_STATUS)), c.getInt(column(DownloadManager.COLUMN_REASON)),
                        c.getLong(column(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                        c.getLong(column(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                    )
                )
            }
        }
    }

    override fun getFailedDownloads(): Flow<List<EpisodeEntity>> = episodeDao.getFailedDownloads()

    override suspend fun dismissFailedDownload(episodeId: Long) = episodeDao.dismissFailedDownload(episodeId)

    override suspend fun watchDownloads(): Unit = withContext(Dispatchers.IO) {
        val stalled = StalledDownloads(STALLED_AFTER_CHECKS, GIVES_WAY_AFTER_CHECKS)
        episodeDao.getActiveDownloads().map { it.isNotEmpty() }.distinctUntilChanged().collectLatest { hasDownloads ->
            coroutineScope {
                var ended = emptySet<Long>()
                while (hasDownloads) {
                    ended = withContext(NonCancellable) { checkDownloads(stalled, ended) }
                    launch { startWaiting() }   // a slow server must not hold up the next check
                    delay(watchIntervalMs)
                }
            }
        }
    }

    /**
     * One check of [watchDownloads].
     *
     * @param ended the downloads that Android had no more work for at the last check. The receiver gets the time until
     *              this one to handle them, so only a missed broadcast is handled here.
     * @return the same for this check
     */
    internal suspend fun checkDownloads(stalled: StalledDownloads, ended: Set<Long>): Set<Long> {
        val waiting = episodeDao.getAllDownloadingEpisodes()
        val progress = queryProgress(waiting.mapNotNull { it.downloadId })
        val othersWait = claimLock.withLock { episodeDao.getClaimedEpisodes().any { it.id !in starting } }
        val stuck = stalled.check(progress, othersWait)
        val endedNow = waiting.mapNotNull { it.downloadId }.filter { progress[it].let { p -> p == null || p.stage == DownloadProgress.Stage.FINISHING } }
        for (episode in waiting) {
            val dmId = episode.downloadId ?: continue
            when {
                dmId in stuck.stalled -> giveUp(episode, dmId)
                dmId in stuck.givesWay -> {
                    val turns = turnsTaken.merge(episode.id, 1, Int::plus)!!
                    when {
                        turns >= MAX_TURNS -> giveUp(episode, dmId)
                        episodeDao.detachDownload(episode.id, dmId) > 0 -> {
                            AppLog.i(TAG, "episode=${episode.id} '${episode.title}' gets no data and gives way to another download")
                            downloadManager.remove(dmId)
                        }
                    }
                }
                dmId !in ended || dmId !in endedNow || finishedDownloads.record(episode) -> Unit
                // The user removed it in the system's own list or notification
                progress[dmId] == null -> episodeDao.markDownloadCancelled(episode.id)
                else -> finishedDownloads.fail(episode, failureOf(dmId))
            }
        }
        return endedNow.toSet()
    }

    private suspend fun giveUp(episode: EpisodeEntity, dmId: Long) {
        val host = downloadManager.query(DownloadManager.Query().setFilterById(dmId))?.use { c ->
            if (c.moveToFirst()) c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_URI))?.let { Uri.parse(it).host } else null
        }
        downloadManager.remove(dmId)
        finishedDownloads.fail(episode, FailureReasons.forSilence(host))
    }

    /** Why system download [dmId] ended without a file. */
    private fun failureOf(dmId: Long): String = downloadManager.query(DownloadManager.Query().setFilterById(dmId)).use { c ->
        if (!c.moveToFirst() || c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) != DownloadManager.STATUS_FAILED)
            FailureReasons.FILE_GONE
        else FailureReasons.forDownload(c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)))
    }

    override suspend fun recordFinishedDownloads() = withContext(Dispatchers.IO) {
        // The app may have been killed before it stored what the system took over
        claimLock.withLock { episodeDao.getClaimedEpisodes().filter { it.id !in starting }.forEach { adoptSystemDownload(it) } }
        finishedDownloads.recordAll()
    }

    override suspend fun cancelFeedDownloads(feedId: Long) = withContext(Dispatchers.IO) {
        finishedDownloads.recordAll(feedId)   // keeps files that are already complete
        val inFlight = episodeDao.getDownloadingEpisodesForFeed(feedId).filterNot { it.isManualDownload }
        val dmIds = inFlight.mapNotNull { it.downloadId }.toLongArray()
        if (dmIds.isNotEmpty()) downloadManager.remove(*dmIds)
        for (ep in inFlight) {
            episodeDao.updateDownloadState(ep.id, DownloadStateEnum.NOT_DOWNLOADED, null)
        }
        // Downloads that are still starting. They see that the claim is gone and stop.
        episodeDao.getClaimedEpisodes().filter { it.feedId == feedId && !it.isManualDownload }.forEach { episodeDao.releaseDownload(it.id) }
        AppLog.d(TAG, "cancelFeedDownloads feed=$feedId — cancelled ${inFlight.size} in-flight downloads")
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
        finishedDownloads.recordAll()   // a file that is complete belongs to its episode, also when nobody noticed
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
        startWaiting()
    }

    private suspend fun autoDownload(feedId: Long, isManualRefresh: Boolean, mobileAllowed: Boolean, isAfterDownload: Boolean) {
        feedDownloadLocks.getOrPut(feedId) { Mutex() }.withLock {
        val feed = feedDao.getFeedById(feedId) ?: run {
            AppLog.w(TAG, "autoDownload feed=$feedId — feed not found, skipping")
            return
        }

        if (feed.isVirtualFeed) return

        // Reconcile ghost DOWNLOADING rows before counting in-flight slots.
        // Episodes can get stuck in DOWNLOADING if DownloadCompleteReceiver never fired
        // (e.g. app killed mid-download, DownloadManager row removed externally). Without
        // this, those ghost rows permanently block future auto-downloads by consuming slots.
        reconcileStalledDownloads(feedId)
        // Keeps the reason, so the same failure is not reported again
        if (!isAfterDownload) episodeDao.getFailedDownloadsOfFeed(feedId).filter { FailureReasons.isTemporary(it.downloadError) }.forEach {
            when {
                !it.isManualDownload -> episodeDao.updateDownloadState(it.id, DownloadStateEnum.NOT_DOWNLOADED, null)
                // The user asked for this one, whatever the settings of the feed are
                !checkMobileDownloadBlocked(feedId) -> episodeDao.claimDownload(it.id, isManual = true)
            }
        }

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
                // target, not a number per run. DownloadCompleteReceiver calls this again after every
                // download, so anything else would work through the whole back catalogue.
                // DELETED episodes never appear in the window (excluded by the DAO query) —
                // deleting an episode causes the next older episode to slide in automatically.
                val windowSize = AutoDownloadPolicy.newestWindowSize(downloadCount, keepCount)
                val autoWindow = episodeDao.getNewestEpisodesForWindow(feedId, windowSize)
                val toDownload = AutoDownloadPolicy.selectNewest(autoWindow, settings.ageCutoffMs(System.currentTimeMillis()), slots)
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
                            episodeDao.updateDownloadState(ep.id, DownloadStateEnum.NOT_DOWNLOADED, null)
                        }
                    }

                    // Step C — mark NOT_DOWNLOADED episodes in the window as QUEUED for streaming.
                    // DELETED episodes are already excluded by getNewestEpisodesForWindow (the DAO
                    // query filters them), so user-deleted episodes don't re-enter the window.
                    val toQueue = autoWindow.filter { it.downloadState == DownloadStateEnum.NOT_DOWNLOADED }
                    toQueue.forEach { ep ->
                        episodeDao.updateDownloadState(ep.id, DownloadStateEnum.QUEUED, null)
                    }
                }
            }

            DownloadStrategy.MANUAL -> Unit  // never auto-download
        }
        // Scheduled updates just wait for Wi-Fi. After a refresh the user started, say why nothing downloads.
        if (waitsForWifi && isManualRefresh) MobileDataPrompts.downloadsWaiting.value = true
        } // end feedDownloadLocks.withLock
    }

    override suspend fun previewGlobalRetentionCleanup(): CleanupPreview = withContext(Dispatchers.IO) {
        finishedDownloads.recordAll()   // so the count matches what the cleanup deletes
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

        totalDeleted
    }
}
