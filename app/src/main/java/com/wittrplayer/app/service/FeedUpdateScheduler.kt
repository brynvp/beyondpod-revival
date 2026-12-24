package com.wittrplayer.app.service

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OutOfQuotaPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import androidx.work.await
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withTimeoutOrNull
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.repository.FeedRetryPolicy
import com.wittrplayer.app.data.settings.AppSettings
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/**
 * The only place that schedules the periodic [FeedUpdateWorker] and its retries, so every caller uses the same interval and
 * network constraint. Cleanup and auto-download run inside that worker, so they depend on this schedule too.
 */
class FeedUpdateScheduler @Inject constructor(
    private val workManager: WorkManager,
    private val dataStore: DataStore<Preferences>
) {
    companion object {
        const val WORK_NAME = "feed_update_periodic"

        /** The update of all podcasts that the user asks for, from any screen. One name, so two of them never run side by side. */
        const val REFRESH_ALL = "refresh_all_feeds"
    }

    /** Schedules updates if they are not scheduled yet. Safe to call on every app start. */
    suspend fun ensureScheduled() = schedule(ExistingPeriodicWorkPolicy.KEEP)

    /** Applies the current update settings to the schedule. Call after changing one of them. */
    suspend fun applySettings() = schedule(ExistingPeriodicWorkPolicy.UPDATE)

    /**
     * Tries one feed again later, after a refresh failed. Other feeds are not fetched again. A newer failure replaces
     * a retry that is still waiting, so a feed never has more than one. [FeedRetryPolicy] decides when to call this.
     */
    suspend fun scheduleRetry(feedId: Long, failedAt: Long) {
        val request = OneTimeWorkRequestBuilder<FeedUpdateWorker>()
            .setConstraints(networkConstraints(dataStore.data.first()))
            .setInitialDelay(FeedRetryPolicy.FIRST_DELAY_MINUTES, TimeUnit.MINUTES)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, FeedRetryPolicy.BACKOFF_MINUTES, TimeUnit.MINUTES)
            .setInputData(workDataOf(FeedUpdateWorker.KEY_FEED_ID to feedId, FeedUpdateWorker.KEY_FAILED_AT to failedAt))
            .build()
        workManager.enqueueUniqueWork("retry_feed_$feedId", ExistingWorkPolicy.REPLACE, request)
    }

    /**
     * Fetches a new subscription and downloads its first episodes, as the settings say. Every way to subscribe calls this.
     *
     * @param isManual the user just subscribed, so they are told when the download has to wait for Wi-Fi
     */
    fun startNewFeed(feedId: Long, isManual: Boolean = true) {
        val request = OneTimeWorkRequestBuilder<FeedUpdateWorker>()
            .setInputData(workDataOf(FeedUpdateWorker.KEY_FEED_ID to feedId, FeedUpdateWorker.KEY_IS_MANUAL to isManual))
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        workManager.enqueueUniqueWork("subscribe_refresh_$feedId", ExistingWorkPolicy.KEEP, request)
    }

    /**
     * The user wants this feed now. Ends when it is stored or has failed; the work itself goes on, with the downloads.
     * KEEP: when it is being refreshed already, that one goes on.
     *
     * @param feed follows the row of this feed
     */
    suspend fun refreshByHand(feedId: Long, feed: Flow<FeedEntity?>) {
        val name = "refresh_feed_$feedId"
        val startedAt = System.currentTimeMillis()
        val request = OneTimeWorkRequestBuilder<FeedUpdateWorker>()
            .setInputData(workDataOf(FeedUpdateWorker.KEY_FEED_ID to feedId, FeedUpdateWorker.KEY_IS_MANUAL to true))
            .build()
        workManager.enqueueUniqueWork(name, ExistingWorkPolicy.KEEP, request).await()
        withTimeoutOrNull(60_000) {
            merge(
                workManager.getWorkInfosForUniqueWorkFlow(name).filter { work -> work.isNotEmpty() && work.all { it.state.isFinished } },
                feed.filter { it == null || it.lastUpdated >= startedAt }
            ).first()
        }
    }

    private fun networkConstraints(prefs: Preferences): Constraints {
        val wifiOnly = prefs[AppSettings.UPDATE_ON_WIFI_ONLY] ?: false
        return Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()
    }

    private suspend fun schedule(policy: ExistingPeriodicWorkPolicy) {
        val prefs = dataStore.data.first()
        if (prefs[AppSettings.AUTO_UPDATE_ENABLED] == false) {
            workManager.cancelUniqueWork(WORK_NAME)
            return
        }
        val hours = (prefs[AppSettings.UPDATE_INTERVAL_HOURS] ?: 4).toLong()
        val request = PeriodicWorkRequestBuilder<FeedUpdateWorker>(hours, TimeUnit.HOURS)
            .setConstraints(networkConstraints(prefs))
            .setInputData(workDataOf(FeedUpdateWorker.KEY_FEED_ID to FeedUpdateWorker.ALL_FEEDS))
            .build()
        workManager.enqueueUniquePeriodicWork(WORK_NAME, policy, request)
    }
}
