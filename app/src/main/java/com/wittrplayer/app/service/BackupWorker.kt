package com.wittrplayer.app.service

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import com.wittrplayer.app.data.backup.BackupException
import com.wittrplayer.app.data.backup.BackupManager
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.data.settings.isAutoBackupOn

/**
 * Makes the automatic backups that are due. When that fails for good, a notification and the Backup & Restore screen say
 * why. The notification comes once, until a backup succeeds again.
 */
@HiltWorker
class BackupWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val backups: BackupManager,
    private val dataStore: DataStore<Preferences>,
    private val notifications: UserNotifications
) : CoroutineWorker(context, params) {

    companion object {
        /** True leaves backups that exist alone, whatever their age. */
        const val KEY_ONLY_MISSING = "only_missing"
    }

    override suspend fun doWork(): Result = try {
        if (dataStore.data.first().isAutoBackupOn) {
            backups.backUp(onlyMissing = inputData.getBoolean(KEY_ONLY_MISSING, false))
        } else {
            backups.deliverUpdateBackup()
        }
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.e("WP.Backup", "Automatic backup failed, attempt $runAttemptCount", e)
        if (e !is BackupException && runAttemptCount < 3) {
            Result.retry()
        } else {
            val reason = (e as? BackupException)?.message ?: "The backup could not be made. The earlier one is still there."
            val isNew = dataStore.data.first()[AppSettings.AUTO_BACKUP_ERROR] != reason
            dataStore.edit { it[AppSettings.AUTO_BACKUP_ERROR] = reason }
            if (isNew) notifications.backupFailed(reason)
            Result.failure()   // the next one still runs on schedule
        }
    }
}
