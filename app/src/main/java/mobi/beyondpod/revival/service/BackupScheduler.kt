package mobi.beyondpod.revival.service

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.flow.first
import mobi.beyondpod.revival.data.settings.AppSettings
import mobi.beyondpod.revival.data.settings.autoBackupDays
import mobi.beyondpod.revival.data.settings.isAutoBackupOn
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/** The only place that schedules automatic backups. */
class BackupScheduler @Inject constructor(
    private val workManager: WorkManager,
    private val dataStore: DataStore<Preferences>
) {
    companion object {
        const val WORK_NAME = "automatic_backup"
    }

    /** Schedules backups if they are on and not scheduled yet. Safe to call on every app start. */
    suspend fun ensureScheduled() = schedule(ExistingPeriodicWorkPolicy.KEEP)

    /** Applies the current settings. Call it after changing one of them. */
    suspend fun applySettings() = schedule(ExistingPeriodicWorkPolicy.UPDATE)

    /** Applies the settings after the folder changed: the new one gets a backup right away. */
    suspend fun startAgain() = schedule(ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE)

    private suspend fun schedule(policy: ExistingPeriodicWorkPolicy) {
        val prefs = dataStore.data.first()
        if (!prefs.isAutoBackupOn) {
            workManager.cancelUniqueWork(WORK_NAME)
            return
        }
        // The first one right away, unless there is a recent one: switching it off and on makes no extra copy
        val period = TimeUnit.DAYS.toMillis(prefs.autoBackupDays.toLong())
        val sinceLast = System.currentTimeMillis() - (prefs[AppSettings.AUTO_BACKUP_LAST] ?: 0L)
        val request = PeriodicWorkRequestBuilder<BackupWorker>(period, TimeUnit.MILLISECONDS)
            .setInitialDelay((period - sinceLast).coerceIn(0L, period), TimeUnit.MILLISECONDS)
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
            .build()
        workManager.enqueueUniquePeriodicWork(WORK_NAME, policy, request)
    }
}
