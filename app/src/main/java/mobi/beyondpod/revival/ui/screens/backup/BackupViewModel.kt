package mobi.beyondpod.revival.ui.screens.backup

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
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mobi.beyondpod.revival.data.settings.AppSettings
import mobi.beyondpod.revival.data.settings.NotificationSetting
import mobi.beyondpod.revival.domain.usecase.feed.ExportOpmlUseCase
import mobi.beyondpod.revival.domain.usecase.feed.ImportOpmlUseCase
import mobi.beyondpod.revival.service.FeedUpdateScheduler
import mobi.beyondpod.revival.service.FeedUpdateWorker
import org.json.JSONObject
import java.io.IOException
import javax.inject.Inject

data class BackupUiState(
    val isLoading: Boolean = false,
    /** Non-null = ready for export; screen should launch CreateDocument picker. */
    val pendingOpmlExport: String? = null,
    /** Non-null = ready for export; screen should launch CreateDocument picker. */
    val pendingSettingsExport: String? = null,
    /** One-shot toast/snackbar message. */
    val message: String? = null
)

@HiltViewModel
class BackupViewModel @Inject constructor(
    private val importOpmlUseCase: ImportOpmlUseCase,
    private val exportOpmlUseCase: ExportOpmlUseCase,
    private val dataStore: DataStore<Preferences>,
    private val workManager: WorkManager,
    private val feedUpdateScheduler: FeedUpdateScheduler,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val _uiState = MutableStateFlow(BackupUiState())
    val uiState: StateFlow<BackupUiState> = _uiState.asStateFlow()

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
                val json = serializePrefs(prefs)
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
                restorePrefs(json)
                feedUpdateScheduler.applySettings()   // the file may change the interval or turn updates off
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
                    val out = context.contentResolver.openOutputStream(uri) ?: throw IOException("the file cannot be opened")
                    out.use { it.write(content.toByteArray()) }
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

    // ── Serialization ──────────────────────────────────────────────────────────

    private fun serializePrefs(prefs: Preferences): String {
        val obj = JSONObject()
        // Int
        prefs[AppSettings.SKIP_BACK_SECONDS]?.let            { obj.put("skip_back_seconds", it) }
        prefs[AppSettings.SKIP_FORWARD_SECONDS]?.let         { obj.put("skip_forward_seconds", it) }
        prefs[AppSettings.UPDATE_INTERVAL_HOURS]?.let        { obj.put("update_interval_hours", it) }
        prefs[AppSettings.VOLUME_BOOST_GLOBAL]?.let          { obj.put("volume_boost_global", it) }
        prefs[AppSettings.GLOBAL_DOWNLOAD_COUNT]?.let        { obj.put("global_download_count", it) }
        prefs[AppSettings.GLOBAL_MAX_KEEP]?.let              { obj.put("global_max_keep", it) }
        prefs[AppSettings.GLOBAL_DELETE_OLDER_THAN_DAYS]?.let { obj.put("global_delete_older_than_days", it) }
        // Float
        prefs[AppSettings.GLOBAL_PLAYBACK_SPEED]?.let        { obj.put("global_playback_speed", it.toDouble()) }
        // String
        prefs[AppSettings.THEME]?.let                        { obj.put("theme", it) }
        // Boolean — playback
        prefs[AppSettings.SKIP_SILENCE]?.let                 { obj.put("skip_silence", it) }
        prefs[AppSettings.PAUSE_ON_HEADPHONE_UNPLUG]?.let    { obj.put("pause_on_headphone_unplug", it) }
        prefs[AppSettings.CONTINUOUS_PLAYBACK]?.let          { obj.put("continuous_playback", it) }
        // Boolean — updates
        prefs[AppSettings.AUTOPLAY_NEWER_NEXT]?.let          { obj.put("autoplay_newer_next", it) }
        prefs[AppSettings.AUTO_UPDATE_ENABLED]?.let          { obj.put("auto_update_enabled", it) }
        prefs[AppSettings.UPDATE_ON_WIFI_ONLY]?.let          { obj.put("update_on_wifi_only", it) }
        // Boolean — downloads
        prefs[AppSettings.DOWNLOAD_ON_WIFI_ONLY]?.let        { obj.put("download_on_wifi_only", it) }
        prefs[AppSettings.STREAM_ON_WIFI_ONLY]?.let          { obj.put("stream_on_wifi_only", it) }
        prefs[AppSettings.AUTO_DELETE_PLAYED]?.let           { obj.put("auto_delete_played", it) }
        prefs[AppSettings.ADD_MANUAL_DOWNLOADS]?.let         { obj.put("add_manual_downloads_to_my_episodes", it) }
        prefs[AppSettings.MANUAL_DOWNLOADS_ON_TOP]?.let      { obj.put("manual_downloads_on_top", it) }
        NotificationSetting.entries.forEach { setting -> prefs[setting.key]?.let { obj.put(setting.key.name, it) } }
        return obj.toString(2)
    }

    private suspend fun restorePrefs(json: String) {
        val obj = JSONObject(json)
        dataStore.edit { p ->
            // Int
            if (obj.has("skip_back_seconds"))            p[AppSettings.SKIP_BACK_SECONDS]            = obj.getInt("skip_back_seconds")
            if (obj.has("skip_forward_seconds"))         p[AppSettings.SKIP_FORWARD_SECONDS]         = obj.getInt("skip_forward_seconds")
            if (obj.has("update_interval_hours"))        p[AppSettings.UPDATE_INTERVAL_HOURS]        = obj.getInt("update_interval_hours")
            if (obj.has("volume_boost_global"))          p[AppSettings.VOLUME_BOOST_GLOBAL]          = obj.getInt("volume_boost_global")
            if (obj.has("global_download_count"))        p[AppSettings.GLOBAL_DOWNLOAD_COUNT]        = obj.getInt("global_download_count")
            if (obj.has("global_max_keep"))              p[AppSettings.GLOBAL_MAX_KEEP]              = obj.getInt("global_max_keep")
            if (obj.has("global_delete_older_than_days")) p[AppSettings.GLOBAL_DELETE_OLDER_THAN_DAYS] = obj.getInt("global_delete_older_than_days")
            // Float
            if (obj.has("global_playback_speed"))        p[AppSettings.GLOBAL_PLAYBACK_SPEED]        = obj.getDouble("global_playback_speed").toFloat()
            // String
            if (obj.has("theme"))                        p[AppSettings.THEME]                        = obj.getString("theme")
            // Boolean — playback
            if (obj.has("skip_silence"))                 p[AppSettings.SKIP_SILENCE]                 = obj.getBoolean("skip_silence")
            if (obj.has("pause_on_headphone_unplug"))    p[AppSettings.PAUSE_ON_HEADPHONE_UNPLUG]    = obj.getBoolean("pause_on_headphone_unplug")
            if (obj.has("continuous_playback"))          p[AppSettings.CONTINUOUS_PLAYBACK]          = obj.getBoolean("continuous_playback")
            // Boolean — updates
            if (obj.has("autoplay_newer_next"))          p[AppSettings.AUTOPLAY_NEWER_NEXT]          = obj.getBoolean("autoplay_newer_next")
            if (obj.has("auto_update_enabled"))          p[AppSettings.AUTO_UPDATE_ENABLED]          = obj.getBoolean("auto_update_enabled")
            if (obj.has("update_on_wifi_only"))          p[AppSettings.UPDATE_ON_WIFI_ONLY]          = obj.getBoolean("update_on_wifi_only")
            // Boolean — downloads
            if (obj.has("download_on_wifi_only"))        p[AppSettings.DOWNLOAD_ON_WIFI_ONLY]        = obj.getBoolean("download_on_wifi_only")
            if (obj.has("stream_on_wifi_only"))          p[AppSettings.STREAM_ON_WIFI_ONLY]          = obj.getBoolean("stream_on_wifi_only")
            // Files from before the setting was split hold one value for both
            else if (obj.has("download_on_wifi_only"))   p[AppSettings.STREAM_ON_WIFI_ONLY]          = obj.getBoolean("download_on_wifi_only")
            if (obj.has("auto_delete_played"))           p[AppSettings.AUTO_DELETE_PLAYED]           = obj.getBoolean("auto_delete_played")
            if (obj.has("add_manual_downloads_to_my_episodes")) p[AppSettings.ADD_MANUAL_DOWNLOADS] = obj.getBoolean("add_manual_downloads_to_my_episodes")
            if (obj.has("manual_downloads_on_top"))      p[AppSettings.MANUAL_DOWNLOADS_ON_TOP]      = obj.getBoolean("manual_downloads_on_top")
            NotificationSetting.entries.forEach { if (obj.has(it.key.name)) p[it.key] = obj.getBoolean(it.key.name) }
        }
    }
}
