package com.wittrplayer.app.ui.screens.settings

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import com.wittrplayer.app.data.settings.AppColour
import com.wittrplayer.app.ui.theme.Brand
import com.wittrplayer.app.ui.theme.phoneAccent
import com.wittrplayer.app.ui.components.CARD_GAP
import com.wittrplayer.app.ui.components.SectionCard
import com.wittrplayer.app.ui.components.TextBesideButton
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.wittrplayer.app.ui.navigation.navigateOnce
import com.wittrplayer.app.ui.frame.AppBar
import android.content.Intent
import android.provider.Settings
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAddCheck
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import com.wittrplayer.app.cast.CastSupport
import com.wittrplayer.app.BuildConfig
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.navigation.NavController
import com.wittrplayer.app.data.repository.CleanupPreview
import com.wittrplayer.app.data.settings.ListArtwork
import com.wittrplayer.app.data.settings.MiniPlayerSize
import com.wittrplayer.app.data.settings.MyEpisodesPlace
import com.wittrplayer.app.data.settings.NotificationSetting
import com.wittrplayer.app.ui.components.OptionPickerDialog
import com.wittrplayer.app.data.settings.SharedSetting
import com.wittrplayer.app.data.settings.TinketyTonk
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.ui.screens.backup.lastBackupText
import com.wittrplayer.app.ui.frame.clearOfPlayer

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    navController: NavController,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val cleanupPreview by viewModel.cleanupPreview.collectAsState()

    cleanupPreview?.let { preview ->
        CleanUpDialog(preview, onConfirm = viewModel::confirmCleanUp, onDismiss = viewModel::dismissCleanUp)
    }

    Scaffold(
        topBar = {
            AppBar("Settings", onBack = { navController.popBackStack() })
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(vertical = CARD_GAP / 2).clearOfPlayer()
        ) {

            // ── Playback ──────────────────────────────────────────────────────
            item(key = "Playback") {
                SectionCard(title = "Playback", icon = Icons.AutoMirrored.Filled.VolumeUp) {
                    StepperPref(
                        title   = "Skip back",
                        subtitle = "${state.skipBackSeconds}s",
                        onDecrement = { if (state.skipBackSeconds > 5) viewModel.setSkipBackSeconds(state.skipBackSeconds - 5) },
                        onIncrement = { if (state.skipBackSeconds < 120) viewModel.setSkipBackSeconds(state.skipBackSeconds + 5) }
                    )
                    StepperPref(
                        title    = "Skip forward",
                        subtitle = "${state.skipForwardSeconds}s",
                        onDecrement = { if (state.skipForwardSeconds > 5) viewModel.setSkipForwardSeconds(state.skipForwardSeconds - 5) },
                        onIncrement = { if (state.skipForwardSeconds < 120) viewModel.setSkipForwardSeconds(state.skipForwardSeconds + 5) }
                    )
                    SharedListPref(SharedSetting.PLAYBACK_SPEED, state.shared.playbackSpeed, viewModel::setGlobalPlaybackSpeed)
                    SwitchPref(
                        title   = "Stream on Wi-Fi only",
                        subtitle = "On mobile data the app asks before it plays an episode that is not downloaded.",
                        checked = state.streamOnWifiOnly,
                        onCheckedChange = viewModel::setStreamOnWifiOnly
                    )
                    SwitchPref(
                        title   = "Skip silence",
                        subtitle = "Leaves out the silent parts of an episode while it plays.",
                        checked = state.skipSilence,
                        onCheckedChange = viewModel::setSkipSilence
                    )
                    SharedListPref(SharedSetting.VOLUME_BOOST, state.shared.volumeBoost, viewModel::setVolumeBoostGlobal)
                    SharedListPref(SharedSetting.SKIP_INTRO, state.shared.skipIntroSeconds, viewModel::setSkipIntroSeconds)
                    SharedListPref(SharedSetting.SKIP_OUTRO, state.shared.skipOutroSeconds, viewModel::setSkipOutroSeconds)
                    SwitchPref(
                        title   = "Pause when headphones are disconnected",
                        subtitle = "Also when a Bluetooth speaker or a car disconnects.",
                        checked = state.pauseOnHeadphoneUnplug,
                        onCheckedChange = viewModel::setPauseOnHeadphoneUnplug
                    )
                    SwitchPref(
                        title   = "Play the next episode automatically",
                        subtitle = "Plays the next episode of Up next when one finishes.",
                        checked = state.continuousPlayback,
                        onCheckedChange = viewModel::setContinuousPlayback
                    )
                    SwitchPref(
                        title    = "Stop playing when I close the app",
                        subtitle = "When you swipe the app away from the recent apps. Downloads and podcast updates carry on.",
                        checked  = state.stopWhenClosed,
                        onCheckedChange = viewModel::setStopWhenClosed
                    )
                    SharedListPref(SharedSetting.NEXT_EPISODE, state.shared.nextEpisodeSetting, viewModel::setNextEpisode)
                    ListPref(
                        title    = TinketyTonk.SETTING,
                        subtitle = "${TinketyTonk.EXPLANATION}\n${state.tinketyTonk.title}",
                        options  = TinketyTonk.entries,
                        current  = state.tinketyTonk,
                        label    = { it.title },
                        onSelect = viewModel::setTinketyTonk,
                        detail   = { it.line },
                        footnote = TinketyTonk.note(CastSupport.IS_AVAILABLE)
                    )
                }
            }

            // ── Updates ───────────────────────────────────────────────────────
            item(key = "Podcast updates") {
                SectionCard(title = "Podcast updates", icon = Icons.Default.Refresh) {
                    SwitchPref(
                        title   = "Check for new episodes automatically",
                        subtitle = "The app looks by itself, as often as “How often” below says.",
                        checked = state.autoUpdateEnabled,
                        onCheckedChange = viewModel::setAutoUpdateEnabled
                    )
                    ListPref(
                        title    = "How often",
                        subtitle = everyHours(state.updateIntervalHours),
                        options  = listOf(1, 2, 4, 6, 12, 24),
                        current  = state.updateIntervalHours,
                        label    = ::everyHours,
                        onSelect = viewModel::setUpdateIntervalHours
                    )
                    SwitchPref(
                        title   = "Update on Wi-Fi only",
                        subtitle = "Automatic updates wait for Wi-Fi. An update that you start yourself always runs.",
                        checked = state.updateOnWifiOnly,
                        onCheckedChange = viewModel::setUpdateOnWifiOnly
                    )
                }
            }

            // ── Downloads ─────────────────────────────────────────────────────
            item(key = "Downloads") {
                SectionCard(title = "Downloads", icon = Icons.Default.Download) {
                    SharedListPref(SharedSetting.DOWNLOAD_STRATEGY, state.shared.downloadStrategy, viewModel::setDownloadStrategy)
                    SharedListPref(SharedSetting.DOWNLOAD_COUNT, state.shared.downloadCount, viewModel::setGlobalDownloadCount)
                    SharedListPref(SharedSetting.KEEP_AT_MOST, state.shared.maxEpisodesToKeep, viewModel::setGlobalMaxKeep)
                    SharedListPref(SharedSetting.DELETE_OLDER_THAN, state.shared.deleteOlderThanDays, viewModel::setGlobalDeleteOlderThanDays)
                    SharedSwitchPref(SharedSetting.AUTO_DELETE_PLAYED, state.shared.autoDeletePlayed, viewModel::setAutoDeletePlayed)
                    SharedSwitchPref(SharedSetting.DOWNLOAD_ON_WIFI_ONLY, state.shared.downloadOnWifiOnly, viewModel::setDownloadOnWifiOnly)
                    PrefItem(
                        title    = "Clean up downloads now",
                        subtitle = "Apply the limits on number and age to all podcasts. Asks before deleting.",
                        onClick  = viewModel::requestCleanUp
                    )
                }
            }

            // ── My Episodes ───────────────────────────────────────────────────
            item(key = "My Episodes") {
                SectionCard(title = SharedSetting.MY_EPISODES_HEADING, icon = Icons.AutoMirrored.Filled.PlaylistAddCheck) {
                    SharedSwitchPref(SharedSetting.ADD_AUTO_DOWNLOADS, state.shared.addAutoDownloads, viewModel::setAddAutoDownloads)
                    SwitchPref(
                        title    = SharedSetting.ADD_MANUAL_DOWNLOADS_TITLE,
                        subtitle = SharedSetting.ADD_MANUAL_DOWNLOADS_EXPLANATION,
                        checked  = state.manualDownloadPlace != null,
                        onCheckedChange = viewModel::setAddManualDownloads
                    )
                    state.manualDownloadPlace?.let { place ->
                        ListPref(
                            title    = "Where they go in My Episodes",
                            subtitle = manualDownloadPlaceLabel(place),
                            options  = MyEpisodesPlace.entries,
                            current  = place,
                            label    = ::manualDownloadPlaceLabel,
                            note     = "Automatic downloads go to the bottom.",
                            onSelect = viewModel::setManualDownloadsPlace
                        )
                    }
                }
            }

            // ── Notifications ─────────────────────────────────────────────────
            item(key = "Notifications") {
                SectionCard(title = "Notifications", icon = Icons.Default.Notifications) {
                    NotificationSetting.entries.forEach { setting ->
                        SwitchPref(
                            title   = setting.title,
                            subtitle = setting.explanation,
                            checked = setting in state.notifications,
                            onCheckedChange = { viewModel.setNotification(setting, it) }
                        )
                    }
                    SystemNotificationsPref()
                }
            }

            // ── Interface ─────────────────────────────────────────────────────
            item(key = "Interface") {
                SectionCard(title = "Interface", icon = Icons.Default.Palette) {
                    // "System" says what the phone asks for at this moment
                    val systemNow = if (isSystemInDarkTheme()) "dark" else "light"
                    val themeLabel = { theme: String -> if (theme == "system") "System ($systemNow now)" else theme.replaceFirstChar { it.uppercase() } }
                    ListPref(
                        title    = "Theme",
                        subtitle = themeLabel(state.theme),
                        options  = listOf("system", "light", "dark"),
                        current  = state.theme,
                        label    = themeLabel,
                        onSelect = viewModel::setTheme
                    )
                    val phoneAccent = phoneAccent(LocalContext.current)
                    ListPref(
                        title    = "Colour",
                        subtitle = state.colour.title,
                        options  = AppColour.available(Build.VERSION.SDK_INT),
                        current  = state.colour,
                        label    = { it.title },
                        onSelect = viewModel::setColour,
                        leading  = { ColourSwatch(Brand.swatch(it, phoneAccent)) }
                    )
                    ListPref(
                        title    = "Mini player",
                        subtitle = state.miniPlayerSize.title,
                        options  = MiniPlayerSize.entries,
                        current  = state.miniPlayerSize,
                        label    = { it.title },
                        onSelect = viewModel::setMiniPlayerSize
                    )
                    SwitchPref(
                        title    = FLOATING_MINI_PLAYER_TITLE,
                        subtitle = FLOATING_MINI_PLAYER_NOTE,
                        checked  = state.isMiniPlayerFloating,
                        onCheckedChange = viewModel::setMiniPlayerFloating
                    )
                    ListPref(
                        title    = "Artwork in My Episodes",
                        subtitle = state.myEpisodesArtwork.title,
                        options  = ListArtwork.entries,
                        current  = state.myEpisodesArtwork,
                        label    = { it.title },
                        onSelect = viewModel::setMyEpisodesArtwork
                    )
                    SwitchPref(
                        title    = "Remember which categories are closed",
                        subtitle = "The lists of podcasts open as you left them. When this is off, every category is open each time the app starts.",
                        checked  = state.remembersClosedCategories,
                        onCheckedChange = viewModel::setRemembersClosedCategories
                    )
                    SwitchPref(
                        title    = "Show unplayed counts on podcasts",
                        subtitle = "The left panel shows for each podcast how many episodes on the phone you have not played.",
                        checked  = state.showsUnplayedCounts,
                        onCheckedChange = viewModel::setShowsUnplayedCounts
                    )
                }
            }

            // ── Backup & Restore ──────────────────────────────────────────────
            item(key = "Backup & Restore") {
                SectionCard(title = "Backup & Restore", icon = Icons.Default.CloudSync) {
                    PrefItem(
                        title = "Backups and restore",
                        subtitle = "Full and automatic backups, podcast lists (OPML) and app settings",
                        onClick = { navController.navigateOnce(Screen.BackupRestore.route) }
                    )
                    TextBesideButton(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        button = { OutlinedButton(onClick = viewModel::backUpNow, enabled = !state.isBackingUp) { Text("Back up now", softWrap = false) } }
                    ) {
                        Column {
                            Text("Last backup", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                if (state.isBackingUp) "Backing up..." else lastBackupText(state.lastBackup, state.backupProblem),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (state.backupProblem != null && !state.isBackingUp) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // ── About ─────────────────────────────────────────────────────────
            item(key = "About") {
                SectionCard(title = "About", icon = Icons.Default.Info) {
                    PrefItem(
                        title    = "About WittrPlayer",
                        subtitle = "Version ${BuildConfig.VERSION_NAME}",
                        onClick  = { navController.navigateOnce(Screen.About.route) }
                    )
                }
            }


            item { Spacer(Modifier.height(32.dp)) }
        }
    }
}

// ── Helpers ───────────────────────────────────────────────────────────────────

private fun count(n: Int, noun: String): String = if (n == 1) "1 $noun" else "$n ${noun}s"

@Composable
private fun CleanUpDialog(preview: CleanupPreview, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val nothingToDelete = preview.downloads == 0
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Clean up downloads") },
        text = {
            Text(
                if (nothingToDelete) "No downloads are beyond your limits."
                else "Delete ${count(preview.downloads, "download")} from ${count(preview.feeds, "podcast")}? " +
                    "Protected episodes are kept."
            )
        },
        confirmButton = {
            if (nothingToDelete) TextButton(onClick = onDismiss) { Text("OK") }
            else TextButton(onClick = onConfirm) { Text("Delete") }
        },
        dismissButton = {
            if (!nothingToDelete) TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

/** Opens the notification settings of Android, where sound and importance are. Without them the switches have no effect. */
@Composable
private fun SystemNotificationsPref() {
    val context = LocalContext.current
    fun areAllowed() = NotificationManagerCompat.from(context).areNotificationsEnabled()
    var allowed by remember { mutableStateOf(areAllowed()) }
    LifecycleResumeEffect(Unit) {   // the user may come back from those settings
        allowed = areAllowed()
        onPauseOrDispose {}
    }
    PrefItem(
        title    = "Android notification settings",
        subtitle = if (allowed) "Sound, importance and the lock screen" else "Android blocks all notifications of this app. Tap to allow them.",
        onClick  = {
            context.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            )
        }
    )
}

// ── Pref composables ──────────────────────────────────────────────────────────

private fun manualDownloadPlaceLabel(place: MyEpisodesPlace) = when (place) {
    MyEpisodesPlace.TOP    -> "Top of the list, plays next"
    MyEpisodesPlace.BOTTOM -> "Bottom of the list"
}

/** A switch says below its title what it does. Never "On" or "Off": the switch itself shows that. */
internal const val FLOATING_MINI_PLAYER_TITLE = "Floating mini player"
internal const val FLOATING_MINI_PLAYER_NOTE = "Shows the player as a card that floats above the list."

@Composable
private fun SwitchPref(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    val alpha = if (enabled) 1f else 0.38f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha)
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha)
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled, modifier = Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun StepperPref(
    title: String,
    subtitle: String,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        // For a screen reader, which would only read "minus" and "plus"
        IconButton(onClick = onDecrement, modifier = Modifier.semantics { contentDescription = "$title, less" }) {
            Text("−", style = MaterialTheme.typography.titleMedium, modifier = Modifier.clearAndSetSemantics { })
        }
        IconButton(onClick = onIncrement, modifier = Modifier.semantics { contentDescription = "$title, more" }) {
            Text("+", style = MaterialTheme.typography.titleMedium, modifier = Modifier.clearAndSetSemantics { })
        }
    }
}

/** A setting that each feed can override. */
@Composable
private fun <T : Any> SharedListPref(setting: SharedSetting<T>, value: T, onSelect: (T) -> Unit) =
    ListPref(setting.title, setting.label(value), setting.options, value, setting.label, onSelect, setting.note)

@Composable
private fun SharedSwitchPref(setting: SharedSetting<Boolean>, value: Boolean, onChange: (Boolean) -> Unit) =
    SwitchPref(setting.title, setting.explanation.orEmpty(), value, onChange)

@Composable
private fun <T> ListPref(
    title: String,
    subtitle: String,
    options: List<T>,
    current: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    note: String? = null,
    leading: (@Composable (T) -> Unit)? = null,
    detail: (T) -> String? = { null },
    footnote: String? = null
) {
    var showPicker by remember { mutableStateOf(false) }
    if (showPicker) {
        OptionPickerDialog(
            title     = title,
            options   = options,
            current   = current,
            label     = label,
            onSelect  = onSelect,
            onDismiss = { showPicker = false },
            note      = note,
            leading   = leading,
            detail    = detail,
            footnote  = footnote
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { showPicker = true }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (leading != null) leading(current)
    }
}

/** A choice of colour, shown as that colour. Its name stands beside it. */
@Composable
private fun ColourSwatch(colour: Color) {
    Box(Modifier.size(28.dp).clip(CircleShape).background(colour).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape))
}

@Composable
private fun PrefItem(
    title: String,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null
) {
    val modifier = if (onClick != null) {
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    } else {
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    }
    Column(modifier = modifier) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (subtitle != null) {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** "Every 4 hours": how often the app looks for new episodes. */
internal fun everyHours(hours: Int): String = if (hours == 1) "Every hour" else "Every $hours hours"
