package mobi.beyondpod.revival.service

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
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
import mobi.beyondpod.revival.data.local.dao.FeedDao
import mobi.beyondpod.revival.data.local.entity.FeedEntity
import mobi.beyondpod.revival.data.repository.DownloadRepository
import mobi.beyondpod.revival.data.repository.FeedRepository
import mobi.beyondpod.revival.data.repository.FeedRetryPolicy

private const val TAG = "BP.Worker"

/**
 * Refreshes one feed (or all feeds) and enforces post-update cleanup rules.
 *
 * Input data keys:
 *   [KEY_FEED_ID] Long — single feed id, or [ALL_FEEDS] to refresh every feed.
 *   [KEY_IS_MANUAL] Boolean — true when triggered by the user, who is then told when downloads wait
 *       for Wi-Fi. The download limits are the same for manual and scheduled refreshes.
 *   [KEY_FAILED_AT] Long — set on a retry: when the refresh of this feed failed. A feed that fails gets its own
 *       retry ([FeedRetryPolicy]), so this worker reports success and the other feeds are not fetched again.
 *
 * Step order is MANDATORY (CLAUDE.md rule #8, §9):
 *   1–4  Fetch + parse RSS, dedup, upsert episodes, archive removed   ← Phase 7 wires SAX parser
 *   5    Enforce maxTrackAgeDays                                        ← Phase 7 DAO query
 *   6    Enforce maxEpisodesToKeep — handled inside autoDownloadNewEpisodes (soft delete, rule #8)
 *   7    Trigger auto-download (includes cleanup-before-download)       ← LIVE
 *   8    Auto-add to My Episodes                                        ← Phase 4 stub
 *   9    New-episode notification                                       ← Phase 4 stub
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
    private val feedUpdateScheduler: FeedUpdateScheduler
) : CoroutineWorker(context, params) {

    companion object {
        const val KEY_FEED_ID  = "feed_id"
        const val KEY_IS_MANUAL = "is_manual"
        const val KEY_FAILED_AT = "failed_at"
        const val ALL_FEEDS    = -1L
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
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    override suspend fun doWork(): Result {
        val feedId   = inputData.getLong(KEY_FEED_ID, ALL_FEEDS)
        val isManual = inputData.getBoolean(KEY_IS_MANUAL, false)
        val failedAt = inputData.getLong(KEY_FAILED_AT, 0L)
        return try {
            if (failedAt > 0L) return retryFeed(feedId, failedAt)
            if (feedId == ALL_FEEDS) {
                // Clear any stale lastUpdateFailed flags left by the old worker bug before
                // processing feeds — ensures the warning icon only fires on real failures.
                feedDao.clearAllUpdateFailedFlags()
                val feeds = feedDao.getAllFeedsList()
                // Parallel refresh — each feed has its own per-feed Mutex inside refreshFeed(),
                // so concurrent processing of different feeds is safe. Semaphore caps at 6
                // to avoid saturating the network and SQLite connection pool simultaneously.
                val semaphore = Semaphore(6)
                coroutineScope {
                    feeds.map { feed ->
                        async {
                            semaphore.withPermit {
                                // Isolate per-feed failures — one bad feed (malformed URL,
                                // server error, DB exception) must not cancel the entire
                                // batch via awaitAll(). Log and continue with other feeds.
                                logErrors(TAG, "Updating feed ${feed.id} '${feed.title}'") {
                                    processFeed(feed.id, isManual)
                                }
                            }
                        }
                    }.awaitAll()
                }
            } else {
                processFeed(feedId, isManual)
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e   // WorkManager stopped the work and decides itself whether to run it again
        } catch (e: Exception) {
            Log.e(TAG, "Feed update failed, attempt $runAttemptCount", e)
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }

    private suspend fun retryFeed(feedId: Long, failedAt: Long): Result {
        val feed = feedDao.getFeedById(feedId) ?: return Result.success()   // unsubscribed
        if (feed.lastUpdated >= failedAt) return Result.success()           // another update worked in the meantime
        val error = refreshAndDownload(feed, isManual = false) ?: return Result.success()
        val lastRetry = runAttemptCount + 1 >= FeedRetryPolicy.MAX_RETRIES
        return if (!lastRetry && FeedRetryPolicy.shouldRetry(feed, error, System.currentTimeMillis())) Result.retry()
               else Result.failure()
    }

    private suspend fun processFeed(feedId: Long, isManual: Boolean) {
        val feed = feedDao.getFeedById(feedId) ?: run {
            Log.w(TAG, "processFeed: feed $feedId not found — skipping")
            return
        }
        val error = refreshAndDownload(feed, isManual) ?: return
        val now = System.currentTimeMillis()
        if (FeedRetryPolicy.shouldRetry(feed, error, now)) feedUpdateScheduler.scheduleRetry(feedId, now)
    }

    /** Runs all steps for one feed. Returns why the refresh failed, or null when it worked. */
    private suspend fun refreshAndDownload(feed: FeedEntity, isManual: Boolean): Throwable? {
        val feedId = feed.id
        Log.d(TAG, "processFeed START feed=$feedId '${feed.title}' manual=$isManual virtual=${feed.isVirtualFeed}")

        // ── Virtual folder feeds: scan for new audio files, skip RSS fetch ───
        if (feed.isVirtualFeed) {
            feedRepository.scanFolderFeed(feedId)
                .onFailure { /* silent — folder may have been moved or permission revoked */ }
            return null
        }

        // ── Steps 1–4: Fetch, parse, dedup, upsert, archive ─────────────────
        // markFailure=false: background failures are transient — don't stamp lastUpdateFailed=true
        // on every feed when the device is briefly offline. The warning icon is only meaningful
        // for manual pull-to-refresh failures (FeedDetailViewModel.refresh uses the default true).
        val refreshResult = feedRepository.refreshFeed(feedId, markFailure = false)
        Log.d(TAG, "processFeed REFRESH feed=$feedId '${feed.title}' success=${refreshResult.isSuccess}" +
            if (refreshResult.isFailure) " err=${refreshResult.exceptionOrNull()?.message}" else "")

        // ── Step 5: Enforce maxTrackAgeDays ─────────────────────────────────
        // Full age-based cleanup requires a DAO query keyed on pubDate + maxTrackAgeDays.
        // Wired in Phase 7 alongside the RSS parser. isProtected veto applies.

        // ── Steps 6+7: Cleanup THEN auto-download (mandatory order, rule #8) ─
        // G8: only run cleanup + download when the RSS fetch actually succeeded.
        // Running cleanup on a stale snapshot (fetch failed, no new episodes) risks
        // deleting valid downloads without replacing them. Mirrors FeedDetailViewModel.refresh().
        if (refreshResult.isSuccess) {
            Log.d(TAG, "processFeed DOWNLOAD feed=$feedId '${feed.title}'")
            downloadRepository.autoDownloadNewEpisodes(feedId, isManualRefresh = isManual)
        } else {
            Log.w(TAG, "processFeed SKIP-DOWNLOAD feed=$feedId '${feed.title}' — refresh failed")
        }

        // ── Step 8: Auto-add to My Episodes (Phase 4 stub) ──────────────────
        // ── Step 9: New-episode notification  (Phase 4 stub) ────────────────
        Log.d(TAG, "processFeed DONE feed=$feedId '${feed.title}'")
        return refreshResult.exceptionOrNull()
    }
}
