package com.wittrplayer.app.service

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.flow.first
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.data.settings.isAutoBackupOn
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/**
 * The only place that schedules automatic backups. [com.wittrplayer.app.data.backup.BackupSlot] decides which ones are
 * due, so the work can run more often than that. A run with nothing to do is cheap.
 */
class BackupScheduler @Inject constructor(
    private val workManager: WorkManager,
    private val dataStore: DataStore<Preferences>
) {
    companion object {
        // Two, because WorkManager can wait for all of its conditions but not for one of them
        const val WHEN_CHARGING = "backup_when_charging"
        const val WHEN_IDLE = "backup_when_idle"
        const val MISSING = "backup_missing"
        private const val OLD_WORK = "automatic_backup"   // builds before this one had a single schedule
    }

    /**
     * Applies the current settings, and makes the backups that do not exist yet right away. Safe to call on every app
     * start. Call it after a change of the settings too.
     */
    suspend fun schedule() {
        workManager.cancelUniqueWork(OLD_WORK)
        val prefs = dataStore.data.first()
        // Hidden backups of an earlier installation were found: wait until the user answers, see HiddenBackups
        if (prefs[AppSettings.BACKUP_ACCESS_OFFER] == true) return
        if (!prefs.isAutoBackupOn) {
            listOf(WHEN_CHARGING, WHEN_IDLE).forEach(workManager::cancelUniqueWork)
            makeMissing()   // only stores a backup from before an update that still waits, see BackupWorker
            return
        }
        schedule(WHEN_CHARGING, Constraints.Builder().setRequiresCharging(true).build())
        schedule(WHEN_IDLE, Constraints.Builder().setRequiresDeviceIdle(true).setRequiresBatteryNotLow(true).build())
        makeMissing()
    }

    private fun makeMissing() = workManager.enqueueUniqueWork(
        MISSING, ExistingWorkPolicy.APPEND_OR_REPLACE,
        OneTimeWorkRequestBuilder<BackupWorker>().setInputData(workDataOf(BackupWorker.KEY_ONLY_MISSING to true)).build()
    )

    private fun schedule(name: String, constraints: Constraints) {
        val request = PeriodicWorkRequestBuilder<BackupWorker>(6, TimeUnit.HOURS).setConstraints(constraints).build()
        workManager.enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.KEEP, request)
    }
}
