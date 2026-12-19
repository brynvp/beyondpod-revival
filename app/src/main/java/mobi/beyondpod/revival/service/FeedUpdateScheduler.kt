package mobi.beyondpod.revival.service

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.flow.first
import mobi.beyondpod.revival.data.settings.AppSettings
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/**
 * The only place that schedules the periodic [FeedUpdateWorker], so every caller uses the same interval and
 * network constraint. Cleanup and auto-download run inside that worker, so they depend on this schedule too.
 */
class FeedUpdateScheduler @Inject constructor(
    private val workManager: WorkManager,
    private val dataStore: DataStore<Preferences>
) {
    companion object {
        const val WORK_NAME = "feed_update_periodic"
    }

    /** Schedules updates if they are not scheduled yet. Safe to call on every app start. */
    suspend fun ensureScheduled() = schedule(ExistingPeriodicWorkPolicy.KEEP)

    /** Applies the current update settings to the schedule. Call after changing one of them. */
    suspend fun applySettings() = schedule(ExistingPeriodicWorkPolicy.UPDATE)

    private suspend fun schedule(policy: ExistingPeriodicWorkPolicy) {
        val prefs = dataStore.data.first()
        if (prefs[AppSettings.AUTO_UPDATE_ENABLED] == false) {
            workManager.cancelUniqueWork(WORK_NAME)
            return
        }
        val hours = (prefs[AppSettings.UPDATE_INTERVAL_HOURS] ?: 4).toLong()
        val wifiOnly = prefs[AppSettings.UPDATE_ON_WIFI_ONLY] ?: false
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<FeedUpdateWorker>(hours, TimeUnit.HOURS)
            .setConstraints(constraints)
            .setInputData(workDataOf(FeedUpdateWorker.KEY_FEED_ID to FeedUpdateWorker.ALL_FEEDS))
            .build()
        workManager.enqueueUniquePeriodicWork(WORK_NAME, policy, request)
    }
}
