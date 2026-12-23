package com.wittrplayer.app.service

import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import com.wittrplayer.app.data.local.dao.FeedDao
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.network.Connection
import com.wittrplayer.app.data.network.FeedHttpException
import com.wittrplayer.app.data.network.currentConnection
import com.wittrplayer.app.data.network.hasWorkingInternet
import com.wittrplayer.app.data.repository.DownloadRepository
import com.wittrplayer.app.data.repository.FeedRepository
import com.wittrplayer.app.data.repository.FeedRetryPolicy
import com.wittrplayer.app.data.repository.ImportStatus
import com.wittrplayer.app.data.settings.NotificationSetting
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue

private const val TAG = "WP.Worker"

/**
 * Refreshes one feed (or all feeds) and enforces post-update cleanup rules.
 *
 * Input data keys:
 *   [KEY_FEED_ID] Long — single feed id, [ALL_FEEDS] to refresh every feed, or [NEW_FEEDS] for those that never loaded,
 *       after an import. [ImportStatus] then gets the result of each.
 *   [KEY_IS_MANUAL] Boolean — true when triggered by the user, who is then told when downloads wait
 *       for Wi-Fi. The download limits are the same for manual and scheduled refreshes.
 *   [KEY_FAILED_AT] Long — set on a retry: when the refresh of this feed failed. A feed that fails gets its own
 *       retry ([FeedRetryPolicy]), so this worker reports success and the other feeds are not fetched again.
 *
 * Step order is MANDATORY (CLAUDE.md rule #8, §9):
 *   1–4  Fetch + parse RSS, dedup, upsert episodes, archive removed
 *   5–6  Enforce the age and keep limits, inside autoDownloadNewEpisodes
 *   7    Start automatic downloads, also inside autoDownloadNewEpisodes
 *   8    Add to My Episodes: done by FinishedDownloads once an episode is downloaded (§7.5)
 *   9    Notify about new episodes, once for all feeds. Not after a refresh by the user, who is looking at the app.
 *
 * NOTE: Step 6 must never delete episode rows, as that destroys play history and starred state.
 * Retention is handled in DownloadRepositoryImpl.autoDownloadNewEpisodes() via soft-delete
 * (file removed, downloadState = DELETED, record kept) — cleanup runs before download per rule #8.
 */
@HiltWorker
class FeedUpdateWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val feedRepository: FeedRepository,
    private val downloadRepository: DownloadRepository,
    private val feedDao: FeedDao,
    private val feedUpdateScheduler: FeedUpdateScheduler,
    private val notifications: UserNotifications,
    private val importStatus: ImportStatus
) : CoroutineWorker(context, params) {

    companion object {
        const val KEY_FEED_ID  = "feed_id"
        const val KEY_IS_MANUAL = "is_manual"
        const val KEY_FAILED_AT = "failed_at"
        const val ALL_FEEDS    = -1L
        const val NEW_FEEDS    = -2L
        private const val NOTIFICATION_ID = 2002
    }

    /**
     * Needed by the refresh right after subscribing, which is expedited. Below Android 12 WorkManager runs that as a
     * foreground service with this notification, and the work fails without it.
     */
    override suspend fun getForegroundInfo(): ForegroundInfo {
        val notification = NotificationCompat.Builder(applicationContext, PlaybackNotificationManager.UPDATE_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Updating podcasts")
            .setOngoing(true)
            .build()
        return ForegroundInfo(NOTIFICATION_ID, notification)   // the type is only needed from Android 14
    }

    /** What step 9 reports. Feeds are refreshed in parallel. */
    private val newEpisodes = ConcurrentLinkedQueue<NewEpisodes>()

    override suspend fun doWork(): Result {
        val feedId   = inputData.getLong(KEY_FEED_ID, ALL_FEEDS)
        val isManual = inputData.getBoolean(KEY_IS_MANUAL, false)
        val failedAt = inputData.getLong(KEY_FAILED_AT, 0L)
        return try {
            if (failedAt > 0L) return retryFeed(feedId, failedAt)
            if (feedId == ALL_FEEDS || feedId == NEW_FEEDS) {
                val feeds = feedDao.getAllFeedsList().filter { feedId == ALL_FEEDS || (it.lastUpdated == 0L && !it.isVirtualFeed) }
                if (feedId == NEW_FEEDS) importStatus.start(feeds.size)
                // Parallel refresh — each feed has its own per-feed Mutex inside refreshFeed(),
                // so concurrent processing of different feeds is safe. Semaphore caps at 6
                // to avoid saturating the network and SQLite connection pool simultaneously.
                val semaphore = Semaphore(6)
                coroutineScope {
                    feeds.map { feed ->
                        async {
                            var isReported = feedId != NEW_FEEDS
                            suspend fun report(problem: String?) {
                                if (!isReported) importStatus.add(feed, feedDao.getFeedById(feed.id), problem)
                                isReported = true
                            }
                            // Isolate per-feed failures — one bad feed (malformed URL,
                            // server error, DB exception) must not cancel the entire
                            // batch via awaitAll(). Log and continue with other feeds.
                            logErrors(TAG, "Updating feed ${feed.id} '${feed.title}'") {
                                processFeed(feed.id, isManual, semaphore) { error -> report(error?.let(::reasonFor)) }
                            }
                            // Every podcast needs a result, or the import never ends. This one was merged into another
                            // before it was its turn, or something unexpected went wrong.
                            if (!isReported) report(if (feedDao.getFeedById(feed.id) == null) null else FailureReasons.forFeed(IllegalStateException()))
                        }
                    }.awaitAll()
                }
            } else {
                processFeed(feedId, isManual)
            }
            if (!isManual) notifications.newEpisodes(newEpisodes.toList())
            Result.success()
        } catch (e: CancellationException) {
            throw e   // WorkManager stopped the work and decides itself whether to run it again
        } catch (e: Exception) {
            AppLog.e(TAG, "Feed update failed, attempt $runAttemptCount", e)
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }

    private suspend fun retryFeed(feedId: Long, failedAt: Long): Result {
        val feed = feedDao.getFeedById(feedId) ?: return Result.success()   // unsubscribed
        if (feed.lastUpdated >= failedAt) return Result.success()           // another update worked in the meantime
        val error = refreshAndDownload(feed, isManual = false) ?: run {
            notifications.newEpisodes(newEpisodes.toList())
            return Result.success()
        }
        val lastRetry = runAttemptCount + 1 >= FeedRetryPolicy.MAX_RETRIES
        if (!lastRetry && FeedRetryPolicy.shouldRetry(feed, error, System.currentTimeMillis())) return Result.retry()
        reportFailure(feed, error)
        return Result.failure()
    }

    private suspend fun processFeed(
        feedId: Long, isManual: Boolean, limit: Semaphore = Semaphore(1), onRefreshed: suspend (Throwable?) -> Unit = {}
    ) {
        val feed = feedDao.getFeedById(feedId) ?: run {
            AppLog.w(TAG, "processFeed: feed $feedId not found — skipping")
            return
        }
        val error = refreshAndDownload(feed, isManual, limit, onRefreshed) ?: return
        val now = System.currentTimeMillis()
        if (FeedRetryPolicy.shouldRetry(feed, error, now)) {
            // A passing problem is worth telling only when the user waits for the result, or has no episodes to look at
            if (isManual || feed.lastUpdated == 0L) feedDao.recordUpdateProblem(feedId, reasonFor(error))
            feedUpdateScheduler.scheduleRetry(feedId, now)
        } else reportFailure(feed, error)
    }

    /**
     * Only once no retry follows. The podcast then shows the reason, and the notification comes once until the feed works
     * again. A dead feed would else be reported all day.
     */
    private suspend fun reportFailure(feed: FeedEntity, error: Throwable) {
        val reason = reasonFor(error)
        feedDao.recordUpdateProblem(feed.id, reason)
        if (reason == FailureReasons.NO_CONNECTION) return
        val isNew = feedDao.markUpdateFailed(feed.id) > 0
        if (isNew && notifications.isOn(NotificationSetting.FEED_UPDATE_FAILED)) notifications.feedUpdateFailed(feed.title, reason)
    }

    private fun reasonFor(error: Throwable): String {
        val isOffline = error is IOException && error !is FeedHttpException && applicationContext.currentConnection() == Connection.NONE
        return if (isOffline) FailureReasons.NO_CONNECTION else FailureReasons.forFeed(error, applicationContext.hasWorkingInternet())
    }

    /**
     * Runs all steps for one feed. Returns why the refresh failed, or null when it worked.
     *
     * @param limit how many feeds are fetched at once. Starting downloads does not count: a slow server of one episode
     *              must not hold up the other feeds.
     * @param onRefreshed called with the result, before any download starts
     */
    private suspend fun refreshAndDownload(
        feed: FeedEntity, isManual: Boolean, limit: Semaphore = Semaphore(1), onRefreshed: suspend (Throwable?) -> Unit = {}
    ): Throwable? {
        val feedId = feed.id

        // ── Virtual folder feeds: scan for new audio files, skip RSS fetch ───
        if (feed.isVirtualFeed) {
            feedRepository.scanFolderFeed(feedId)
                .onFailure { AppLog.w(TAG, "The folder of feed $feedId cannot be read", it) }
            return null
        }

        // ── Steps 1–4: Fetch, parse, dedup, upsert, archive ─────────────────
        val refreshResult = limit.withPermit { feedRepository.refreshFeed(feedId) }
        refreshResult.getOrNull()?.let(newEpisodes::add)
        onRefreshed(refreshResult.exceptionOrNull())

        // ── Steps 5–7: Cleanup THEN auto-download (mandatory order, rule #8) ─
        // G8: only run cleanup + download when the RSS fetch actually succeeded.
        // Running cleanup on a stale snapshot (fetch failed, no new episodes) risks
        // deleting valid downloads without replacing them. Mirrors FeedDetailViewModel.refresh().
        if (refreshResult.isSuccess) {
            downloadRepository.autoDownloadNewEpisodes(feedId, isManualRefresh = isManual)
        } else {
            AppLog.w(TAG, "Updating feed $feedId '${feed.title}' failed: ${refreshResult.exceptionOrNull()}")
        }

        return refreshResult.exceptionOrNull()
    }
}
