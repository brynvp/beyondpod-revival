package com.wittrplayer.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import com.wittrplayer.app.service.FailureReasons

private const val COPY_ADDRESS = "Copy address"

/** Why something failed, in full. When a server is blocked or cannot be found, its name can be copied. */
@Composable
fun FailureMessage(intro: String, reason: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.bodyMedium) =
    FailureText(FailureReasons.sentence(intro, reason), modifier, style, MaterialTheme.colorScheme.error)

/** The same for a [text] that is complete already. */
@Composable
fun FailureText(text: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.bodyMedium, color: Color = LocalContentColor.current) {
    val context = LocalContext.current
    Column(modifier) {
        Text(text, style = style, color = color)
        FailureReasons.hostIn(text)?.let { host -> TextButton(onClick = { copyHost(context, host) }) { Text(COPY_ADDRESS) } }
    }
}

/** The same for a message at the bottom of the screen. */
suspend fun SnackbarHostState.showFailure(context: Context, message: String) {
    val host = FailureReasons.hostIn(message)
    val result = showSnackbar(message, actionLabel = host?.let { COPY_ADDRESS }, duration = SnackbarDuration.Long)
    if (host != null && result == SnackbarResult.ActionPerformed) copyHost(context, host)
}

/** [host] is only the name of the server. Never copy a URL: it can hold the key of a private feed. */
fun copyHost(context: Context, host: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Server name", host))
    // Newer versions of Android show by themselves what was copied
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(context, "Copied $host", Toast.LENGTH_SHORT).show()
}
