package mobi.beyondpod.revival.ui.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable

/** Asks before a download that the Wi-Fi-only setting would otherwise skip. */
@Composable
fun MobileDataDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mobile data") },
        text = { Text("Downloads are set to Wi-Fi only, and this connection is mobile data or metered. Download anyway?") },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Download") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
