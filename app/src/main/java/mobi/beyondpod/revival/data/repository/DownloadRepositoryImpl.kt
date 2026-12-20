package mobi.beyondpod.revival.data.repository

import android.app.DownloadManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import mobi.beyondpod.revival.data.local.dao.EpisodeDao
import mobi.beyondpod.revival.data.local.dao.FeedDao
import mobi.beyondpod.revival.data.local.entity.DownloadStateEnum
import mobi.beyondpod.revival.data.local.entity.DownloadStrategy
import mobi.beyondpod.revival.data.local.entity.EpisodeEntity
import mobi.beyondpod.revival.data.local.entity.FeedEntity
import mobi.beyondpod.revival.data.network.Connection
import mobi.beyondpod.revival.data.network.NetworkPolicy
import mobi.beyondpod.revival.data.network.awaitFinalUrl
import mobi.beyondpod.revival.data.network.currentConnection
import mobi.beyondpod.revival.data.settings.AppSettings
import mobi.beyondpod.revival.data.settings.downloadOnWifiOnly
import mobi.beyondpod.revival.service.DownloadErrors
import mobi.beyondpod.revival.service.MobileDataPrompts
import mobi.beyondpod.revival.service.PlaybackStateHolder
import android.os.StatFs
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject

private const val TAG = "BP.Download"

/** Minimum free storage required before starting a download (50 MB). */
private const val MIN_FREE_BYTES_FOR_DOWNLOAD = 50L * 1024L * 1024L
private const val REDIRECT_TIMEOUT_SECONDS = 10L

/** The states in which [EpisodeDao.claimDownload] refuses a new download. */
private val NOT_CLAIMABLE = setOf(DownloadStateEnum.DOWNLOADING, DownloadStateEnum.QUEUED, DownloadStateEnum.DOWNLOADED)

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

    /** Episodes whose download is being started right now. Guarded by [claimLock], which is only held briefly. */
    private val starting = mutableSetOf<Long>()
    private val claimLock = Mutex()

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
     *   2. If HEAD returns 4xx/5xx, fall back to GET with Range: bytes=0-0 — nearly zero
     *      data transferred, but tracking proxies that block HEAD allow GET. The response
     *      body is immediately discarded. The final URL is read from response.request.url
     *      after OkHttp has followed all redirects.
     *   3. On any network error, return the original URL unchanged.
     *
     * Each of the two requests gets [REDIRECT_TIMEOUT_SECONDS] for the whole chain.
     */
    private suspend fun resolveRedirects(url: String): String {
        val client = okHttpClient.newBuilder().callTimeout(REDIRECT_TIMEOUT_SECONDS, TimeUnit.SECONDS).build()
        val request = try {
            okhttp3.Request.Builder().url(url).addHeader("User-Agent", "BeyondPodRevival/5.0")
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "resolveRedirects: not a valid address: $url", e)
            return url
        }

        // 1. Try HEAD first
        try {
            val end = client.newCall(request.head().build()).awaitFinalUrl()
            if (end.status in 200..399) {
                if (end.url != url) Log.d(TAG, "resolveRedirects HEAD: $url → ${end.url}")
                return end.url
            }
            Log.d(TAG, "resolveRedirects: HEAD returned ${end.status}, falling back to GET range")
        } catch (e: IOException) {
            Log.d(TAG, "resolveRedirects: HEAD failed (${e.message}), falling back to GET range")
        }

        // 2. Fallback: GET with Range header — bytes=0-0 minimises transfer
        //    Most tracking proxies (podtrac, podsights, chartable, etc.) allow GET.
        return try {
            val end = client.newCall(request.get().addHeader("Range", "bytes=0-0").build()).awaitFinalUrl()
            if (end.url != url) Log.d(TAG, "resolveRedirects GET: $url → ${end.url}")
            end.url
        } catch (e: IOException) {
            Log.w(TAG, "resolveRedirects: both HEAD and GET failed for $url — using original", e)
            url
        }
    }

    /** True when the active network uses WiFi or Ethernet, metered or not. */
    private fun isOnWifi(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
               caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    /** What "Wi-Fi only" means for downloads (§7.7). False on mobile data, a metered hotspot, or no network. */
    private fun isUnmetered(): Boolean = context.currentConnection() == Connection.UNMETERED

    /** "Download only on WiFi": the feed's own setting first, then the global one. */
    private suspend fun isWifiOnly(feed: FeedEntity?): Boolean =
        feed?.downloadOnlyOnWifi ?: dataStore.data.first().downloadOnWifiOnly

    override suspend fun checkMobileDownloadBlocked(feedId: Long): Boolean =
        !isUnmetered() && feedDao.getFeedById(feedId).let { it?.isVirtualFeed != true && isWifiOnly(it) }

    /**
     * Resolves effective retention limit: per-feed override first, then global setting.
     * Returns null when retention is unlimited (value = 0).
     */
    private suspend fun effectiveKeepCount(perFeedSetting: Int?): Int? {
        if (perFeedSetting != null) return if (perFeedSetting == 0) null else perFeedSetting
        val global = dataStore.data.first()[AppSettings.GLOBAL_MAX_KEEP] ?: 5
        return if (global == 0) null else global
    }

    /**
     * Resolves effective auto-download count: per-feed override first, then global DataStore setting.
     * Returns 0 when auto-download is disabled.
     */
    private suspend fun effectiveDownloadCount(perFeedSetting: Int?): Int {
        if (perFeedSetting != null) return perFeedSetting
        return dataStore.data.first()[AppSettings.GLOBAL_DOWNLOAD_COUNT] ?: 1
    }

    /**
     * Resolves effective age cutoff in ms, or null if never (99999 days).
     * Returns null when "delete older than" is set to 99999 (never).
     */
    private suspend fun effectiveDeleteOlderThanCutoffMs(): Long? {
        val days = dataStore.data.first()[AppSettings.GLOBAL_DELETE_OLDER_THAN_DAYS] ?: 99999
        if (days >= 99999) return null
        return System.currentTimeMillis() - (days.toLong() * 86_400_000L)
    }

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
        // Step 0: episodes in DOWNLOADING with no downloadId.
        // countInFlightDownloads counts these but reconcile's getDownloadingEpisodesForFeed
        // filters them out (downloadId IS NOT NULL), so they accumulate invisibly across
        // sessions, inflating inFlight to 1000+ and permanently blocking new downloads.
        recoverAbandonedClaims()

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
            val stalled = cursor.use { c ->
                if (!c.moveToFirst()) return@use true   // not in DM at all → ghost
                val status       = c.getInt(c.getColumnIndex(DownloadManager.COLUMN_STATUS))
                val reason       = c.getInt(c.getColumnIndex(DownloadManager.COLUMN_REASON))
                val bytesDown    = c.getLong(c.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                val lastModified = c.getLong(c.getColumnIndex(DownloadManager.COLUMN_LAST_MODIFIED_TIMESTAMP))
                val ageMs        = now - lastModified

                when (status) {
                    DownloadManager.STATUS_RUNNING -> false   // actively downloading — keep
                    DownloadManager.STATUS_SUCCESSFUL,        // recorded above, unless its file is gone
                    DownloadManager.STATUS_FAILED  -> true    // terminal — receiver missed it; reset
                    DownloadManager.STATUS_PENDING -> {
                        // PENDING with no bytes for > 15 min = DownloadManager has forgotten it
                        // or is permanently throttled. Cancel and retry fresh next refresh.
                        val stale = bytesDown == 0L && ageMs > 15 * 60_000L
                        if (stale) Log.w(TAG, "reconcile: episode=${episode.id} dmId=$dmId PENDING ${ageMs/1000}s with 0 bytes — stale")
                        stale
                    }
                    DownloadManager.STATUS_PAUSED  -> {
                        // PAUSED_WAITING_FOR_NETWORK while on WiFi = network flag mismatch or stale
                        // PAUSED_WAITING_TO_RETRY = previous failure; treat as stalled
                        val networkStall = onWifi && (reason == DownloadManager.PAUSED_WAITING_FOR_NETWORK ||
                                                       reason == DownloadManager.PAUSED_QUEUED_FOR_WIFI)
                        val retryStall   = reason == DownloadManager.PAUSED_WAITING_TO_RETRY
                        // Also catch generic PENDING-like stall: 0 bytes, > 15 min old
                        val ageStall     = bytesDown == 0L && ageMs > 15 * 60_000L
                        if (networkStall || retryStall || ageStall)
                            Log.w(TAG, "reconcile: episode=${episode.id} dmId=$dmId PAUSED reason=$reason age=${ageMs/1000}s bytes=$bytesDown onWifi=$onWifi — stale")
                        networkStall || retryStall || ageStall
                    }
                    else -> true  // unknown status — reset to be safe
                }
            }
            if (stalled) {
                Log.w(TAG, "reconcile: episode=${episode.id} '${episode.title}' dmId=$dmId stalled — cancelling DM entry, resetting to NOT_DOWNLOADED")
                downloadManager.remove(dmId)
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
                Log.w(TAG, "reconcile: episode=${ep.id} '${ep.title}' — DOWNLOADED with null localFilePath, resetting")
                episodeDao.updateDownloadState(ep.id, DownloadStateEnum.NOT_DOWNLOADED, null)
                missingCount++
                continue
            }
            if (!File(path).exists()) {
                Log.w(TAG, "reconcile: episode=${ep.id} '${ep.title}' — file missing at $path, resetting to NOT_DOWNLOADED")
                episodeDao.updateDownloadState(ep.id, DownloadStateEnum.NOT_DOWNLOADED, null)
                missingCount++
            }
        }
        if (missingCount > 0) {
            Log.w(TAG, "reconcile: feed=$feedId — reset $missingCount DOWNLOADED episode(s) with missing files")
        }
    }

    /**
     * Downloads of [feed] that cleanup would delete now. [CleanupPolicy] holds the rules.
     *
     * The keep window is the newest keepCount episodes in any state, not the newest downloads, so old
     * backlog downloads are evicted (v1.0.11). A MANUAL feed that opts in to cleanup has no such target,
     * so it keeps its newest downloads instead.
     */
    private suspend fun selectDownloadsToDelete(feed: FeedEntity): List<EpisodeEntity> {
        if (!CleanupPolicy.appliesAgeLimit(feed)) return emptyList()
        val downloaded = episodeDao.getAllDownloadedNonProtected(feed.id)
        val keepCount = effectiveKeepCount(feed.maxEpisodesToKeep)
        val keepWindow = when {
            keepCount == null || !CleanupPolicy.appliesKeepLimit(feed) -> null
            feed.downloadStrategy == DownloadStrategy.MANUAL -> downloaded.take(keepCount)
            else -> episodeDao.getNewestEpisodesForWindow(feed.id, keepCount)
        }
        return CleanupPolicy.selectForDeletion(
            feed        = feed,
            downloaded  = downloaded,
            keepIds     = keepWindow?.map { it.id }?.toSet(),
            ageCutoffMs = effectiveDeleteOlderThanCutoffMs(),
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
                episodeDao.updateDownloadState(ep.id, DownloadStateEnum.DELETED, null)
            }
        }
        if (toDelete.isNotEmpty()) Log.i(TAG, "cleanUp feed=${feed.id} '${feed.title}' deleted ${toDelete.size} download(s)")
        return toDelete.size
    }

    /**
     * Enqueue a download via Android's [DownloadManager] system service. Safe to call more than once: the episode is
     * claimed in the database first ([EpisodeDao.claimDownload]), and only the caller that gets the claim goes on.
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
            Log.w(TAG, "enqueue[$episodeId] — episode not found in DB, skipping")
            return false
        }

        val feed = feedDao.getFeedById(episode.feedId)
        if (feed?.isVirtualFeed == true) {
            Log.w(TAG, "enqueue[$episodeId] — belongs to a folder feed, skipping")
            if (isManual) DownloadErrors.message.value =
                "\"${episode.title}\" is a file in a folder on this device, so there is nothing to download"
            return false
        }

        // Already on its way or on the device. Checked here so that nothing below runs for it, and again by the claim.
        val fileIsGone = episode.downloadState == DownloadStateEnum.DOWNLOADED &&
            episode.localFilePath?.let { File(it).exists() } != true
        if (episode.downloadState in NOT_CLAIMABLE && !fileIsGone) return skipDuplicate(episode, isManual)

        val url = episode.url.trim()
        if (!NetworkPolicy.isHttpUrl(url)) {
            failDownload(episode, isManual, "its address is not a web link (http or https)")
            return false
        }

        // Enforce WiFi-only constraint. Skip entirely (do NOT enqueue) when:
        //   - WiFi-only is on (per-feed override → global) AND
        //   - not currently on an unmetered network AND
        //   - caller has not explicitly approved mobile download.
        // This prevents episodes from silently stuck in DOWNLOADING state with no progress.
        val wifiOnly = isWifiOnly(feed)
        val unmetered = isUnmetered()
        Log.d(TAG, "enqueue[$episodeId] '${episode.title}' — wifiOnly=$wifiOnly unmetered=$unmetered mobileAllowed=$mobileAllowed")
        if (wifiOnly && !unmetered && !mobileAllowed) {
            Log.i(TAG, "enqueue[$episodeId] SKIPPED — WiFi-only policy active and not on an unmetered network")
            return true
        }

        if (fileIsGone) episodeDao.updateDownloadState(episodeId, DownloadStateEnum.NOT_DOWNLOADED, null)
        if (!claim(episodeId, isManual)) return skipDuplicate(episode, isManual)
        try {
            start(episode, isManual, wifiOnly && !mobileAllowed)
        } finally {
            withContext(NonCancellable) {
                // Only when start() was cancelled or threw. Otherwise there is no open claim left.
                val previous = if (episode.downloadState in NOT_CLAIMABLE) DownloadStateEnum.NOT_DOWNLOADED else episode.downloadState
                claimLock.withLock {
                    episodeDao.releaseDownload(episodeId, previous)
                    starting -= episodeId
                }
            }
        }
        return false
    }

    private suspend fun skipDuplicate(episode: EpisodeEntity, isManual: Boolean): Boolean {
        Log.d(TAG, "enqueue[${episode.id}] '${episode.title}' — already downloading or downloaded, skipping")
        if (isManual) episodeDao.markManualDownload(episode.id)
        return false
    }

    private suspend fun claim(episodeId: Long, isManual: Boolean): Boolean = withContext(NonCancellable) {
        claimLock.withLock {
            (episodeDao.claimDownload(episodeId, isManual) == 1).also { if (it) starting += episodeId }
        }
    }

    /**
     * Handles claims that no running code will complete, because the app was killed while starting the download.
     * The system may have accepted it just before, so look for it there first.
     */
    private suspend fun recoverAbandonedClaims() = claimLock.withLock {
        for (episode in episodeDao.getClaimedEpisodes()) {
            if (episode.id in starting || adoptSystemDownload(episode)) continue
            Log.w(TAG, "reconcile: episode=${episode.id} '${episode.title}' was never handed to DownloadManager, resetting")
            episodeDao.releaseDownload(episode.id)
        }
    }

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
        Log.i(TAG, "episode=${episode.id} '${episode.title}' is already in DownloadManager as dmId=$dmId")
        finishedDownloads.record(episode.copy(downloadId = dmId))
        return true
    }

    private fun episodeFragment(episodeId: Long) = "beyondpod-episode-$episodeId"

    /** Marks the address with the episode it is for. A fragment is never sent to the server. */
    private fun Uri.withEpisodeId(episodeId: Long): Uri = buildUpon().fragment(episodeFragment(episodeId)).build()

    /** Hands a claimed [episode] to DownloadManager, or marks it FAILED. */
    private suspend fun start(episode: EpisodeEntity, isManual: Boolean, unmeteredOnly: Boolean) {
        val episodeId = episode.id
        if (adoptSystemDownload(episode)) return

        // Build destination path — fall back to internal storage if external unavailable.
        val safeTitle = episode.title.take(64).replace(Regex("[^A-Za-z0-9._\\- ]"), "_")
        val ext = episode.url.substringAfterLast('.').substringBefore('?').lowercase()
            .let { if (it.length in 2..4 && it.all { c -> c.isLetter() }) it else "mp3" }
        val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
        val dir = File(baseDir, "podcasts/${episode.feedId}").also { it.mkdirs() }
        // Episode ID suffix guarantees uniqueness within a feed — same-titled episodes
        // (e.g. "Bonus Interview", "News Update") would otherwise collide and overwrite
        // each other in DownloadManager.
        val outputFile = File(dir, "${safeTitle}_${episode.id}.$ext")

        // When WiFi-only is set and the user has NOT explicitly approved mobile data,
        // constrain DownloadManager to unmetered WiFi. setAllowedOverMetered(false) is its equivalent of
        // WorkManager's NetworkType.UNMETERED.  This means:
        //   - Downloads enqueued on WiFi will PAUSE if WiFi drops and RESUME when it returns.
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
            failDownload(episode, isManual, "only $availableMb MB of storage is free")
            return
        }

        // Resolve redirect chain before handing to DownloadManager.
        // DownloadManager caps at 5 redirects; podcast tracking URLs (podtrac, podsights,
        // chartable, etc.) often chain 5+ hops. OkHttp follows all redirects and returns
        // the final CDN URL, which DownloadManager can then fetch directly.
        val resolvedUrl = resolveRedirects(episode.url.trim())

        // NonCancellable: DownloadManager must never hold a download that the database does not know about.
        withContext(NonCancellable) {
            // Building the request and enqueue() can both throw (bad URI, bad MIME type, destination conflict).
            // normalizeScheme: DownloadManager rejects "HTTP://".
            Log.i(TAG, "enqueue[$episodeId] → DownloadManager url=$resolvedUrl dest=${outputFile.absolutePath}")
            val dmId = try {
                downloadManager.enqueue(
                    DownloadManager.Request(Uri.parse(resolvedUrl).normalizeScheme().withEpisodeId(episodeId))
                        .setTitle(episode.title)
                        .setDescription("BeyondPod")
                        .setMimeType(episode.mimeType.trim().ifEmpty { "audio/mpeg" })
                        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                        .setDestinationUri(Uri.fromFile(outputFile))
                        .addRequestHeader("User-Agent", "BeyondPodRevival/5.0")
                        .setAllowedNetworkTypes(networkTypes)
                        .setAllowedOverMetered(!unmeteredOnly)
                )
            } catch (e: Exception) {
                Log.e(TAG, "enqueue[$episodeId] FAILED — DownloadManager refused the request", e)
                failDownload(episode, isManual, "Android refused the download")
                return@withContext
            }
            if (episodeDao.attachDownload(episodeId, dmId) == 0) {
                Log.i(TAG, "enqueue[$episodeId] was cancelled while it was starting, removing dmId=$dmId")
                downloadManager.remove(dmId)
                return@withContext
            }
            Log.i(TAG, "enqueue[$episodeId] SUCCESS — dmId=$dmId")
        }
    }

    /**
     * Marks the episode FAILED, which shows the retry button and stops auto-download from trying again.
     * When the user asked for the download, the app also says why.
     */
    private suspend fun failDownload(episode: EpisodeEntity, isManual: Boolean, reason: String) {
        Log.w(TAG, "enqueue[${episode.id}] FAILED — $reason")
        episodeDao.updateDownloadState(episode.id, DownloadStateEnum.FAILED, null)
        if (isManual) DownloadErrors.message.value = "Cannot download \"${episode.title}\": $reason"
    }

    override suspend fun enqueueDownload(episodeId: Long, mobileAllowed: Boolean) {
        enqueue(episodeId, mobileAllowed, isManual = true)
    }

    override suspend fun cancelDownload(episodeId: Long) {
        val episode = episodeDao.getEpisodeById(episodeId) ?: return
        if (episode.downloadState != DownloadStateEnum.DOWNLOADING && episode.downloadState != DownloadStateEnum.QUEUED) return
        if (finishedDownloads.record(episode)) return   // too late to cancel: the file is complete
        episode.downloadId?.let { dmId -> downloadManager.remove(dmId) }
        episodeDao.updateDownloadState(episodeId, DownloadStateEnum.NOT_DOWNLOADED, null)
    }

    override suspend fun recordFinishedDownloads() {
        recoverAbandonedClaims()
        finishedDownloads.recordAll()
    }

    override suspend fun cancelFeedDownloads(feedId: Long) {
        finishedDownloads.recordAll(feedId)   // keeps files that are already complete
        val inFlight = episodeDao.getDownloadingEpisodesForFeed(feedId)
        val dmIds = inFlight.mapNotNull { it.downloadId }.toLongArray()
        if (dmIds.isNotEmpty()) downloadManager.remove(*dmIds)
        for (ep in inFlight) {
            episodeDao.updateDownloadState(ep.id, DownloadStateEnum.NOT_DOWNLOADED, null)
        }
        // Downloads that are still starting. They see that the claim is gone and stop.
        episodeDao.getClaimedEpisodes().filter { it.feedId == feedId }.forEach { episodeDao.releaseDownload(it.id) }
        Log.d(TAG, "cancelFeedDownloads feed=$feedId — cancelled ${inFlight.size} in-flight downloads")
    }

    /**
     * Delete podcast storage folders that no longer correspond to any known feed.
     *
     * When a feed is deleted and re-added, it receives a new feedId and a new folder.
     * The old podcasts/{oldFeedId}/ directory is never automatically cleaned up.
     * This scan compares all directories under podcasts/ against known feedIds in the DB
     * and removes any orphan.
     *
     * 24-hour safety buffer: directories created within the last 24 hours are skipped.
     * This prevents a race where a feed was just subscribed but the first download hasn't
     * yet created any files (the folder may be created by enqueueDownload before the
     * feed row is fully committed in some edge cases).
     */
    private suspend fun scrubOrphanedPodcastFolders() {
        val knownFeedIds = feedDao.getAllFeedsList().map { it.id.toString() }.toSet()
        val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
        val podcastsDir = File(baseDir, "podcasts")
        if (!podcastsDir.exists() || !podcastsDir.isDirectory) return

        val cutoffMs = System.currentTimeMillis() - 24L * 3600L * 1000L  // 24h safety buffer
        var foldersDeleted = 0
        var bytesReclaimed = 0L

        podcastsDir.listFiles()?.forEach { dir ->
            if (!dir.isDirectory) return@forEach                    // skip stray files
            if (dir.name in knownFeedIds) return@forEach            // known feed — keep
            if (dir.lastModified() > cutoffMs) return@forEach       // too recent — skip (race guard)

            // Calculate size before deleting for logging
            val bytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            val deleted = dir.deleteRecursively()
            if (deleted) {
                Log.i(TAG, "scrubOrphanedFolders: deleted orphan '${dir.name}' (${bytes / 1024}KB reclaimed)")
                foldersDeleted++
                bytesReclaimed += bytes
            } else {
                Log.w(TAG, "scrubOrphanedFolders: failed to delete orphan '${dir.name}' — may be in use")
            }
        }

        if (foldersDeleted > 0) {
            Log.i(TAG, "scrubOrphanedFolders: removed $foldersDeleted folder(s), " +
                "${bytesReclaimed / 1024 / 1024}MB reclaimed")
        }
    }

    override fun getDownloadedEpisodes(): Flow<List<EpisodeEntity>> =
        episodeDao.getDownloadedEpisodes()

    /**
     * Delete a downloaded file and mark its episode as DELETED.
     * isProtected is an absolute veto — refuses with failure result (CLAUDE.md rule #4).
     */
    override suspend fun deleteDownload(episodeId: Long): Result<Unit> = runCatching {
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
        episodeDao.updateDownloadState(episodeId, DownloadStateEnum.DELETED, null)
    }

    private suspend fun isInFolderFeed(episode: EpisodeEntity): Boolean =
        feedDao.getFeedById(episode.feedId)?.isVirtualFeed == true

    override suspend fun batchEnqueueDownloads(episodeIds: List<Long>) {
        episodeIds.forEach { enqueueDownload(it) }
    }

    /**
     * Batch delete downloads. Protected episodes are silently skipped per the
     * isProtected absolute veto rule. Returns the count of episodes actually deleted.
     */
    override suspend fun batchDeleteDownloads(episodeIds: List<Long>): Result<Int> = runCatching {
        var deleted = 0
        for (id in episodeIds) {
            val episode = episodeDao.getEpisodeById(id) ?: continue
            if (episode.isProtected || isInFolderFeed(episode)) continue
            episode.localFilePath?.let { path ->
                val file = File(path)
                if (file.exists()) file.delete()
            }
            episodeDao.updateDownloadState(id, DownloadStateEnum.DELETED, null)
            deleted++
        }
        deleted
    }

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
    override suspend fun autoDownloadNewEpisodes(feedId: Long, isManualRefresh: Boolean, mobileAllowed: Boolean) {
        feedDownloadLocks.getOrPut(feedId) { Mutex() }.withLock {
        val feed = feedDao.getFeedById(feedId) ?: run {
            Log.w(TAG, "autoDownload feed=$feedId — feed not found, skipping")
            return
        }

        if (feed.isVirtualFeed) return

        // Reconcile ghost DOWNLOADING rows before counting in-flight slots.
        // Episodes can get stuck in DOWNLOADING if DownloadCompleteReceiver never fired
        // (e.g. app killed mid-download, DownloadManager row removed externally). Without
        // this, those ghost rows permanently block future auto-downloads by consuming slots.
        reconcileStalledDownloads(feedId)

        val effectiveStrategy = feed.downloadStrategy
        val keepCount = effectiveKeepCount(feed.maxEpisodesToKeep)
        val downloadCount = effectiveDownloadCount(feed.downloadCount)
        // downloadCount is always the per-cycle cap — respected for both background and manual
        // refresh. The user set this value for bandwidth/storage reasons; a manual tap should
        // not override it by silently downloading up to keepCount instead.
        // keepCount is the storage ceiling, enforced independently by Step B cleanup.
        // isManualRefresh is kept in the log for debugging but no longer affects download cap.
        val downloadLimit = downloadCount
        val inFlightCheck = episodeDao.countInFlightDownloads(feedId)
        val slots = (downloadLimit - inFlightCheck).coerceAtLeast(0)
        Log.d(TAG, "autoDownload feed=$feedId '${feed.title}' strategy=$effectiveStrategy manual=$isManualRefresh " +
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
                val toDownload = AutoDownloadPolicy.selectNewest(autoWindow, effectiveDeleteOlderThanCutoffMs(), slots)
                if (toDownload.isEmpty() && slots > 0) {
                    val allEps = episodeDao.getEpisodesForFeedList(feedId)
                    val states = allEps.groupBy { it.downloadState.name }.mapValues { it.value.size }
                    val archived = allEps.count { it.isArchived }
                    Log.d(TAG, "autoDownload DIAG $effectiveStrategy feed=$feedId total=${allEps.size} archived=$archived states=$states")
                }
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
                            Log.d(TAG, "autoDownload STREAM_NEWEST feed=$feedId ep=${ep.id} '${ep.title}' — stale placeholder, resetting to NOT_DOWNLOADED")
                            episodeDao.updateDownloadState(ep.id, DownloadStateEnum.NOT_DOWNLOADED, null)
                        }
                    }

                    // Step C — mark NOT_DOWNLOADED episodes in the window as QUEUED for streaming.
                    // DELETED episodes are already excluded by getNewestEpisodesForWindow (the DAO
                    // query filters them), so user-deleted episodes don't re-enter the window.
                    val toQueue = autoWindow.filter { it.downloadState == DownloadStateEnum.NOT_DOWNLOADED }
                    if (toQueue.isNotEmpty()) {
                        Log.d(TAG, "autoDownload STREAM_NEWEST feed=$feedId queuing ${toQueue.size} episode(s) for streaming (window=$downloadCount)")
                    } else if (autoWindow.isNotEmpty()) {
                        Log.d(TAG, "autoDownload STREAM_NEWEST feed=$feedId — window full (all ${autoWindow.size} already QUEUED or DOWNLOADED)")
                    }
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

    override suspend fun previewGlobalRetentionCleanup(): CleanupPreview {
        finishedDownloads.recordAll()   // so the count matches what the cleanup deletes
        val countPerFeed = feedDao.getAllFeedsList().map { selectDownloadsToDelete(it).size }
        return CleanupPreview(downloads = countPerFeed.sum(), feeds = countPerFeed.count { it > 0 })
    }

    /**
     * Runs age and keep-limit cleanup across every feed, with the same rules as a feed refresh
     * ([CleanupPolicy]): each feed's strategy and own limits are respected, and protected episodes are
     * never deleted (rule #4). No new downloads are enqueued.
     */
    override suspend fun runGlobalRetentionCleanup(): Int {
        var totalDeleted = 0
        for (feed in feedDao.getAllFeedsList()) {
            totalDeleted += feedDownloadLocks.getOrPut(feed.id) { Mutex() }.withLock { cleanUpFeed(feed) }
        }

        // Scavenge orphaned podcast folders (feeds deleted and re-added get new feedIds,
        // leaving old podcasts/{oldFeedId}/ directories on disk with no DB reference).
        scrubOrphanedPodcastFolders()

        return totalDeleted
    }
}
