package com.wittrplayer.app.data.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import android.content.Context
import android.os.SystemClock
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.wittrplayer.app.data.local.dao.EpisodeDao
import com.wittrplayer.app.data.local.dao.FeedDao
import com.wittrplayer.app.data.local.entity.DownloadClaim
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.network.Connection
import com.wittrplayer.app.data.network.DownloadResult
import com.wittrplayer.app.data.network.FileDownloader
import com.wittrplayer.app.data.network.Lookup
import com.wittrplayer.app.data.network.Networks
import com.wittrplayer.app.data.network.Transfer
import com.wittrplayer.app.data.repository.DownloadProgress.Stage
import com.wittrplayer.app.data.settings.FeedSettings
import com.wittrplayer.app.service.AppLog
import com.wittrplayer.app.service.FailureReasons
import com.wittrplayer.app.service.logErrors
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "WP.Download"

private const val WATCH_INTERVAL_MS = 5_000L
/** Two minutes without a new byte, in checks of [WATCH_INTERVAL_MS]. */
private const val STALLED_AFTER_CHECKS = 24
/** A quarter of a minute, when another download could use the place. */
private const val GIVES_WAY_AFTER_CHECKS = 3
/** How often a download may give way before it counts as failed. */
private const val MAX_TURNS = 3
/** How many automatic downloads run at a time. Those of the user do not wait for a place. */
private const val AUTOMATIC_PLACES = 5
/** Each download that runs needs a thread. Any more of the user's own than this wait. */
private const val THREADS = 128
/** After a broken connection: 30 seconds, then 1, 2 and 4 minutes. */
private const val FIRST_RETRY_MS = 30_000L
private const val MAX_ATTEMPTS = 4
/** An unfinished file that nobody asked for since is deleted. */
private const val KEEP_PARTS_MS = 7 * 86_400_000L
/** After trouble that the app did not expect, see [DownloadRunner.giveUp]. */
private const val UNEXPECTED_PAUSE_MS = 60_000L

/** A download in the line. [mayUseMobile] and [retryAt] decide when it can go on. */
data class LineItem(val id: Long, val stage: Stage, val isManual: Boolean, val mayUseMobile: Boolean, val retryAt: Long?)

/** @param check counts how often the runner has looked */
data class LineStatus(val check: Long = 0, val items: List<LineItem> = emptyList()) {
    /** Something downloads or can start now. */
    val isBusy: Boolean get() = items.any { !it.stage.isWaiting || it.stage == Stage.WAITING }

    /** The same for downloads of the user, which also count while they wait a moment to try again. */
    val isBusyForUser: Boolean get() = items.any { it.isManual && (!it.stage.isWaiting || it.stage == Stage.WAITING || it.stage == Stage.RETRYING) }
}

/**
 * Downloads the episodes that are DOWNLOADING in the database, over connections of its own.
 *
 * **Why not Android's DownloadManager.** On Android 17 it downloads one file at a time for the whole phone, so one server that
 * hangs holds up every download of every app. Until 2026-12-24 the app used it.
 *
 * **Who is in the line.** The database: a claimed episode (EpisodeDao.claimDownload) waits or downloads. What runs now is only
 * known here. So whatever ends the app, the line is still there afterwards, and each download goes on from its [PartFile].
 *
 * **When it runs.** Only while someone calls [run]: DownloadJobService or DownloadService, which keep the app alive and show the
 * notification. When the last one stops, the downloads pause. That is never a failure. Automatic downloads run only while a
 * caller is there for them: the work that Android allows for what the user asked for is for that alone.
 *
 * **The rules of the line.** [AUTOMATIC_PLACES] automatic downloads at a time, and those of the user at once.
 * [StalledDownloads] notices the ones that hang. While others wait such a download gives up its place and goes to the end of the
 * line, at most [MAX_TURNS] times. A connection that breaks is tried again after a while. When the phone itself has no internet,
 * the downloads just wait for it.
 */
@Singleton
class DownloadRunner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val episodeDao: EpisodeDao,
    private val feedDao: FeedDao,
    private val dataStore: DataStore<Preferences>,
    private val finishedDownloads: FinishedDownloads,
    private val networks: Networks,
    client: OkHttpClient
) {
    /** What the runner wants from a download that it stops. The strongest wins: a cancelled one is never tried again. */
    private enum class Order { NONE, PAUSE, GIVE_WAY, STALLED, FORGET }

    private class Running(val claim: DownloadClaim, val network: Any?) {
        val transfer = Transfer()
        @Volatile var isManual = claim.isManualDownload
        @Volatile var stage = Stage.STARTING
        @Volatile var order = Order.NONE
        var bytesBefore = -1L
        lateinit var job: Job

        @Synchronized fun stop(why: Order) {
            if (why > order) order = why
            transfer.stop()
        }

        val progress get() = DownloadProgress(stage, transfer.bytes, transfer.totalBytes)
    }

    internal var watchIntervalMs = WATCH_INTERVAL_MS
    internal var firstRetryMs = FIRST_RETRY_MS

    /** Called after each finished download, with its feed, to look for the next one. */
    internal var onDownloaded: suspend (feedId: Long) -> Unit = {}

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val threads = Dispatchers.IO.limitedParallelism(THREADS)
    private val downloader = FileDownloader(client)
    private val running: MutableMap<Long, Running> = ConcurrentHashMap()

    /** How often a download gave way to others. Those that did wait behind those that did not. */
    private val turnsTaken: MutableMap<Long, Int> = ConcurrentHashMap()
    /** Downloads that were tried although Android says that there is no internet, each with the network. */
    private val triedOffline: MutableMap<Long, Any> = ConcurrentHashMap()

    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val stalled = StalledDownloads(STALLED_AFTER_CHECKS, GIVES_WAY_AFTER_CHECKS)
    private val callersLock = Mutex()
    private var callers = 0
    /** Those of [callers] that also run automatic downloads. */
    @Volatile private var callersForAll = 0
    private var loop: Job? = null
    private var lastStallCheck = 0L

    private val _status = MutableStateFlow(LineStatus())
    val status: StateFlow<LineStatus> = _status

    private val baseFolder: File get() = context.getExternalFilesDir(null) ?: context.filesDir
    internal val partsFolder: File get() = File(baseFolder, "unfinished")
    private fun partOf(episodeId: Long) = PartFile(partsFolder, episodeId)

    /**
     * Downloads for as long as the caller stays here. Any number of callers may do this at once.
     *
     * @param onlyForUser true for the work that Android allows without a time limit because the user asked for something. The
     *   automatic downloads then wait for a caller of their own.
     */
    suspend fun run(onlyForUser: Boolean = false): Nothing {
        callersLock.withLock {
            callers++
            if (!onlyForUser) callersForAll++
            if (loop == null) loop = scope.launch { keepGoing() }
            wake()
        }
        try {
            awaitCancellation()
        } finally {
            withContext(NonCancellable) {
                callersLock.withLock {
                    if (!onlyForUser) callersForAll--
                    if (--callers == 0) pause() else wake()   // the automatic ones may have to stop now
                }
            }
        }
    }

    /**
     * [run], until [isDone] is true for a status that is newer than this call. A download that was added at the last moment can
     * be missed, so look at [line] again afterwards.
     */
    suspend fun runUntil(onlyForUser: Boolean = false, isDone: (LineStatus) -> Boolean): Unit = coroutineScope {
        val before = _status.value.check
        val run = launch { run(onlyForUser) }
        _status.first { it.check > before && isDone(it) }
        run.cancelAndJoin()
    }

    /** Something changed that may start or stop a download. */
    fun wake() { wake.trySend(Unit) }

    /** True while data of this episode is being fetched, or is about to be. */
    fun isRunning(episodeId: Long): Boolean = episodeId in running

    /** The user asked for this one again, so it starts with a clean slate. */
    fun startsAgain(episodeId: Long) {
        turnsTaken -= episodeId
        triedOffline -= episodeId
    }

    private suspend fun pause() {
        loop?.cancelAndJoin()
        loop = null
        running.values.forEach { it.stop(Order.PAUSE) }
        running.values.map { it.job }.joinAll()
        publish(episodeDao.getClaims())
    }

    /**
     * Stops downloads that nobody wants any more and deletes what they have. Call it after the database was changed: an episode
     * that is no longer DOWNLOADING never becomes DOWNLOADED.
     */
    suspend fun forget(episodeIds: Collection<Long>) = withContext(Dispatchers.IO + NonCancellable) {
        val stopped = episodeIds.mapNotNull { running[it] }.onEach { it.stop(Order.FORGET) }
        stopped.map { it.job }.joinAll()
        episodeIds.forEach {
            partOf(it).delete()
            startsAgain(it)
        }
        wake()
    }

    suspend fun forgetAll() = forget((running.keys + withContext(Dispatchers.IO) { PartFile.all(partsFolder) }.map { it.episodeId }).toSet())

    /** For the lists on the screen. */
    suspend fun progressOf(episodes: List<EpisodeEntity>): Map<Long, DownloadProgress> {
        val conditions = Conditions()
        return episodes.associate { episode ->
            val claim = DownloadClaim(
                episode.id, episode.feedId, episode.isManualDownload, episode.downloadMobileAllowed, episode.downloadAttempts, episode.downloadRetryAt
            )
            episode.id to (running[episode.id]?.progress ?: DownloadProgress(conditions.stageOf(claim)))
        }
    }

    /** What decides whether a download can run now, the same for one round of checks. */
    private inner class Conditions {
        val connection = networks.connection()
        val hasInternet = networks.hasInternet()
        val network = networks.current()
        private val now = System.currentTimeMillis()
        private val wifiOnly = mutableMapOf<Long, Boolean>()

        suspend fun mayUseMobile(claim: DownloadClaim): Boolean = claim.downloadMobileAllowed || !wifiOnly.getOrPut(claim.feedId) {
            FeedSettings(feedDao.getFeedById(claim.feedId), dataStore.data.first()).downloadOnWifiOnly
        }

        /** The stage of a download that is not running. WAITING means that it only waits for its turn. */
        suspend fun stageOf(claim: DownloadClaim): Stage = when {
            connection != Connection.UNMETERED && !mayUseMobile(claim) -> Stage.WAITING_FOR_WIFI
            connection == Connection.NONE -> Stage.WAITING_FOR_NETWORK
            // Android cannot reach the internet on every network that works: behind a DNS server that blocks the address it
            // checks, for example. So every download is tried once on each such network.
            !hasInternet && triedOffline[claim.id] == (network ?: Unit) -> Stage.WAITING_FOR_NETWORK
            (claim.downloadRetryAt ?: 0) > now -> Stage.RETRYING
            else -> Stage.WAITING
        }
    }

    private suspend fun keepGoing() = coroutineScope {
        launch { networks.changes.collect { wake() } }
        while (true) {
            logErrors(TAG, "Checking the downloads") { check() }
            withTimeoutOrNull(untilNextCheck()) { wake.receive() }
        }
    }

    /** Without anything to watch, nothing wakes the phone until the next download may be tried again. */
    private fun untilNextCheck(): Long {
        if (running.isNotEmpty()) return watchIntervalMs
        val next = _status.value.items.filter { it.stage == Stage.RETRYING }.mapNotNull { it.retryAt }.minOrNull() ?: return Long.MAX_VALUE
        return (next - System.currentTimeMillis()).coerceAtLeast(100)
    }

    private suspend fun check() {
        val claims = episodeDao.getClaims()
        val byId = claims.associateBy { it.id }
        val conditions = Conditions()
        val runsAutomatic = callersForAll > 0
        for ((id, download) in running) {
            val claim = byId[id]
            when {
                claim == null -> download.stop(Order.FORGET)
                conditions.connection == Connection.METERED && !conditions.mayUseMobile(claim) -> download.stop(Order.PAUSE)
                !claim.isManualDownload && !runsAutomatic -> download.stop(Order.PAUSE)
                else -> download.isManual = claim.isManualDownload
            }
        }

        val waiting = claims.filter { it.id !in running && conditions.stageOf(it) == Stage.WAITING }
            .sortedWith(compareBy({ !it.isManualDownload }, { turnsTaken[it.id] ?: 0 }, { it.id }))
        val now = SystemClock.elapsedRealtime()
        if (now - lastStallCheck >= watchIntervalMs * 9 / 10) {   // a wake-up in between is no extra check
            lastStallCheck = now
            // Only those that get no place now really wait: the others start below
            val free = AUTOMATIC_PLACES - running.values.count { !it.isManual }
            checkProgress(conditions, othersWait = waiting.count { !it.isManualDownload } > free)
        }

        var places = AUTOMATIC_PLACES - running.values.count { !it.isManual }
        for (claim in waiting) {
            if (claim.isManualDownload) start(claim, conditions) else if (places > 0 && runsAutomatic) {
                places--
                start(claim, conditions)
            }
        }
        publish(claims, conditions)
    }

    private fun checkProgress(conditions: Conditions, othersWait: Boolean) {
        for (download in running.values) {
            // The phone went to another network, and the old one does not deliver any more
            if (download.network != conditions.network && download.stage == Stage.RUNNING && download.transfer.bytes == download.bytesBefore) download.stop(Order.PAUSE)
            download.bytesBefore = download.transfer.bytes
        }
        val stuck = stalled.check(running.mapValues { it.value.progress }, othersWait)
        stuck.stalled.forEach { running[it]?.stop(Order.STALLED) }
        stuck.givesWay.forEach { id -> running[id]?.takeIf { !it.isManual }?.stop(Order.GIVE_WAY) }
    }

    private suspend fun publish(claims: List<DownloadClaim>, conditions: Conditions = Conditions()) {
        _status.value = LineStatus(_status.value.check + 1, itemsOf(claims, conditions))
    }

    private suspend fun itemsOf(claims: List<DownloadClaim>, conditions: Conditions) = claims.map {
        LineItem(it.id, running[it.id]?.stage ?: conditions.stageOf(it), it.isManualDownload, conditions.mayUseMobile(it), it.downloadRetryAt)
    }

    /** Everything in the line now, also while nobody calls [run]. */
    suspend fun line(): List<LineItem> = withContext(Dispatchers.IO) { itemsOf(episodeDao.getClaims(), Conditions()) }

    private fun start(claim: DownloadClaim, conditions: Conditions) {
        if (!conditions.hasInternet) triedOffline[claim.id] = conditions.network ?: Unit
        val download = Running(claim, conditions.network)
        stalled.forget(claim.id)
        // The job is known before anyone can find the download and ask for it
        download.job = scope.launch(threads, start = CoroutineStart.LAZY) {
            try {
                download(download)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e(TAG, "Downloading episode ${claim.id} failed", e)
                giveUp(claim.id)
            } finally {
                running -= claim.id
                wake()
            }
        }
        running[claim.id] = download
        download.job.start()
    }

    /**
     * Something went wrong that the app does not expect, with the storage or the database for example. The download fails, or
     * it would start again at once and go wrong again, without an end. When even that cannot be stored, it waits a while.
     */
    private suspend fun giveUp(episodeId: Long) {
        try {
            fail(episodeId, partOf(episodeId), FailureReasons.UNEXPECTED_ERROR, keepPart = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.e(TAG, "episode=$episodeId could not be marked as failed", e)
            runCatching { episodeDao.setDownloadRetry(episodeId, attempts = 0, retryAt = System.currentTimeMillis() + UNEXPECTED_PAUSE_MS) }
            delay(UNEXPECTED_PAUSE_MS / 10)
        }
    }

    private suspend fun download(download: Running) {
        val episode = episodeDao.getEpisodeById(download.claim.id) ?: return
        val part = partOf(episode.id)
        val url = episode.url.trim()
        // Complete and in its place, but the app was killed before the database knew
        part.finishedFile()?.let { finished ->
            if (finishedDownloads.record(episode, finished)) {
                part.delete()
                logErrors(TAG, "Looking for the next download") { onDownloaded(episode.feedId) }
                return
            }
        }
        val folder = partsFolder.apply { mkdirs() }
        val free = folder.usableSpace   // 0 when it cannot be told
        if (free in 1 until FileDownloader.MIN_FREE_BYTES) {
            part.delete()
            return finishedDownloads.fail(episode, "only ${free / (1024 * 1024)} MB of storage is free", download.isManual, isRunning = true)
        }
        val storedBefore = part.readInfo()?.stored ?: 0
        AppLog.i(TAG, "episode=${episode.id} starts, ${if (storedBefore > 0) "with $storedBefore bytes from before" else "from the beginning"}")
        download.stage = Stage.RUNNING
        val result = downloader.download(url, part, episode.fileSizeBytes, download.transfer)
        when {
            download.order == Order.FORGET -> part.delete()
            result is DownloadResult.Complete -> {
                download.stage = Stage.FINISHING
                store(episode.id, part)
            }
            result is DownloadResult.Failed -> fail(episode.id, part, result.reason, keepPart = false)
            result is DownloadResult.NoConnection -> onNoConnection(download, episode, part, result, storedBefore)
            download.order == Order.STALLED -> onSilence(download, episode.id, part)
            download.order == Order.GIVE_WAY -> {
                if (turnsTaken.merge(episode.id, 1, Int::plus)!! >= MAX_TURNS) onSilence(download, episode.id, part)
                else AppLog.i(TAG, "episode=${episode.id} gets no data and gives way to another download")
            }
            // PAUSE: it stays in the line and goes on from here
        }
    }

    /** Moves the complete file to its place and marks the episode as downloaded. */
    private suspend fun store(episodeId: Long, part: PartFile) {
        val episode = episodeDao.getEpisodeById(episodeId)?.takeIf { it.downloadState == DownloadStateEnum.DOWNLOADING } ?: return part.delete()
        val file = File(baseFolder, "podcasts/${episode.feedId}/${PodcastFolders.fileName(episode.title, episode.id, PodcastFolders.extensionOf(episode.url))}")
        try {
            part.moveTo(file)
        } catch (e: IOException) {
            AppLog.w(TAG, "episode=$episodeId could not be moved to its folder", e)
            return fail(episodeId, part, FailureReasons.forStorage(e), keepPart = false)
        }
        if (finishedDownloads.record(episode, file)) {
            part.delete()
            startsAgain(episodeId)
            logErrors(TAG, "Looking for the next download") { onDownloaded(episode.feedId) }
        } else {   // cancelled in the last moment
            file.delete()
            part.delete()
        }
    }

    /** Does nothing when the user cancelled the download meanwhile. */
    private suspend fun fail(episodeId: Long, part: PartFile, reason: String, keepPart: Boolean) {
        startsAgain(episodeId)
        if (!keepPart) part.delete()
        val episode = episodeDao.getEpisodeById(episodeId)?.takeIf { it.downloadState == DownloadStateEnum.DOWNLOADING } ?: return part.delete()
        finishedDownloads.fail(episode, reason, isRunning = true)
    }

    private suspend fun onNoConnection(download: Running, episode: EpisodeEntity, part: PartFile, result: DownloadResult.NoConnection, storedBefore: Long) {
        // These say something about the server, whatever Android thinks of the connection
        val isAboutServer = !result.hadAnswer && (result.lookup == Lookup.BLOCKED || result.error is ConnectException && result.error.message.orEmpty().contains("ECONNREFUSED"))
        val isLost = if (isAboutServer) !networks.hasInternet() else isConnectionLost(download)
        when {
            download.order == Order.FORGET -> part.delete()
            download.order != Order.NONE -> Unit   // stopped while Android was looking at the connection
            isLost -> waitForConnection(episode.id)
            // The server could not be reached at all, so trying again in a moment is of no use
            !result.hadAnswer -> fail(episode.id, part, FailureReasons.forNoAnswer(result.error, result.host, result.lookup), keepPart = true)
            else -> {
                val hasMore = download.transfer.canContinue && (part.readInfo()?.stored ?: 0) > storedBefore
                val attempts = if (hasMore) 1 else (episodeDao.getEpisodeById(episode.id)?.downloadAttempts ?: 0) + 1
                if (attempts > MAX_ATTEMPTS) return fail(episode.id, part, FailureReasons.CONNECTION_LOST, keepPart = true)
                AppLog.i(TAG, "episode=${episode.id} lost its connection, attempt $attempts")
                episodeDao.setDownloadRetry(episode.id, attempts, System.currentTimeMillis() + (firstRetryMs shl (attempts - 1)))
            }
        }
    }

    /** Nothing arrived for too long. */
    private suspend fun onSilence(download: Running, episodeId: Long, part: PartFile) {
        val isLost = isConnectionLost(download)
        when {
            download.order == Order.FORGET -> part.delete()
            download.order == Order.PAUSE -> Unit   // the runner stops; the next one looks again
            isLost -> waitForConnection(episodeId)
            else -> fail(episodeId, part, FailureReasons.forSilence(download.transfer.host), keepPart = true)
        }
    }

    private suspend fun isConnectionLost(download: Running): Boolean {
        download.stage = Stage.STARTING   // not watched for progress meanwhile
        val received = running.values.filter { it !== download }.associateWith { it.transfer.bytes }
        return networks.isConnectionLost(download.network) {
            // The runner waits for this download when it pauses, so the question ends then
            download.order == Order.FORGET || download.order == Order.PAUSE || received.any { (other, bytes) -> other.transfer.bytes > bytes }
        }
    }

    private suspend fun waitForConnection(episodeId: Long) {
        AppLog.i(TAG, "episode=$episodeId waits, the phone has no working connection")
        turnsTaken -= episodeId
        episodeDao.setDownloadRetry(episodeId, attempts = 0, retryAt = null)
        delay(500)   // a network that comes and goes must not keep the phone busy
    }

    /**
     * Brings the files of unfinished downloads in line with the database. Run at app start and with the global cleanup.
     * A complete file that moved to its place just before the app was killed is recorded.
     */
    suspend fun tidy() = withContext(Dispatchers.IO) {
        val parts = PartFile.all(partsFolder).filter { it.episodeId !in running }
        if (parts.isEmpty()) return@withContext
        val claimed = episodeDao.getClaims().map { it.id }.toSet()
        val failed = episodeDao.getFailedDownloadIds().toSet()
        for (part in parts) {
            val finished = part.finishedFile()
            when {
                part.episodeId in running -> Unit
                part.episodeId in claimed -> if (finished != null) {
                    episodeDao.getEpisodeById(part.episodeId)?.let { finishedDownloads.record(it, finished) }
                    part.delete()
                }
                // The next attempt can go on from it
                part.episodeId in failed && part.lastChanged > System.currentTimeMillis() - KEEP_PARTS_MS -> Unit
                else -> part.delete()
            }
        }
    }
}
