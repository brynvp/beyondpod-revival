package com.wittrplayer.app.ui.screens.settings

import com.wittrplayer.app.data.settings.AppColour
import com.wittrplayer.app.data.settings.appColour
import kotlinx.coroutines.NonCancellable
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wittrplayer.app.data.local.entity.NextEpisode
import com.wittrplayer.app.data.repository.CleanupPreview
import com.wittrplayer.app.data.repository.DownloadRepository
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.data.settings.ListArtwork
import com.wittrplayer.app.data.settings.MiniPlayerSize
import com.wittrplayer.app.data.settings.myEpisodesArtwork
import com.wittrplayer.app.data.settings.remembersClosedCategories
import com.wittrplayer.app.data.settings.showsUnplayedCounts
import com.wittrplayer.app.data.settings.MyEpisodesPlace
import com.wittrplayer.app.data.settings.NotificationSetting
import com.wittrplayer.app.data.settings.isOn
import com.wittrplayer.app.data.settings.manualDownloadPlace
import com.wittrplayer.app.data.settings.miniPlayerSize
import com.wittrplayer.app.data.settings.isMiniPlayerFloating
import com.wittrplayer.app.data.settings.streamOnWifiOnly
import com.wittrplayer.app.data.settings.TinketyTonk
import com.wittrplayer.app.data.settings.tinketyTonk
import com.wittrplayer.app.data.backup.BackupException
import com.wittrplayer.app.data.backup.BackupManager
import com.wittrplayer.app.service.AppLog
import com.wittrplayer.app.service.FeedUpdateScheduler
import com.wittrplayer.app.ui.screens.backup.BACKUP_PROBLEM
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.repository.FeedRepository
import com.wittrplayer.app.data.settings.FeedSettings
import javax.inject.Inject

private val Preferences.notificationsOn get() = NotificationSetting.entries.filter(::isOn).toSet()

data class SettingsUiState(
    /** The settings that a feed can have as well. */
    val shared: FeedSettings = FeedSettings(null, emptyPreferences()),

    // Playback
    val skipBackSeconds: Int      = 10,
    val skipForwardSeconds: Int   = 30,
    val skipSilence: Boolean      = false,
    val pauseOnHeadphoneUnplug: Boolean = true,
    val continuousPlayback: Boolean = true,
    val stopWhenClosed: Boolean = false,
    val tinketyTonk: TinketyTonk = TinketyTonk.END_OF_QUEUE,
    val streamOnWifiOnly: Boolean = AppSettings.DEFAULT_STREAM_ON_WIFI_ONLY,

    // Updates
    val autoUpdateEnabled: Boolean = true,
    val updateIntervalHours: Int   = 4,
    val updateOnWifiOnly: Boolean  = false,

    // Downloads
    val manualDownloadPlace: MyEpisodesPlace? = MyEpisodesPlace.TOP,   // null = not added to My Episodes

    // Interface
    val theme: String              = "system",
    val colour: AppColour = AppColour.DEFAULT,
    val miniPlayerSize: MiniPlayerSize = MiniPlayerSize.LARGE,
    val isMiniPlayerFloating: Boolean = false,
    val myEpisodesArtwork: ListArtwork = ListArtwork.PODCAST,
    val remembersClosedCategories: Boolean = true,
    val showsUnplayedCounts: Boolean = false,

    // Backup
    val lastBackup: Long?          = null,
    val backupProblem: String?     = null,   // why the last one failed
    val isBackingUp: Boolean       = false,

    // Notifications that are on
    val notifications: Set<NotificationSetting> = emptyPreferences().notificationsOn
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val dataStore: DataStore<Preferences>,
    private val feedUpdateScheduler: FeedUpdateScheduler,
    private val downloadRepository: DownloadRepository,
    private val backups: BackupManager,
    private val feedRepository: FeedRepository
) : ViewModel() {

    /** The backup that the user asked for here. */
    private class BackupNow(val isRunning: Boolean = false, val problem: String? = null)
    private val backupNow = MutableStateFlow(BackupNow())

    val uiState: StateFlow<SettingsUiState> = dataStore.data.combine(backupNow) { prefs, backup ->
        SettingsUiState(
            shared               = FeedSettings(null, prefs),
            skipBackSeconds      = prefs[AppSettings.SKIP_BACK_SECONDS] ?: 10,
            skipForwardSeconds   = prefs[AppSettings.SKIP_FORWARD_SECONDS] ?: 30,
            skipSilence          = prefs[AppSettings.SKIP_SILENCE] ?: false,
            pauseOnHeadphoneUnplug = prefs[AppSettings.PAUSE_ON_HEADPHONE_UNPLUG] ?: true,
            continuousPlayback   = prefs[AppSettings.CONTINUOUS_PLAYBACK] ?: true,
            stopWhenClosed       = prefs[AppSettings.STOP_WHEN_CLOSED] ?: false,
            tinketyTonk          = prefs.tinketyTonk,
            streamOnWifiOnly     = prefs.streamOnWifiOnly,
            autoUpdateEnabled    = prefs[AppSettings.AUTO_UPDATE_ENABLED] ?: true,
            updateIntervalHours  = prefs[AppSettings.UPDATE_INTERVAL_HOURS] ?: 4,
            updateOnWifiOnly     = prefs[AppSettings.UPDATE_ON_WIFI_ONLY] ?: false,
            manualDownloadPlace       = prefs.manualDownloadPlace,
            theme                = prefs[AppSettings.THEME] ?: "system",
            colour               = prefs.appColour,
            miniPlayerSize       = prefs.miniPlayerSize,
            isMiniPlayerFloating = prefs.isMiniPlayerFloating,
            myEpisodesArtwork    = prefs.myEpisodesArtwork,
            remembersClosedCategories = prefs.remembersClosedCategories,
            showsUnplayedCounts  = prefs.showsUnplayedCounts,
            lastBackup           = prefs[AppSettings.AUTO_BACKUP_LAST],
            backupProblem        = backup.problem ?: prefs[AppSettings.AUTO_BACKUP_ERROR],
            isBackingUp          = backup.isRunning,
            notifications        = prefs.notificationsOn
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState()
    )

    // ── Write helpers — each maps to its DataStore key ────────────────────────

    fun setSkipBackSeconds(v: Int)       = set { it[AppSettings.SKIP_BACK_SECONDS] = v }
    fun setSkipForwardSeconds(v: Int)    = set { it[AppSettings.SKIP_FORWARD_SECONDS] = v }
    fun setGlobalPlaybackSpeed(v: Float) = set { it[AppSettings.GLOBAL_PLAYBACK_SPEED] = v }
    fun setSkipSilence(v: Boolean)       = set { it[AppSettings.SKIP_SILENCE] = v }
    fun setVolumeBoostGlobal(v: Int)     = set { it[AppSettings.VOLUME_BOOST_GLOBAL] = v }
    fun setPauseOnHeadphoneUnplug(v: Boolean) = set { it[AppSettings.PAUSE_ON_HEADPHONE_UNPLUG] = v }
    fun setContinuousPlayback(v: Boolean)     = set { it[AppSettings.CONTINUOUS_PLAYBACK] = v }
    fun setStopWhenClosed(v: Boolean)         = set { it[AppSettings.STOP_WHEN_CLOSED] = v }
    fun setNextEpisode(v: NextEpisode)        = set { it[AppSettings.NEXT_EPISODE] = v.name }

    fun setStreamOnWifiOnly(v: Boolean)       = set { it[AppSettings.STREAM_ON_WIFI_ONLY] = v }

    fun setAutoUpdateEnabled(v: Boolean)      = setAndReschedule { it[AppSettings.AUTO_UPDATE_ENABLED] = v }
    fun setUpdateIntervalHours(v: Int)        = setAndReschedule { it[AppSettings.UPDATE_INTERVAL_HOURS] = v }
    fun setUpdateOnWifiOnly(v: Boolean)       = setAndReschedule { it[AppSettings.UPDATE_ON_WIFI_ONLY] = v }

    fun setDownloadOnWifiOnly(v: Boolean)    = set { it[AppSettings.DOWNLOAD_ON_WIFI_ONLY] = v }
    fun setGlobalDownloadCount(v: Int)       = set { it[AppSettings.GLOBAL_DOWNLOAD_COUNT] = v }
    // The cleanup settings only store the value. The next feed update applies it, so a mistaken choice can
    // still be corrected before anything is deleted.
    fun setGlobalMaxKeep(v: Int)             = set { it[AppSettings.GLOBAL_MAX_KEEP] = v }
    fun setGlobalDeleteOlderThanDays(v: Int) = set { it[AppSettings.GLOBAL_DELETE_OLDER_THAN_DAYS] = v }
    fun setAutoDeletePlayed(v: Boolean)      = set { it[AppSettings.AUTO_DELETE_PLAYED] = v }

    fun setSkipIntroSeconds(v: Int)          = set { it[AppSettings.GLOBAL_SKIP_INTRO] = v }
    fun setSkipOutroSeconds(v: Int)          = set { it[AppSettings.GLOBAL_SKIP_OUTRO] = v }
    fun setAddAutoDownloads(v: Boolean)      = set { it[AppSettings.ADD_AUTO_DOWNLOADS] = v }

    /** Manual means that nothing downloads by itself, so what is on its way for the feeds that follow this stops as well. */
    fun setDownloadStrategy(v: DownloadStrategy) {
        viewModelScope.launch {
            withContext(NonCancellable) {   // the setting and what follows from it, also when the screen closes
                dataStore.edit { it[AppSettings.GLOBAL_DOWNLOAD_STRATEGY] = v.name }
                if (v == DownloadStrategy.MANUAL) feedRepository.getAllFeeds().first()
                    .filter { it.downloadStrategy == DownloadStrategy.GLOBAL }
                    .forEach { downloadRepository.cancelFeedDownloads(it.id) }
            }
        }
    }

    fun setAddManualDownloads(v: Boolean)    = set { it[AppSettings.ADD_MANUAL_DOWNLOADS] = v }
    fun setManualDownloadsPlace(v: MyEpisodesPlace) =
        set { it[AppSettings.MANUAL_DOWNLOADS_ON_TOP] = v == MyEpisodesPlace.TOP }

    private val _cleanupPreview = MutableStateFlow<CleanupPreview?>(null)

    /** Set while "Clean up downloads now" waits for the user to confirm. */
    val cleanupPreview: StateFlow<CleanupPreview?> = _cleanupPreview

    fun requestCleanUp() {
        viewModelScope.launch {
            _cleanupPreview.value = withContext(Dispatchers.IO) { downloadRepository.previewGlobalRetentionCleanup() }
        }
    }

    fun confirmCleanUp() {
        _cleanupPreview.value = null
        // The user confirmed it, so leaving the screen does not stop it halfway
        viewModelScope.launch { withContext(Dispatchers.IO + NonCancellable) { downloadRepository.runGlobalRetentionCleanup() } }
    }

    fun dismissCleanUp() {
        _cleanupPreview.value = null
    }

    fun setTheme(v: String)              = set { it[AppSettings.THEME] = v }
    fun setColour(v: AppColour)               = set { it[AppSettings.COLOUR] = v.name }
    fun setMiniPlayerSize(v: MiniPlayerSize) = set { it[AppSettings.MINI_PLAYER_SIZE] = v.name }
    fun setMiniPlayerFloating(v: Boolean)    = set { it[AppSettings.FLOATING_MINI_PLAYER] = v }
    fun setMyEpisodesArtwork(v: ListArtwork) = set { it[AppSettings.MY_EPISODES_ARTWORK] = v.name }

    /** Switched off, what was remembered goes: every category is open again, also when it is switched on later. */
    fun setRemembersClosedCategories(v: Boolean) = set {
        it[AppSettings.REMEMBER_CLOSED_CATEGORIES] = v
        if (!v) it.remove(AppSettings.CLOSED_CATEGORIES)
    }
    fun setShowsUnplayedCounts(v: Boolean) = set { it[AppSettings.SHOW_UNPLAYED_COUNTS] = v }
    fun setTinketyTonk(v: TinketyTonk)   = set { it[AppSettings.TINKETY_TONK] = v.name }

    fun backUpNow() {
        if (backupNow.value.isRunning) return
        backupNow.value = BackupNow(isRunning = true)
        viewModelScope.launch {
            backupNow.value = try {
                backups.backUpNow()
                BackupNow()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.e("WP.Backup", "Back up now failed", e)
                BackupNow(problem = (e as? BackupException)?.message ?: "$BACKUP_PROBLEM.")
            }
        }
    }

    fun setNotification(setting: NotificationSetting, isOn: Boolean) = set { it[setting.key] = isOn }

    /** Waits for the new value to be stored, so the schedule is never built from the old one. */
    private fun setAndReschedule(block: (MutablePreferences) -> Unit) {
        viewModelScope.launch {
            dataStore.edit(block)
            feedUpdateScheduler.applySettings()
        }
    }

    private fun set(block: (MutablePreferences) -> Unit) {
        viewModelScope.launch { dataStore.edit(block) }
    }
}

// Type alias for the lambda parameter in DataStore.edit
private typealias MutablePreferences = androidx.datastore.preferences.core.MutablePreferences
