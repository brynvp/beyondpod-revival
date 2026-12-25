package com.wittrplayer.app.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.text.font.FontWeight
import com.wittrplayer.app.data.parser.Timecode
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import com.wittrplayer.app.data.parser.LinkedText

/**
 * Shows [text] with links that open in the browser or the mail app.
 *
 * @param timecodes times in the text that play the episode from there, see [Timecodes]
 */
@Composable
fun TextWithLinks(
    text: LinkedText, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.bodyMedium, color: Color = LocalContentColor.current,
    maxLines: Int = Int.MAX_VALUE, onTextLayout: (TextLayoutResult) -> Unit = {},
    timecodes: List<Timecode> = emptyList(), onTimecode: (positionMs: Long) -> Unit = {}
) {
    val context = LocalContext.current
    val linkColor = MaterialTheme.colorScheme.primary
    val playFrom by rememberUpdatedState(onTimecode)
    val annotated = remember(text, linkColor, timecodes) {
        val styles = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
        val times = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline, fontWeight = FontWeight.SemiBold))
        buildAnnotatedString {
            append(text.text)
            text.links.forEach { link ->
                addLink(LinkAnnotation.Clickable("link", styles) { openLink(context, link.address) }, link.start, link.end)
            }
            timecodes.filter { it.end <= text.text.length }.forEach { time ->
                addLink(LinkAnnotation.Clickable("time", times) { playFrom(time.positionMs) }, time.start, time.end)
            }
        }
    }
    Text(annotated, modifier, color = color, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis, onTextLayout = onTextLayout)
}

/**
 * Opens a web address in the user's browser and a mail address in the mail app. The selector keeps other apps out, this one too:
 * it opens podcast links itself. Null for anything else.
 */
fun linkIntent(address: String): Intent? {
    val safe = LinkedText.safeAddress(address) ?: return null
    if (safe.startsWith("mailto:", ignoreCase = true)) return Intent(Intent.ACTION_SENDTO, Uri.parse(safe).normalizeScheme())
    return Intent(Intent.ACTION_VIEW, Uri.parse(safe).normalizeScheme()).addCategory(Intent.CATEGORY_BROWSABLE).apply {
        selector = Intent(Intent.ACTION_VIEW, Uri.fromParts("https", "", null)).addCategory(Intent.CATEGORY_BROWSABLE)
    }
}

private fun openLink(context: Context, address: String) {
    val intent = linkIntent(address) ?: return
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        val app = if (intent.action == Intent.ACTION_SENDTO) "mail app" else "browser"
        Toast.makeText(context, "There is no $app to open this link.", Toast.LENGTH_SHORT).show()
    }
}
