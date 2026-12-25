package com.wittrplayer.app.ui.components

import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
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
 */
@Composable
fun DownloadIndicator(episode: EpisodeEntity, actions: EpisodeActions, modifier: Modifier = Modifier) {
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
