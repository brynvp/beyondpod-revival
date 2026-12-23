package com.wittrplayer.app.ui.startup

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wittrplayer.app.data.backup.BackupManager
import com.wittrplayer.app.data.backup.BackupStorage
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.data.settings.isAutoBackupOn
import com.wittrplayer.app.service.BackupScheduler
import com.wittrplayer.app.service.logErrors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What the app says about backups when it starts, apart from [BackupAccessOffer]. */
@HiltViewModel
class BackupNoticesViewModel @Inject constructor(
    private val dataStore: DataStore<Preferences>,
    private val backups: BackupManager,
    private val scheduler: BackupScheduler,
    private val storage: BackupStorage
) : ViewModel() {

    /** Android 8 and 9: true until the user has answered the question about access to Download. */
    val asksForDownload: StateFlow<Boolean> = dataStore.data.map { prefs ->
        !storage.hasDownloadAccess && prefs.isAutoBackupOn &&
            prefs[AppSettings.AUTO_BACKUP_FOLDER] == null && prefs[AppSettings.DOWNLOAD_ACCESS_ASKED] != true
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Why there is no backup from before the last update, until the user has read it. */
    val updateProblem: StateFlow<String?> = dataStore.data.map { it[AppSettings.UPDATE_BACKUP_PROBLEM] }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun answerDownload(isGranted: Boolean) {
        viewModelScope.launch {
            dataStore.edit { it[AppSettings.DOWNLOAD_ACCESS_ASKED] = true }
            if (!isGranted) return@launch
            logErrors("WP.Backup", "Moving the backups to Download") { backups.moveToDownload() }
            scheduler.schedule()
        }
    }

    fun updateProblemRead() {
        viewModelScope.launch { dataStore.edit { it.remove(AppSettings.UPDATE_BACKUP_PROBLEM) } }
    }
}

/** Shown once, on Android 8 and 9. Newer versions let the app write its backups to Download without asking. */
@Composable
fun DownloadAccessOffer(viewModel: BackupNoticesViewModel = hiltViewModel()) {
    val isAsking by viewModel.asksForDownload.collectAsState()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), viewModel::answerDownload)
    if (!isAsking) return
    AlertDialog(
        onDismissRequest = { viewModel.answerDownload(false) },
        title = { Text("Keep backups in Download?") },
        text = {
            Text(
                "The app backs up your podcasts automatically, but Android deletes those backups when you uninstall the app. " +
                    "With access to storage they go to ${BackupStorage.DEFAULT_FOLDER} and stay there. Backups from an " +
                    "earlier installation show up as well."
            )
        },
        confirmButton = {
            TextButton(onClick = { launcher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) }) { Text("Continue") }
        },
        dismissButton = { TextButton(onClick = { viewModel.answerDownload(false) }) { Text("Not now") } }
    )
}

/** Shown at the first launch after an update whose backup failed, and at every later one until the user has read it. */
@Composable
fun UpdateBackupNotice(onOpenBackups: () -> Unit, viewModel: BackupNoticesViewModel = hiltViewModel()) {
    val problem by viewModel.updateProblem.collectAsState()
    if (problem == null) return
    AlertDialog(
        onDismissRequest = {},   // it matters enough to be answered
        title = { Text("No backup from before the update") },
        text = {
            Text(
                "This version changed the app's database. The backup that the app makes before that failed, because $problem. " +
                    "So you cannot go back to how it was before the update.\n\nIf your podcasts look right, make a new backup " +
                    "now. If something is missing, restore an earlier backup instead."
            )
        },
        confirmButton = {
            TextButton(onClick = {
                viewModel.updateProblemRead()
                onOpenBackups()
            }) { Text("Backup & Restore") }
        },
        dismissButton = { TextButton(onClick = viewModel::updateProblemRead) { Text("Close") } }
    )
}
