package com.wittrplayer.app.ui.startup

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import com.wittrplayer.app.data.backup.BackupStorage

/** Shown once, on the first start, when the backup folder in Download holds files that this installation cannot see. */
@Composable
fun BackupAccessOffer(viewModel: BackupAccessViewModel = hiltViewModel()) {
    val offer by viewModel.offer.collectAsState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree(), viewModel::answer)
    if (!offer) return
    AlertDialog(
        onDismissRequest = { viewModel.answer(null) },
        title = { Text("Earlier backups") },
        text = {
            Text(
                "There is a backup folder in ${BackupStorage.DEFAULT_FOLDER} from before the app was installed again. " +
                    "Android hides those files until you open the folder once. Then you can restore them, and new backups " +
                    "replace them instead of piling up next to them.\n\nOn the next screen, choose \"Use this folder\"."
            )
        },
        confirmButton = {
            TextButton(onClick = { picker.launch(BackupStorage.defaultFolderUri) }) { Text("Open folder") }
        },
        dismissButton = { TextButton(onClick = { viewModel.answer(null) }) { Text("Not now") } }
    )
}
