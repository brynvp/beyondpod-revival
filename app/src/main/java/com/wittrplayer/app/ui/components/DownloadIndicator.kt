package com.wittrplayer.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Stream
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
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

/** The download state of [episode]. A row has exactly one of these and shows that state nowhere else. */
@Composable
fun DownloadIndicator(episode: EpisodeEntity, actions: EpisodeActions, modifier: Modifier = Modifier) {
    val muted = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
    val primary = MaterialTheme.colorScheme.primary
    val download = { actions.download(episode) }
    val tagged = modifier.testTag(DOWNLOAD_INDICATOR_TAG)
    when (actions.shownDownload(episode)) {
        ShownDownload.AVAILABLE    -> Label(tagged, Icons.Default.Download, "DOWNLOAD", primary, onClick = download)
        ShownDownload.STREAM       -> Label(tagged, Icons.Default.Stream, "DOWNLOAD", primary, "Ready to stream", download)
        ShownDownload.STREAM_FAILED ->
            Label(tagged, Icons.Default.Warning, "CANNOT PLAY", MaterialTheme.colorScheme.error, onClick = { actions.showDetails(episode) })
        ShownDownload.RUNNING      -> CircularProgressIndicator(tagged.size(16.dp), color = primary, strokeWidth = 2.dp)
        ShownDownload.WAITING      -> Label(tagged, Icons.Default.Schedule, "WAITING", muted)
        ShownDownload.DOWNLOADED   -> Icon(
            Icons.Default.CheckCircle, contentDescription = "Downloaded",
            tint = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.85f), modifier = tagged.size(16.dp)
        )
        ShownDownload.FAILED       ->
            Label(tagged, Icons.Default.Warning, "RETRY", MaterialTheme.colorScheme.error, "Download failed", download)
        ShownDownload.DELETED      -> Label(tagged, Icons.Default.Refresh, "RE-DOWNLOAD", muted, onClick = download)
        ShownDownload.FILE_REMOVED -> Label(tagged, null, "File removed", muted)
    }
}

@Composable
private fun Label(
    modifier: Modifier, icon: ImageVector?, text: String, color: Color, iconDescription: String? = null, onClick: (() -> Unit)? = null
) {
    Row(
        modifier = (if (onClick == null) modifier else modifier.clickable(onClick = onClick)).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = iconDescription, tint = color, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(3.dp))
        }
        Text(text, style = MaterialTheme.typography.labelSmall, color = color)
    }
}
