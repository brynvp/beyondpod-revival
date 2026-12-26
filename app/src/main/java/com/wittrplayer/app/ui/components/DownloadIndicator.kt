package com.wittrplayer.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Stream
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.isQueuedForStreaming
import com.wittrplayer.app.data.local.entity.shownDownloadState

/**
 * The one download state that a row of an episode shows. Rows never look at the download columns themselves: a second
 * place that does showed two spinners for one download.
 */
enum class ShownDownload {
    /** Not on the phone. A tap downloads it. */
    AVAILABLE,
    /** Marked for streaming by its feed. A tap downloads it anyway. */
    STREAM,
    /** The last attempt to stream it failed. A tap opens Episode details, which says why and can try again. */
    STREAM_FAILED,
    /** Data is coming in, or about to. The only state that spins. */
    RUNNING,
    /** Handed to the system, which waits for Wi-Fi, a connection or its turn. */
    WAITING,
    DOWNLOADED,
    /** A tap tries again. Episode details says why it failed. */
    FAILED,
    /** It was downloaded and deleted. A tap downloads it again. */
    DELETED,
    /** A folder feed whose file is gone, so there is nothing to download. */
    FILE_REMOVED;

    companion object {
        /**
         * @param isOwnFile true in a folder feed, whose files belong to the user
         * @param isWaiting the system has the download but does nothing with it now, as the Downloads screen shows
         */
        fun of(episode: EpisodeEntity, isOwnFile: Boolean, isWaiting: Boolean): ShownDownload {
            val state = episode.shownDownloadState
            return when {
                state == DownloadStateEnum.DOWNLOADED -> DOWNLOADED
                isOwnFile                             -> FILE_REMOVED
                episode.playbackError != null && state in setOf(DownloadStateEnum.NOT_DOWNLOADED, DownloadStateEnum.DELETED) -> STREAM_FAILED
                episode.isQueuedForStreaming          -> STREAM
                else -> when (state) {
                    DownloadStateEnum.DOWNLOADING, DownloadStateEnum.QUEUED -> if (isWaiting) WAITING else RUNNING
                    DownloadStateEnum.FAILED                                -> FAILED
                    DownloadStateEnum.DELETED                               -> DELETED
                    else                                                    -> AVAILABLE
                }
            }
        }
    }
}

/** On every [DownloadIndicator], so a test can count them. */
const val DOWNLOAD_INDICATOR_TAG = "download-indicator"

/**
 * The download state of [episode], as one icon. A row has exactly one of these and shows that state nowhere else. Where a tap does
 * something, it is a button of the usual size.
 *
 * @param onlyExceptions for My Episodes, where nearly everything is on the phone: nothing for a downloaded episode, and the other states in
 *                       words, a download with how far it is
 */
@Composable
fun DownloadIndicator(episode: EpisodeEntity, actions: EpisodeActions, modifier: Modifier = Modifier, onlyExceptions: Boolean = false) {
    if (onlyExceptions) {
        ExceptionalState(episode, actions, modifier.testTag(DOWNLOAD_INDICATOR_TAG))
        return
    }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val primary = MaterialTheme.colorScheme.primary
    val error = MaterialTheme.colorScheme.error
    val download = { actions.download(episode) }
    val tagged = modifier.testTag(DOWNLOAD_INDICATOR_TAG)
    when (actions.shownDownload(episode)) {
        ShownDownload.AVAILABLE     -> State(tagged, Icons.Default.Download, "Download", primary, download)
        ShownDownload.STREAM        -> State(tagged, Icons.Default.Stream, "Ready to stream. Download", primary, download)
        ShownDownload.STREAM_FAILED -> State(tagged, Icons.Default.Warning, "Cannot stream. Episode details", error) { actions.showDetails(episode) }
        ShownDownload.RUNNING       -> Box(tagged.size(48.dp), Alignment.Center) {
            CircularProgressIndicator(Modifier.size(20.dp).semantics { contentDescription = "Downloading" }, color = primary, strokeWidth = 2.dp)
        }
        ShownDownload.WAITING       -> State(tagged, Icons.Default.Schedule, "Waiting to download", muted)
        ShownDownload.DOWNLOADED    -> State(tagged, Icons.Default.CheckCircle, "Downloaded", MaterialTheme.colorScheme.tertiary)
        ShownDownload.FAILED        -> State(tagged, Icons.Default.Warning, "Download failed. Retry", error, download)
        ShownDownload.DELETED       -> State(tagged, Icons.Default.Refresh, "Download deleted. Download again", muted, download)
        ShownDownload.FILE_REMOVED  -> State(tagged, Icons.Default.FolderOff, "File removed", muted)
    }
}

@Composable
private fun State(modifier: Modifier, icon: ImageVector, description: String, color: Color, onClick: (() -> Unit)? = null) {
    if (onClick != null) IconButton(onClick, modifier.size(48.dp)) { Icon(icon, contentDescription = description, tint = color) }
    else Box(modifier.size(48.dp), Alignment.Center) { Icon(icon, contentDescription = description, tint = color, modifier = Modifier.size(20.dp)) }
}

/** What My Episodes says about an episode that is not simply on the phone, or null. */
internal fun exceptionText(state: ShownDownload, percent: Int?): String? = when (state) {
    ShownDownload.DOWNLOADED                           -> null
    ShownDownload.RUNNING                              -> if (percent == null) "Downloading" else "Downloading $percent%"
    ShownDownload.WAITING                              -> "Waiting to download"
    ShownDownload.FAILED                               -> "Download failed"
    ShownDownload.STREAM_FAILED                        -> "Cannot stream"
    ShownDownload.FILE_REMOVED                         -> "File removed"
    ShownDownload.AVAILABLE, ShownDownload.STREAM, ShownDownload.DELETED -> "Not downloaded"
}

@Composable
private fun ExceptionalState(episode: EpisodeEntity, actions: EpisodeActions, modifier: Modifier) {
    val state = actions.shownDownload(episode)
    val text = exceptionText(state, if (state == ShownDownload.RUNNING) actions.percent(episode) else null) ?: return
    val (color, action, onClick) = when (state) {
        ShownDownload.FAILED        -> Triple(MaterialTheme.colorScheme.error, "Retry") { actions.download(episode) }
        ShownDownload.STREAM_FAILED -> Triple(MaterialTheme.colorScheme.error, "Episode details") { actions.showDetails(episode) }
        ShownDownload.AVAILABLE, ShownDownload.STREAM, ShownDownload.DELETED -> Triple(MaterialTheme.colorScheme.primary, "Download") { actions.download(episode) }
        else                        -> Triple(MaterialTheme.colorScheme.onSurfaceVariant, null, null)
    }
    val tap = if (onClick == null) Modifier else Modifier.clickable(onClickLabel = action, role = Role.Button, onClick = onClick)
    Box(modifier.then(tap).heightIn(min = if (onClick == null) 0.dp else 48.dp).padding(horizontal = 4.dp), Alignment.Center) {
        Text(text, style = STATE_STYLE, color = color, maxLines = 1, softWrap = false)
    }
}

private val STATE_STYLE = TextStyle(fontSize = 12.5.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold)
