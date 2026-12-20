package mobi.beyondpod.revival.service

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
import mobi.beyondpod.revival.data.backup.BackupException
import mobi.beyondpod.revival.data.backup.BackupManager
import mobi.beyondpod.revival.data.settings.AppSettings
import mobi.beyondpod.revival.data.settings.isAutoBackupOn

/** Makes an automatic backup. When that fails for good, a notification and the Backup & Restore screen say why. */
@HiltWorker
class BackupWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val backups: BackupManager,
    private val dataStore: DataStore<Preferences>,
    private val notifications: UserNotifications
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = try {
        if (dataStore.data.first().isAutoBackupOn) {
            backups.exportToFolder()
            dataStore.edit {
                it[AppSettings.AUTO_BACKUP_LAST] = System.currentTimeMillis()
                it.remove(AppSettings.AUTO_BACKUP_ERROR)
            }
        }
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.e("BP.Backup", "Automatic backup failed, attempt $runAttemptCount", e)
        if (e !is BackupException && runAttemptCount < 3) {
            Result.retry()
        } else {
            val reason = (e as? BackupException)?.message ?: "The backup could not be written to the folder."
            dataStore.edit { it[AppSettings.AUTO_BACKUP_ERROR] = reason }
            notifications.backupFailed(reason)
            Result.failure()   // the next one still runs on schedule
        }
    }
}
