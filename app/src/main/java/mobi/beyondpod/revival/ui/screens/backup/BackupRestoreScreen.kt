package mobi.beyondpod.revival.ui.screens.backup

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import mobi.beyondpod.revival.data.backup.BackupFile
import mobi.beyondpod.revival.data.backup.RestoreUndo
import java.text.DateFormat
import java.time.LocalDateTime
import java.util.Date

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
        uri?.let(viewModel::useAutoBackupFolder)
    }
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
            TopAppBar(
                title = { Text("Backup & Restore", fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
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
                .padding(innerPadding)
        ) {

            // ── Full backup ───────────────────────────────────────────────────
            item {
                SectionHeader("Full Backup", Icons.Default.Backup)
            }
            item {
                InfoText(
                    "One file with your podcasts, categories, episodes and what you played, playlists, queue and settings. " +
                    "Downloaded audio is not included. The addresses of private podcasts are, so keep the file to yourself."
                )
            }
            item {
                ActionRow(
                    icon = Icons.Default.CloudUpload,
                    title = "Back up everything",
                    subtitle = "Save a full backup to a file",
                    buttonLabel = "Back up",
                    onClick = { backupExportLauncher.launch(BackupFile.name(LocalDateTime.now())) }
                )
            }
            item {
                ActionRow(
                    icon = Icons.Default.CloudDownload,
                    title = "Restore a full backup",
                    subtitle = "Replaces everything in the app",
                    buttonLabel = "Restore",
                    secondary = true,
                    onClick = { backupOpenLauncher.launch(arrayOf("*/*")) }
                )
            }
            state.lastRestore?.let { time ->
                item {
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

            item { HorizontalDivider(modifier = Modifier.padding(top = 8.dp)) }

            // ── Automatic backup ──────────────────────────────────────────────
            item {
                SectionHeader("Automatic Backup", Icons.Default.Schedule)
            }
            item {
                ChoiceRow(
                    title = "Back up automatically",
                    value = autoBackup.status(),
                    isError = autoBackup.isOn && autoBackup.error != null,
                    onClick = {
                        if (autoBackup.folderName == null) folderLauncher.launch(null)
                        else viewModel.setAutoBackupOn(!autoBackup.isOn)
                    }
                ) {
                    Switch(checked = autoBackup.isOn, onCheckedChange = null)
                }
            }
            if (autoBackup.isOn) {
                item {
                    ChoiceRow("Folder", autoBackup.folderName.orEmpty(), onClick = { folderLauncher.launch(null) })
                }
                item {
                    PickerRow("How often", listOf(1, 7, 30), autoBackup.days, ::intervalLabel, viewModel::setAutoBackupDays)
                }
                item {
                    PickerRow(
                        "Backups to keep", listOf(1, 3, 5, 10, 20), autoBackup.copies,
                        { if (it == 1) "Only the newest one" else "The newest $it" }, viewModel::setAutoBackupCopies
                    )
                }
            }

            item { HorizontalDivider(modifier = Modifier.padding(top = 8.dp)) }

            // ── Podcast subscriptions ─────────────────────────────────────────
            item {
                SectionHeader("Podcast Subscriptions", Icons.Default.FolderOpen)
            }
            item {
                InfoText(
                    "Export your feed list and categories as an OPML file. " +
                    "This format is compatible with BeyondPod and most other podcast apps."
                )
            }
            item {
                ActionRow(
                    icon = Icons.Default.IosShare,
                    title = "Export subscriptions (OPML)",
                    subtitle = "Save feeds and categories to a file",
                    buttonLabel = "Export",
                    onClick = { viewModel.prepareOpmlExport() }
                )
            }
            item {
                ActionRow(
                    icon = Icons.Default.CloudDownload,
                    title = "Import subscriptions (OPML)",
                    subtitle = "From BeyondPod, Pocket Casts, or any podcast app",
                    buttonLabel = "Import",
                    onClick = { opmlImportLauncher.launch("*/*") }
                )
            }

            item { HorizontalDivider(modifier = Modifier.padding(top = 8.dp)) }

            // ── App settings ──────────────────────────────────────────────────
            item {
                SectionHeader("App Settings", Icons.Default.Settings)
            }
            item {
                InfoText(
                    "Back up your playback, download, and notification preferences. " +
                    "Settings backup only works between installs of this app — " +
                    "it does not include your podcast library or episode data."
                )
            }
            item {
                ActionRow(
                    icon = Icons.Default.CloudUpload,
                    title = "Export settings",
                    subtitle = "Save all app preferences to a file",
                    buttonLabel = "Export",
                    onClick = { viewModel.prepareSettingsExport() }
                )
            }
            item {
                ActionRow(
                    icon = Icons.Default.CloudDownload,
                    title = "Restore settings",
                    subtitle = "Load settings from a previous backup",
                    buttonLabel = "Restore",
                    secondary = true,
                    onClick = { settingsImportLauncher.launch("application/json") }
                )
            }

            item { Spacer(Modifier.height(32.dp)) }
        }
    }
}

// ── Private composables ───────────────────────────────────────────────────────

private fun dateTime(time: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(time))

private fun intervalLabel(days: Int): String = when (days) {
    1    -> "Every day"
    7    -> "Every week"
    30   -> "Every month"
    else -> "Every $days days"
}

private fun AutoBackupState.status(): String = when {
    !isOn         -> "Off. Saves a full backup to a folder that you choose."
    error != null -> error
    last != null  -> "Last backup: ${dateTime(last)}"
    else          -> "The first backup is made shortly"
}

@Composable
private fun RestoreDialog(request: RestoreRequest, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val backup = request.backup
    val contents = listOfNotNull(
        backup.feeds?.let { if (it == 1) "1 podcast" else "$it podcasts" },
        backup.episodes?.let { if (it == 1) "1 episode" else "$it episodes" }
    ).joinToString(" and ")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (request.isUndo) "Undo the last restore?" else "Replace everything with this backup?") },
        text = {
            // Scrolls, so the text can be read with a large font too
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                backup.createdAt?.let { Text("Backup from ${dateTime(it)}") }
                if (contents.isNotEmpty()) Text("It has $contents.")
                if (backup.isFirstFormat) Text(
                    "It comes from an early version of the app. The queue and the settings are not in it, and the episodes " +
                        "appear after the next update."
                )
                Text(
                    "Your current podcasts, played episodes, playlists, queue and settings are replaced. The app makes a safety " +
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
    isError: Boolean = false,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                value,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
            )
        }
        trailing()
    }
}

@Composable
private fun PickerRow(title: String, options: List<Int>, current: Int, label: (Int) -> String, onSelect: (Int) -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    Box {
        ChoiceRow(title, label(current), onClick = { isOpen = true })
        DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(label(option)) }, onClick = { isOpen = false; onSelect(option) })
            }
        }
    }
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
private fun InfoText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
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
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier
                .size(24.dp)
                .padding(end = 0.dp),
            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp)
        ) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
            )
        }
        if (secondary) {
            OutlinedButton(onClick = onClick) { Text(buttonLabel) }
        } else {
            Button(onClick = onClick) { Text(buttonLabel) }
        }
    }
}
