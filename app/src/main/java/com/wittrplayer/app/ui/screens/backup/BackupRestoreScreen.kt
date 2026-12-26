package com.wittrplayer.app.ui.screens.backup

import com.wittrplayer.app.ui.BuildNotes
import android.Manifest
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.wittrplayer.app.ui.frame.AppBar
import androidx.compose.foundation.layout.PaddingValues
import com.wittrplayer.app.ui.components.CARD_GAP
import com.wittrplayer.app.ui.components.SectionCard
import com.wittrplayer.app.ui.components.TextBesideButton
import com.wittrplayer.app.data.backup.BackupFile
import com.wittrplayer.app.data.backup.BackupSlot
import com.wittrplayer.app.data.backup.BackupStorage
import com.wittrplayer.app.data.backup.Description
import com.wittrplayer.app.data.backup.RestoreUndo
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.data.repository.ImportNotice
import com.wittrplayer.app.ui.components.ImportSummary
import com.wittrplayer.app.ui.components.ImportSummaryViewModel
import java.text.DateFormat
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Date
import com.wittrplayer.app.ui.frame.clearOfPlayer

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupRestoreScreen(
    navController: NavController,
    viewModel: BackupViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    // ── File picker launchers ────────────────────────────────────────────────────
    // The ViewModel reads and writes the files, away from the main thread.

    val opmlExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/xml"), viewModel::saveOpmlExport
    )
    val opmlImportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let(viewModel::importOpml)
    }
    val settingsExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"), viewModel::saveSettingsExport
    )
    val settingsImportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let(viewModel::importSettings)
    }

    val backupExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(BackupFile.MIME_TYPE), viewModel::exportBackup
    )
    val backupOpenLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let(viewModel::openBackup)
    }
    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) viewModel.useAutoBackupFolder(uri)
    }
    val storageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), viewModel::onDownloadAccess)
    val autoBackup by viewModel.autoBackup.collectAsState()

    state.restoreRequest?.let { RestoreDialog(it, onConfirm = viewModel::confirmRestore, onDismiss = viewModel::dismissRestore) }

    // ── Launch pickers when ViewModel stages content ─────────────────────────────

    LaunchedEffect(state.pendingOpmlExport) {
        if (state.pendingOpmlExport != null) opmlExportLauncher.launch("subscriptions.opml")
    }

    LaunchedEffect(state.pendingSettingsExport) {
        if (state.pendingSettingsExport != null) settingsExportLauncher.launch("${BackupFile.APP_NAME}_settings.json")
    }

    // ── Show one-shot messages ────────────────────────────────────────────────────
    LaunchedEffect(state.message) {
        val msg = state.message
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearMessage()
        }
    }

    Scaffold(
        topBar = {
            AppBar("Backup & Restore", onBack = { navController.popBackStack() })
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->

        if (state.isLoading) {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(vertical = CARD_GAP / 2).clearOfPlayer()
        ) {

            item { SectionCard { InfoText(BuildNotes.backups()) } }

            // ── Restore ───────────────────────────────────────────────────────
            item {
                SectionCard(title = "Restore a Backup", icon = Icons.Default.CloudDownload) {
                    InfoText("This replaces everything in the app. You can undo it for ${RestoreUndo.DAYS} days.")
                    BackupSlot.entries.forEach { slot ->
                        SavedBackupRow(slot, autoBackup.saved, onRestore = { viewModel.openBackup(slot) })
                    }
                    ChoiceRow(
                        title = "Restore from a file...",
                        value = "For a backup that you saved yourself, or one from before the app was reinstalled",
                        onClick = { backupOpenLauncher.launch(arrayOf("*/*")) }
                    )
                    state.lastRestore?.let { time ->
                        ActionRow(
                            icon = Icons.AutoMirrored.Filled.Undo,
                            title = "Undo the last restore",
                            subtitle = "Go back to your data from before ${dateTime(time)}",
                            buttonLabel = "Undo",
                            secondary = true,
                            onClick = viewModel::requestUndo
                        )
                    }
                }
            }

            // ── Automatic backup ──────────────────────────────────────────────
            item {
                SectionCard(title = "Automatic Backup", icon = Icons.Default.Schedule) {
                    ChoiceRow(
                        title = "Back up automatically",
                        value = "One backup of every day, one of every week and one of every month. Each new backup replaces the one before " +
                            "it. The one from before an update that changes the database is always made, also when this is off.",
                        onClick = { viewModel.setAutoBackupOn(!autoBackup.isOn) }
                    ) {
                        Switch(checked = autoBackup.isOn, onCheckedChange = null)
                    }
                    ActionRow(
                        icon = Icons.Default.Backup,
                        title = "Last backup",
                        subtitle = lastBackupText(autoBackup.last, autoBackup.error),
                        isError = autoBackup.error != null,
                        buttonLabel = "Back up now",
                        onClick = viewModel::backUpNow
                    )
                    FolderRow(
                        picked = autoBackup.folderName,
                        isInAppFolder = autoBackup.isInAppFolder,
                        onUseDownload = { storageLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) },
                        onPick = { folderLauncher.launch(null) },
                        onUseDefault = { viewModel.useAutoBackupFolder(null) }
                    )
                }
            }

            // ── Save to a file ────────────────────────────────────────────────
            item {
                SectionCard(title = "Full Backup to a File", icon = Icons.Default.CloudUpload) {
                    InfoText(
                        "One file with your podcasts, categories, episodes and what you played, playlists, Up next and settings. " +
                        "Downloaded audio is not included. The addresses of private podcasts are, so keep the file to yourself."
                    )
                    ActionRow(
                        icon = Icons.Default.CloudUpload,
                        title = "Back up everything",
                        subtitle = "Save a full backup to a file that you choose",
                        buttonLabel = "Save",
                        onClick = { backupExportLauncher.launch(BackupFile.name(LocalDateTime.now())) }
                    )
                }
            }

            // ── Podcast subscriptions ─────────────────────────────────────────
            item {
                SectionCard(title = "Podcast list", icon = Icons.Default.FolderOpen) {
                    InfoText(
                        "Your podcasts and categories as one file (OPML), which BeyondPod and most other podcast apps can read and write."
                    )
                    ActionRow(
                        icon = Icons.Default.IosShare,
                        title = "Save my podcast list to a file",
                        subtitle = "Podcasts and categories, without episodes or settings",
                        buttonLabel = "Export",
                        onClick = { viewModel.prepareOpmlExport() }
                    )
                    ActionRow(
                        icon = Icons.Default.CloudDownload,
                        title = "Load a podcast list from a file",
                        subtitle = "From BeyondPod, Pocket Casts, or any podcast app",
                        buttonLabel = "Import",
                        onClick = { opmlImportLauncher.launch("*/*") }
                    )
                    val summary: ImportSummaryViewModel = hiltViewModel()
                    val imported by summary.state.collectAsState()
                    if (imported?.second == ImportNotice.CLOSED) ActionRow(
                        icon = Icons.Default.FolderOpen,
                        title = "Last import",
                        subtitle = imported?.first?.counts.orEmpty(),
                        buttonLabel = "Show",
                        onClick = summary::reopen
                    )
                }
            }
            item {
                ImportSummary(Modifier.padding(horizontal = CARD_GAP, vertical = CARD_GAP / 2), onOpen = { navController.navigate(Screen.FeedEpisodes.createRoute(it)) })
            }

            // ── App settings ──────────────────────────────────────────────────
            item {
                SectionCard(title = "App Settings", icon = Icons.Default.Settings) {
                    InfoText(
                        "Back up your playback, download, and notification preferences. " +
                        "Settings backup only works between installs of this app — " +
                        "it does not include your podcast library or episode data."
                    )
                    ActionRow(
                        icon = Icons.Default.CloudUpload,
                        title = "Export settings",
                        subtitle = "Save all app preferences to a file",
                        buttonLabel = "Export",
                        onClick = { viewModel.prepareSettingsExport() }
                    )
                    ActionRow(
                        icon = Icons.Default.CloudDownload,
                        title = "Restore settings",
                        subtitle = "Load settings from a previous backup",
                        buttonLabel = "Restore",
                        secondary = true,
                        onClick = { settingsImportLauncher.launch("application/json") }
                    )
                }
            }

            item { Spacer(Modifier.height(32.dp)) }
        }
    }
}

// ── Private composables ───────────────────────────────────────────────────────

private fun dateTime(time: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(time))

/** [error] says why the last automatic backup failed. */
internal fun lastBackupText(last: Long?, error: String?): String =
    listOfNotNull(error, if (last == null) "No backup yet" else dateTime(last)).joinToString("\n")

private fun contents(feeds: Int?, episodes: Int?): String = listOfNotNull(
    feeds?.let { if (it == 1) "1 podcast" else "$it podcasts" },
    episodes?.let { if (it == 1) "1 episode" else "$it episodes" }
).joinToString(" and ")

/** [saved] is null while the backups are being read. */
@Composable
private fun SavedBackupRow(slot: BackupSlot, saved: Map<BackupSlot, Description>?, onRestore: () -> Unit) {
    val backup = saved?.get(slot)
    if (backup == null) {
        val value = when {
            saved == null                    -> ""
            slot == BackupSlot.BEFORE_UPDATE -> "Made when an update changes the database"
            else                             -> "Not made yet"
        }
        ChoiceRow(slot.title, value)
    } else {
        val title = slot.label(
            backup.createdAt, backup.appVersion, System.currentTimeMillis(), ZoneId.systemDefault(),
            LocalConfiguration.current.locales[0]
        )
        ChoiceRow(title, contents(backup.feeds, backup.episodes)) {
            OutlinedButton(onClick = onRestore) { Text("Restore", softWrap = false) }
        }
    }
}

@Composable
private fun FolderRow(
    picked: String?, isInAppFolder: Boolean, onUseDownload: () -> Unit, onPick: () -> Unit, onUseDefault: () -> Unit
) {
    val value = when {
        picked != null -> picked
        !isInAppFolder -> "${BackupStorage.DEFAULT_FOLDER}. These backups stay when you uninstall the app."
        else -> "The folder of the app. Android deletes it when you uninstall the app. Use Download or choose another folder to " +
            "keep your backups."
    }
    ChoiceRow("Folder", value) {
        Column(horizontalAlignment = Alignment.End) {
            TextButton(onClick = onPick) { Text("Choose") }
            if (isInAppFolder) TextButton(onClick = onUseDownload) { Text("Use Download") }
            if (picked != null) TextButton(onClick = onUseDefault) { Text("Use default") }
        }
    }
}

@Composable
private fun RestoreDialog(request: RestoreRequest, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val backup = request.backup
    val contents = contents(backup.feeds, backup.episodes)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (request.isUndo) "Undo the last restore?" else "Replace everything with this backup?") },
        text = {
            // Scrolls, so the text can be read with a large font too
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                backup.createdAt?.let { Text("Backup from ${dateTime(it)}") }
                if (contents.isNotEmpty()) Text("It has $contents.")
                if (backup.isFirstFormat) Text(
                    "It comes from an early version of the app. Up next and the settings are not in it, and the episodes " +
                        "appear after the next update."
                )
                Text(
                    "Your current podcasts, played episodes, playlists, Up next and settings are replaced. The app makes a safety " +
                        "copy first, so you can undo this for ${RestoreUndo.DAYS} days. After that, downloaded files that " +
                        "the backup does not use are deleted."
                )
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(if (request.isUndo) "Undo" else "Replace") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun ChoiceRow(
    title: String,
    value: String,
    onClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit = {}
) {
    TextBesideButton(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        button = trailing
    ) {
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (value.isNotEmpty()) Text(
                value,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun InfoText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
    )
}

@Composable
private fun ActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    buttonLabel: String,
    secondary: Boolean = false,
    isError: Boolean = false,
    onClick: () -> Unit
) {
    TextBesideButton(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        button = {
            if (secondary) OutlinedButton(onClick = onClick) { Text(buttonLabel, softWrap = false) }
            else Button(onClick = onClick) { Text(buttonLabel, softWrap = false) }
        }
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.padding(start = 12.dp)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
