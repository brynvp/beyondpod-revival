package com.wittrplayer.app.ui.startup

import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wittrplayer.app.data.backup.BackupManager
import com.wittrplayer.app.data.backup.BackupStorage
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.service.logErrors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

private const val TAG = "WP.Backup"

/**
 * After a reinstall, Android hides the automatic backups of the earlier installation in Download. On the first start
 * this offers, once, to pick that folder, so that the app can see, restore and keep replacing those files instead of
 * writing copies called "... (1)" next to them.
 */
@HiltViewModel
class BackupAccessViewModel @Inject constructor(
    private val dataStore: DataStore<Preferences>,
    private val storage: BackupStorage,
    private val backupManager: BackupManager
) : ViewModel() {

    private val _offer = MutableStateFlow(false)
    val offer: StateFlow<Boolean> = _offer

    init {
        viewModelScope.launch(Dispatchers.IO) {
            logErrors(TAG, "Looking for hidden backups") {
                val prefs = dataStore.data.first()
                if (prefs[AppSettings.BACKUP_ACCESS_CHECKED] == true) return@logErrors
                val hidden = storage.hasHiddenBackups(prefs)
                dataStore.edit { it[AppSettings.BACKUP_ACCESS_CHECKED] = true }
                _offer.value = hidden
            }
        }
    }

    fun folderPicked(uri: Uri?) {
        _offer.value = false
        if (uri == null) return
        viewModelScope.launch { logErrors(TAG, "Using the folder of earlier backups") { backupManager.useFolder(uri) } }
    }

    fun dismiss() {
        _offer.value = false
    }
}
