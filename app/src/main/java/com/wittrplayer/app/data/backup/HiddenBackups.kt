package com.wittrplayer.app.data.backup

import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.service.BackupScheduler
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/**
 * After a reinstall, Android hides the automatic backups of the earlier installation in Download. The first start looks for
 * them once, before any automatic backup is made, and then offers to open the folder with the folder picker. With that
 * access the app sees, restores and replaces those files instead of writing copies called "... (1)" next to them.
 *
 * Automatic backups wait for the answer ([BackupScheduler] checks [AppSettings.BACKUP_ACCESS_OFFER]).
 */
class HiddenBackups @Inject constructor(
    private val dataStore: DataStore<Preferences>,
    private val storage: BackupStorage,
    private val backupManager: BackupManager,
    private val backupScheduler: BackupScheduler
) {
    /** True while the offer waits for an answer. */
    val offer: Flow<Boolean> = dataStore.data.map { it[AppSettings.BACKUP_ACCESS_OFFER] == true }

    /** Call at app start, before automatic backups are scheduled. Looks only on the first start. */
    suspend fun checkOnFirstStart() {
        val prefs = dataStore.data.first()
        if (prefs[AppSettings.BACKUP_ACCESS_CHECKED] == true) return
        val hidden = runCatching { storage.hasHiddenBackups(prefs) }.getOrDefault(false)
        dataStore.edit {
            it[AppSettings.BACKUP_ACCESS_CHECKED] = true
            if (hidden) it[AppSettings.BACKUP_ACCESS_OFFER] = true
        }
    }

    /** The user picked [folder], or said no when it is null. Either way the offer is over and automatic backups start. */
    suspend fun answer(folder: Uri?) {
        try {
            if (folder != null) backupManager.useFolder(folder)
        } finally {
            dataStore.edit { it.remove(AppSettings.BACKUP_ACCESS_OFFER) }
            backupScheduler.schedule()
        }
    }
}
