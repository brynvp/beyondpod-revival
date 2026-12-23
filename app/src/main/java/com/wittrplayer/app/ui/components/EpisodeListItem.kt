package com.wittrplayer.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.icons.filled.Stream
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.local.entity.isQueuedForStreaming
import com.wittrplayer.app.data.local.entity.shownDownloadState
import com.wittrplayer.app.ui.theme.EpisodeInProgress
import com.wittrplayer.app.ui.theme.EpisodeNew
import com.wittrplayer.app.ui.theme.EpisodePlayed
import com.wittrplayer.app.ui.theme.EpisodeStarred
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Episode row used in My Episodes and all episode list screens.
 *
 * Visual states per §12:
 *   NEW        → Blue (4dp) left border, bold title
 *   IN_PROGRESS → Orange left border + progress bar below title
 *   PLAYED     → 40% alpha (greyed out), no border
 *   STARRED    → Gold star icon
 *   DOWNLOADED → Green checkmark icon
 */
@Composable
fun EpisodeListItem(
    episode: EpisodeEntity,
    onClick: () -> Unit,
    actions: EpisodeActions,
    feedImageUrl: String? = null,
    feedTitle: String? = null,
    modifier: Modifier = Modifier
) {
    // The files of a folder feed are the user's own: nothing to download
    val onDownloadClick = { actions.download(episode) }.takeUnless { actions.isOwnFile(episode) }
    val borderColor = when (episode.playState) {
        PlayState.NEW         -> EpisodeNew
        PlayState.IN_PROGRESS -> EpisodeInProgress
        PlayState.PLAYED,
        PlayState.SKIPPED     -> null
    }
    // Greyed out: finished, or no longer in the feed. Both can still be played and downloaded.
    val alpha = if (episode.playState == PlayState.PLAYED || episode.isArchived) 0.4f else 1f

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "Play ${episode.title}", onClick = onClick)
            .alpha(alpha)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left state border
        if (borderColor != null) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(64.dp)
                    .background(borderColor, RoundedCornerShape(topEnd = 2.dp, bottomEnd = 2.dp))
            )
        } else {
            Spacer(Modifier.width(4.dp))
        }

        Spacer(Modifier.width(8.dp))

        // Artwork thumbnail — episode art preferred, falls back to feed art
        val artUrl = episode.imageUrl ?: feedImageUrl
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            if (artUrl != null) {
                AsyncImage(
                    model = artUrl,
                    contentDescription = "${episode.title} artwork",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxHeight()
                )
            }
        }

        Spacer(Modifier.width(12.dp))

        // Text content
        Column(modifier = Modifier.weight(1f)) {

            // Podcast name — above the episode title
            if (!feedTitle.isNullOrBlank()) {
                Text(
                    text = feedTitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
            }

            Text(
                text = episode.title,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = if (episode.playState == PlayState.NEW) FontWeight.Bold else FontWeight.Normal
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            // One-line description preview
            if (episode.description.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = episode.description.trim(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.height(2.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = formatDate(episode.pubDate),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                )
                // G5: Archived badge — episode no longer in RSS feed.
                // Shown in muted secondary colour so it's visible but not alarming.
                if (episode.isArchived) {
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.Default.Archive,
                        contentDescription = "No longer in feed",
                        tint = MaterialTheme.colorScheme.secondary.copy(alpha = 0.6f),
                        modifier = Modifier.size(12.dp)
                    )
                    Spacer(Modifier.width(2.dp))
                    Text(
                        text = "Archived",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.6f)
                    )
                }
            }

            // Progress bar for IN_PROGRESS episodes
            if (episode.playState == PlayState.IN_PROGRESS && episode.playedFraction > 0f) {
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { episode.playedFraction },
                    modifier = Modifier.fillMaxWidth(),
                    color = EpisodeInProgress,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }

            // Bottom action bar — download status inline below description
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = "Play",
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                    modifier = Modifier
                        .size(18.dp)
                        .clickable(onClickLabel = "Play", onClick = onClick)
                )
                Spacer(Modifier.width(4.dp))
                if (episode.duration > 0) {
                    Text(
                        text = formatDuration(episode.duration),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                    )
                }

                Spacer(Modifier.weight(1f))

                when (episode.shownDownloadState) {
                    DownloadStateEnum.NOT_DOWNLOADED, DownloadStateEnum.FAILED -> {
                        if (onDownloadClick != null) {
                            Row(
                                modifier = Modifier.clickable(onClick = onDownloadClick),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Download,
                                    contentDescription = "Download",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(3.dp))
                                Text(
                                    text = if (episode.shownDownloadState == DownloadStateEnum.FAILED) "RETRY" else "DOWNLOAD",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                    DownloadStateEnum.DELETED -> {
                        if (onDownloadClick == null) {
                            Text(
                                text = "File removed",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                            )
                        } else {
                            Row(
                                modifier = Modifier.clickable(onClick = onDownloadClick),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Re-download",
                                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(3.dp))
                                Text(
                                    text = "RE-DOWNLOAD",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
                                )
                            }
                        }
                    }
                    DownloadStateEnum.DOWNLOADING, DownloadStateEnum.QUEUED -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    DownloadStateEnum.DOWNLOADED -> { /* nothing shown — already on disk */ }
                }

                Spacer(Modifier.weight(1f))
            }
        }

        Spacer(Modifier.width(4.dp))

        // Right-side action column: starred indicator + download state icon + three-dot menu
        Column(horizontalAlignment = Alignment.End) {

            // Favourite heart (shows only when starred)
            if (episode.isStarred) {
                Icon(
                    imageVector = Icons.Default.Favorite,
                    contentDescription = "Favourite",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(14.dp)
                )
            }

            if (episode.isProtected && !actions.isOwnFile(episode)) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = "Protected from deletion",
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                    modifier = Modifier.size(14.dp)
                )
            }

            // Download state indicator — compact icon only, no tap action here
            val isDark = isSystemInDarkTheme()
            if (episode.isQueuedForStreaming) Icon(
                imageVector = Icons.Default.Stream,
                contentDescription = "Ready to stream",
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                modifier = Modifier.size(16.dp)
            ) else when (episode.shownDownloadState) {
                DownloadStateEnum.DOWNLOADED -> Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = "Downloaded",
                    tint = if (isDark)
                        MaterialTheme.colorScheme.tertiary.copy(alpha = 0.85f)
                    else
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                    modifier = Modifier.size(16.dp)
                )
                DownloadStateEnum.DOWNLOADING,
                DownloadStateEnum.QUEUED -> CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary
                )
                DownloadStateEnum.FAILED -> Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = "Download failed",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .clickable(onClickLabel = "Show why") { actions.showDetails(episode.id) }
                        .size(16.dp)
                )
                DownloadStateEnum.NOT_DOWNLOADED -> Icon(
                    imageVector = Icons.Default.Circle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f),
                    modifier = Modifier.size(8.dp)
                )
                DownloadStateEnum.DELETED -> { /* nothing — RE-DOWNLOAD in bottom bar is enough */ }
            }

            Spacer(Modifier.height(2.dp))

            EpisodeMenu(episode, actions, tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f))
        }

        Spacer(Modifier.width(4.dp))
    }
}

private val EPISODE_DATE_FMT_SAME_YEAR = SimpleDateFormat("MMM d",      Locale.getDefault())
private val EPISODE_DATE_FMT_PAST_YEAR = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())

private fun formatDate(epochMs: Long): String {
    if (epochMs == 0L) return ""
    val date = Date(epochMs)
    val currentYear = Calendar.getInstance().get(Calendar.YEAR)
    val epCal = Calendar.getInstance().apply { time = date }
    return if (epCal.get(Calendar.YEAR) == currentYear) {
        EPISODE_DATE_FMT_SAME_YEAR.format(date)
    } else {
        EPISODE_DATE_FMT_PAST_YEAR.format(date)
    }
}

private fun formatDuration(ms: Long): String {
    val hours = TimeUnit.MILLISECONDS.toHours(ms)
    val minutes = TimeUnit.MILLISECONDS.toMinutes(ms) % 60
    return if (hours > 0) "${hours}h ${minutes}m" else "${minutes}m"
}
