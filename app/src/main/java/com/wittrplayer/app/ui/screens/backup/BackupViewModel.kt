package com.wittrplayer.app.ui.screens.backup

import android.content.Context
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wittrplayer.app.data.backup.BackupException
import com.wittrplayer.app.data.backup.BackupInfo
import com.wittrplayer.app.data.backup.BackupManager
import com.wittrplayer.app.data.backup.BackupSlot
import com.wittrplayer.app.data.backup.BackupStorage
import com.wittrplayer.app.data.backup.Description
import com.wittrplayer.app.data.backup.SettingsBackup
import com.wittrplayer.app.data.backup.openForWriting
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.data.settings.isAutoBackupOn
import com.wittrplayer.app.domain.usecase.feed.ExportOpmlUseCase
import com.wittrplayer.app.domain.usecase.feed.ImportOpmlUseCase
import com.wittrplayer.app.service.AppLog
import com.wittrplayer.app.service.BackupScheduler
import com.wittrplayer.app.service.FeedUpdateScheduler
import com.wittrplayer.app.service.FeedUpdateWorker
import java.io.IOException
import javax.inject.Inject

/** For a backup of which the reason to fail is not known. */
internal const val BACKUP_PROBLEM = "The backup could not be made. The earlier one is still there"

data class BackupUiState(
    val isLoading: Boolean = false,
    /** Non-null = ready for export; screen should launch CreateDocument picker. */
    val pendingOpmlExport: String? = null,
    /** Non-null = ready for export; screen should launch CreateDocument picker. */
    val pendingSettingsExport: String? = null,
    /** A backup that waits for the user to confirm the restore. */
    val restoreRequest: RestoreRequest? = null,
    /** When the last restore was done, while it can be undone. */
    val lastRestore: Long? = null,
    /** One-shot toast/snackbar message. */
    val message: String? = null
)

data class RestoreRequest(val backup: BackupInfo, val isUndo: Boolean)

data class AutoBackupState(
    val isOn: Boolean = true,
    /** The name of the folder that the user picked, or null for the one in Download. */
    val folderName: String? = null,
    /** Android 8 and 9 without access to Download: the backups are deleted together with the app. */
    val isInAppFolder: Boolean = false,
    /** Null while they are being read. */
    val saved: Map<BackupSlot, Description>? = null,
    val last: Long? = null,
    /** Why the last automatic backup failed, or null when it did not. */
    val error: String? = null
)

@HiltViewModel
class BackupViewModel @Inject constructor(
    private val importOpmlUseCase: ImportOpmlUseCase,
    private val exportOpmlUseCase: ExportOpmlUseCase,
    private val dataStore: DataStore<Preferences>,
    private val workManager: WorkManager,
    private val feedUpdateScheduler: FeedUpdateScheduler,
    private val backups: BackupManager,
    private val backupScheduler: BackupScheduler,
    storage: BackupStorage,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val _uiState = MutableStateFlow(BackupUiState())
    val uiState: StateFlow<BackupUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch { showLastRestore() }
    }

    // ── Full backup ─────────────────────────────────────────────────────────────

    /** Writes a full backup to the file the user picked. */
    fun exportBackup(uri: Uri?) {
        if (uri == null) return
        run("The backup could not be written") {
            backups.exportTo(uri)
            _uiState.update { it.copy(message = "Backup saved") }
        }
    }

    /** Checks the file that the user picked, and asks before anything is replaced. */
    fun openBackup(uri: Uri) = run("The file could not be read") {
        val backup = backups.inspect(uri)
        _uiState.update { it.copy(restoreRequest = RestoreRequest(backup, isUndo = false)) }
    }

    fun requestUndo() = run("The safety copy could not be read") {
        val backup = backups.inspectUndo() ?: throw BackupException("The last restore can no longer be undone.")
        _uiState.update { it.copy(restoreRequest = RestoreRequest(backup, isUndo = true)) }
    }

    fun confirmRestore() {
        val request = _uiState.value.restoreRequest ?: return
        _uiState.update { it.copy(restoreRequest = null) }
        run("The backup could not be restored") {
            backups.restore(request.backup)
            _uiState.update { it.copy(message = if (request.isUndo) "Your earlier data is back" else "Backup restored") }
        }
    }

    fun dismissRestore() {
        val request = _uiState.value.restoreRequest ?: return
        _uiState.update { it.copy(restoreRequest = null) }
        viewModelScope.launch { backups.forget(request.backup) }
    }

    private suspend fun showLastRestore() {
        val time = backups.lastRestoreTime()
        _uiState.update { it.copy(lastRestore = time) }
    }

    /** Runs [block] with the progress indicator. A [BackupException] says itself what went wrong. */
    private fun run(problem: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e("WP.Backup", problem, e)
                _uiState.update { it.copy(message = (e as? BackupException)?.message ?: "$problem.") }
            }
            showLastRestore()
            _uiState.update { it.copy(isLoading = false) }
        }
    }

    // ── Automatic backup ────────────────────────────────────────────────────────

    private val hasDownloadAccess = MutableStateFlow(storage.hasDownloadAccess)

    val autoBackup: StateFlow<AutoBackupState> = dataStore.data.distinctUntilChangedBy { prefs ->
        listOf(prefs.isAutoBackupOn) + SettingsBackup.THIS_DEVICE_ONLY.map { prefs[it] }   // reading the files takes a moment
    }.combine(hasDownloadAccess) { prefs, hasDownloadAccess ->
        AutoBackupState(
            isOn       = prefs.isAutoBackupOn,
            folderName = prefs[AppSettings.AUTO_BACKUP_FOLDER]?.let { backups.folderName(it) ?: "Not available" },
            isInAppFolder = prefs[AppSettings.AUTO_BACKUP_FOLDER] == null && !hasDownloadAccess,
            saved      = backups.saved(),
            last       = prefs[AppSettings.AUTO_BACKUP_LAST],
            error      = prefs[AppSettings.AUTO_BACKUP_ERROR]
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AutoBackupState())

    /** Uses the folder that the user picked, or the one in Download when [uri] is null. Backups are made there right away. */
    fun useAutoBackupFolder(uri: Uri?) = run("This folder cannot be used") {
        backups.useFolder(uri)
        backupScheduler.schedule()
    }

    /** The answer to Android's question about access to storage, on Android 8 and 9. */
    fun onDownloadAccess(isGranted: Boolean) {
        if (!isGranted) {
            _uiState.update {
                it.copy(message = "No access to storage. Allow it in Android's settings for this app, or choose a folder.")
            }
            return
        }
        run("The backups could not be moved to Download") {
            backups.moveToDownload()
            hasDownloadAccess.value = true
            backupScheduler.schedule()
        }
    }

    fun setAutoBackupOn(isOn: Boolean) {
        viewModelScope.launch {
            dataStore.edit { it[AppSettings.AUTO_BACKUP_ENABLED] = isOn }
            backupScheduler.schedule()
        }
    }

    fun backUpNow() = run(BACKUP_PROBLEM) {
        backups.backUpNow()
        _uiState.update { it.copy(message = "Backup saved") }
    }

    /** Like [openBackup], for one of the automatic backups. */
    fun openBackup(slot: BackupSlot) = run("The backup could not be read") {
        val backup = backups.inspect(slot)
        _uiState.update { it.copy(restoreRequest = RestoreRequest(backup, isUndo = false)) }
    }

    // ── OPML ────────────────────────────────────────────────────────────────────

    /** Generate OPML XML and store it as pending; screen observes and opens the file picker. */
    fun prepareOpmlExport() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            exportOpmlUseCase().fold(
                onSuccess = { xml ->
                    _uiState.update { it.copy(isLoading = false, pendingOpmlExport = xml) }
                },
                onFailure = { e ->
                    _uiState.update { it.copy(isLoading = false, message = "Export failed: ${e.message}") }
                }
            )
        }
    }

    /** Writes the prepared OPML to the file the user picked, or drops it when [uri] is null: the user cancelled. */
    fun saveOpmlExport(uri: Uri?) {
        val content = _uiState.value.pendingOpmlExport
        _uiState.update { it.copy(pendingOpmlExport = null) }
        write(uri, content)
    }

    /** Import feeds + categories from the OPML file the user picked. */
    fun importOpml(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val content = read(uri) ?: return@launch
            importOpmlUseCase(content).fold(
                onSuccess = { count ->
                    _uiState.update { it.copy(isLoading = false, message = "Imported $count feeds") }
                    if (count > 0) {
                        // Kick off an ALL_FEEDS refresh so imported feeds get their episodes,
                        // artwork, and auto-downloads populated immediately — not waiting for the
                        // next periodic sync which could be hours away.
                        val request = OneTimeWorkRequestBuilder<FeedUpdateWorker>()
                            .setInputData(workDataOf(
                                FeedUpdateWorker.KEY_FEED_ID  to FeedUpdateWorker.ALL_FEEDS,
                                FeedUpdateWorker.KEY_IS_MANUAL to true
                            ))
                            .build()
                        workManager.enqueueUniqueWork(
                            "opml_import_refresh",
                            ExistingWorkPolicy.REPLACE,
                            request
                        )
                    }
                },
                onFailure = { e ->
                    _uiState.update { it.copy(isLoading = false, message = "Import failed: ${e.message}") }
                }
            )
        }
    }

    // ── Settings backup ──────────────────────────────────────────────────────────

    /** Serialize all scalar DataStore prefs to JSON and stage for file export. */
    fun prepareSettingsExport() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            try {
                val prefs = dataStore.data.first()
                val json = SettingsBackup.toJson(prefs)
                _uiState.update { it.copy(isLoading = false, pendingSettingsExport = json) }
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoading = false, message = "Export failed: ${e.message}") }
            }
        }
    }

    /** Like [saveOpmlExport], for the settings. */
    fun saveSettingsExport(uri: Uri?) {
        val content = _uiState.value.pendingSettingsExport
        _uiState.update { it.copy(pendingSettingsExport = null) }
        write(uri, content)
    }

    /** Read a JSON settings backup and write all recognised keys back to DataStore. */
    fun importSettings(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val json = read(uri) ?: return@launch
            try {
                val change = SettingsBackup.parse(json, replace = false)
                dataStore.edit { change(it) }
                feedUpdateScheduler.applySettings()   // the file may change the interval or turn updates off
                backupScheduler.schedule()
                _uiState.update { it.copy(isLoading = false, message = "Settings restored") }
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoading = false, message = "Restore failed: ${e.message}") }
            }
        }
    }

    fun clearMessage() = _uiState.update { it.copy(message = null) }

    // ── Files ──────────────────────────────────────────────────────────────────

    /** Finishes the file even when the user leaves the screen. */
    private fun write(uri: Uri?, content: String?) {
        if (uri == null || content == null) return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO + NonCancellable) {
                    context.openForWriting(uri).use { it.write(content.toByteArray()) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(message = "Write failed: ${e.message}") }
            }
        }
    }

    /** The text in the file, or null after showing why it cannot be read. */
    private suspend fun read(uri: Uri): String? = try {
        withContext(Dispatchers.IO) {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("the file cannot be opened")
            input.use { it.readBytes().toString(Charsets.UTF_8) }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        _uiState.update { it.copy(isLoading = false, message = "Read failed: ${e.message}") }
        null
    }
}
