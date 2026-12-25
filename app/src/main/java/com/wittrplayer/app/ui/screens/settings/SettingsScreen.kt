package com.wittrplayer.app.ui.screens.settings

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
import com.wittrplayer.app.data.settings.MiniPlayerSize
import com.wittrplayer.app.data.settings.MyEpisodesPlace
import com.wittrplayer.app.data.settings.NotificationSetting
import com.wittrplayer.app.ui.components.OptionPickerDialog
import com.wittrplayer.app.data.settings.SharedSetting
import com.wittrplayer.app.data.settings.TinketyTonk
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.ui.screens.backup.lastBackupText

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
                .padding(innerPadding)
        ) {

            // ── Playback ──────────────────────────────────────────────────────
            item { SectionHeader("Playback", Icons.AutoMirrored.Filled.VolumeUp) }
            item {
                StepperPref(
                    title   = "Skip back",
                    subtitle = "${state.skipBackSeconds}s",
                    onDecrement = { if (state.skipBackSeconds > 5) viewModel.setSkipBackSeconds(state.skipBackSeconds - 5) },
                    onIncrement = { if (state.skipBackSeconds < 120) viewModel.setSkipBackSeconds(state.skipBackSeconds + 5) }
                )
            }
            item {
                StepperPref(
                    title    = "Skip forward",
                    subtitle = "${state.skipForwardSeconds}s",
                    onDecrement = { if (state.skipForwardSeconds > 5) viewModel.setSkipForwardSeconds(state.skipForwardSeconds - 5) },
                    onIncrement = { if (state.skipForwardSeconds < 120) viewModel.setSkipForwardSeconds(state.skipForwardSeconds + 5) }
                )
            }
            item { SharedListPref(SharedSetting.PLAYBACK_SPEED, state.shared.playbackSpeed, viewModel::setGlobalPlaybackSpeed) }
            item {
                SwitchPref(
                    title   = "Stream on Wi-Fi only",
                    checked = state.streamOnWifiOnly,
                    onCheckedChange = viewModel::setStreamOnWifiOnly
                )
            }
            item {
                SwitchPref(
                    title   = "Skip silence",
                    checked = state.skipSilence,
                    onCheckedChange = viewModel::setSkipSilence
                )
            }
            item { SharedListPref(SharedSetting.VOLUME_BOOST, state.shared.volumeBoost, viewModel::setVolumeBoostGlobal) }
            item { SharedListPref(SharedSetting.SKIP_INTRO, state.shared.skipIntroSeconds, viewModel::setSkipIntroSeconds) }
            item { SharedListPref(SharedSetting.SKIP_OUTRO, state.shared.skipOutroSeconds, viewModel::setSkipOutroSeconds) }
            item {
                SwitchPref(
                    title   = "Pause on headphone unplug",
                    checked = state.pauseOnHeadphoneUnplug,
                    onCheckedChange = viewModel::setPauseOnHeadphoneUnplug
                )
            }
            item {
                SwitchPref(
                    title    = "Start with a headset button",
                    subtitle = "The play button of a headset, a car or a watch continues the last episode, also when the player is not running",
                    checked  = state.buttonStartsPlayback,
                    onCheckedChange = viewModel::setButtonStartsPlayback
                )
            }
            item {
                SwitchPref(
                    title   = "Continue playback after episode ends",
                    checked = state.continuousPlayback,
                    onCheckedChange = viewModel::setContinuousPlayback
                )
            }
            item { SharedListPref(SharedSetting.NEXT_EPISODE, state.shared.nextEpisodeSetting, viewModel::setNextEpisode) }
            item {
                ListPref(
                    title    = "Say \"Tinkety tonk\"",
                    subtitle = state.tinketyTonk.title,
                    options  = TinketyTonk.entries,
                    current  = state.tinketyTonk,
                    label    = { it.title },
                    onSelect = viewModel::setTinketyTonk,
                    note     = "When playback has finished by itself, never when you pause or stop." +
                        if (CastSupport.IS_AVAILABLE) " Never while casting." else ""
                )
            }
            item { HorizontalDivider() }

            // ── Updates ───────────────────────────────────────────────────────
            item { SectionHeader("Feed Updates", Icons.Default.Refresh) }
            item {
                SwitchPref(
                    title   = "Auto-update feeds",
                    checked = state.autoUpdateEnabled,
                    onCheckedChange = viewModel::setAutoUpdateEnabled
                )
            }
            item {
                ListPref(
                    title    = "Update interval",
                    subtitle = "${state.updateIntervalHours}h",
                    options  = listOf(1, 2, 4, 6, 12, 24),
                    current  = state.updateIntervalHours,
                    label    = { "${it}h" },
                    onSelect = viewModel::setUpdateIntervalHours
                )
            }
            item {
                SwitchPref(
                    title   = "Update on Wi-Fi only",
                    checked = state.updateOnWifiOnly,
                    onCheckedChange = viewModel::setUpdateOnWifiOnly
                )
            }
            item { HorizontalDivider() }

            // ── Downloads ─────────────────────────────────────────────────────
            item { SectionHeader("Downloads", Icons.Default.Download) }
            item { SharedListPref(SharedSetting.DOWNLOAD_STRATEGY, state.shared.downloadStrategy, viewModel::setDownloadStrategy) }
            item { SharedListPref(SharedSetting.DOWNLOAD_COUNT, state.shared.downloadCount, viewModel::setGlobalDownloadCount) }
            item { SharedListPref(SharedSetting.KEEP_AT_MOST, state.shared.maxEpisodesToKeep, viewModel::setGlobalMaxKeep) }
            item { SharedListPref(SharedSetting.DELETE_OLDER_THAN, state.shared.deleteOlderThanDays, viewModel::setGlobalDeleteOlderThanDays) }
            item { SharedSwitchPref(SharedSetting.AUTO_DELETE_PLAYED, state.shared.autoDeletePlayed, viewModel::setAutoDeletePlayed) }
            item { SharedSwitchPref(SharedSetting.DOWNLOAD_ON_WIFI_ONLY, state.shared.downloadOnWifiOnly, viewModel::setDownloadOnWifiOnly) }
            item { SharedSwitchPref(SharedSetting.ADD_AUTO_DOWNLOADS, state.shared.addAutoDownloads, viewModel::setAddAutoDownloads) }
            item {
                SwitchPref(
                    title   = "Add manual downloads to My Episodes",
                    checked = state.manualDownloadPlace != null,
                    onCheckedChange = viewModel::setAddManualDownloads
                )
            }
            state.manualDownloadPlace?.let { place ->
                item {
                    ListPref(
                        title    = "Place of manual downloads",
                        subtitle = manualDownloadPlaceLabel(place),
                        options  = MyEpisodesPlace.entries,
                        current  = place,
                        label    = ::manualDownloadPlaceLabel,
                        note     = "Automatic downloads go to the bottom.",
                        onSelect = viewModel::setManualDownloadsPlace
                    )
                }
            }
            item {
                PrefItem(
                    title    = "Clean up downloads now",
                    subtitle = "Apply the keep and age limits to all feeds. Asks before deleting.",
                    onClick  = viewModel::requestCleanUp
                )
            }
            item { HorizontalDivider() }

            // ── Notifications ─────────────────────────────────────────────────
            item { SectionHeader("Notifications", Icons.Default.Notifications) }
            items(NotificationSetting.entries) { setting ->
                SwitchPref(
                    title   = setting.title,
                    checked = setting in state.notifications,
                    onCheckedChange = { viewModel.setNotification(setting, it) }
                )
            }
            item { SystemNotificationsPref() }
            item { HorizontalDivider() }

            // ── Interface ─────────────────────────────────────────────────────
            item { SectionHeader("Interface", Icons.Default.Palette) }
            item {
                ListPref(
                    title    = "Theme",
                    subtitle = state.theme.replaceFirstChar { it.uppercase() },
                    options  = listOf("system", "light", "dark"),
                    current  = state.theme,
                    label    = { it.replaceFirstChar { c -> c.uppercase() } },
                    onSelect = viewModel::setTheme
                )
            }
            item {
                ListPref(
                    title    = "Mini player",
                    subtitle = state.miniPlayerSize.title,
                    options  = MiniPlayerSize.entries,
                    current  = state.miniPlayerSize,
                    label    = { it.title },
                    onSelect = viewModel::setMiniPlayerSize
                )
            }
            item { HorizontalDivider() }

            // ── Backup & Restore ──────────────────────────────────────────────
            item { SectionHeader("Backup & Restore", Icons.Default.CloudSync) }
            item {
                PrefItem(
                    title = "Backups and restore",
                    subtitle = "Full and automatic backups, podcast lists (OPML) and app settings",
                    onClick = { navController.navigateOnce(Screen.BackupRestore.route) }
                )
            }
            item {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Last backup", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            if (state.isBackingUp) "Backing up..." else lastBackupText(state.lastBackup, state.backupProblem),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state.backupProblem != null && !state.isBackingUp) MaterialTheme.colorScheme.error
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(onClick = viewModel::backUpNow, enabled = !state.isBackingUp) { Text("Back up now") }
                }
            }
            item { HorizontalDivider() }

            // ── About ─────────────────────────────────────────────────────────
            item { SectionHeader("About", Icons.Default.Info) }
            item {
                PrefItem(
                    title    = "About WittrPlayer",
                    subtitle = "Version ${BuildConfig.VERSION_NAME}",
                    onClick  = { navController.navigateOnce(Screen.About.route) }
                )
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
                else "Delete ${count(preview.downloads, "download")} from ${count(preview.feeds, "feed")}? " +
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

@Composable
private fun SectionHeader(title: String, icon: ImageVector) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(end = 8.dp)
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun SwitchPref(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null,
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
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha)
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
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
    SwitchPref(setting.title, value, onChange, subtitle = setting.label(value))

@Composable
private fun <T> ListPref(
    title: String,
    subtitle: String,
    options: List<T>,
    current: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    note: String? = null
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
            note      = note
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
    }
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
