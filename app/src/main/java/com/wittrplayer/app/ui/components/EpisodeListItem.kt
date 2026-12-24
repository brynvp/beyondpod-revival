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
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.wittrplayer.app.data.parser.HtmlText
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.ui.theme.EpisodeInProgress
import com.wittrplayer.app.ui.theme.EpisodeNew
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
 *   Download    → one [DownloadIndicator] in the bottom bar, and nothing about it anywhere else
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
    val borderColor = when (episode.playState) {
        PlayState.NEW         -> EpisodeNew
        PlayState.IN_PROGRESS -> EpisodeInProgress
        PlayState.PLAYED,
        PlayState.SKIPPED     -> null
    }
    // Greyed out: finished, or no longer in the feed. Both can still be played and downloaded.
    val isDimmed = episode.playState == PlayState.PLAYED || episode.isArchived

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "Play ${episode.title}", onClick = onClick)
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
                .alpha(if (isDimmed) 0.4f else 1f)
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
                    color = MaterialTheme.colorScheme.primary,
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
                color = if (isDimmed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            // One-line description preview
            val description = remember(episode.description) { HtmlText.plain(episode.description) }
            if (description.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.height(2.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = formatDate(episode.pubDate),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                // G5: Archived badge — episode no longer in RSS feed.
                // Shown in muted secondary colour so it's visible but not alarming.
                if (episode.isArchived) {
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.Default.Archive,
                        contentDescription = "No longer in feed",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(12.dp)
                    )
                    Spacer(Modifier.width(2.dp))
                    Text(
                        text = "Archived",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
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

            // Bottom action bar, with the only download state of the row
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = "Play",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(18.dp)
                        .clickable(onClickLabel = "Play", onClick = onClick)
                )
                Spacer(Modifier.width(4.dp))
                if (episode.duration > 0) {
                    Text(
                        text = formatDuration(episode.duration),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(Modifier.weight(1f))

                DownloadIndicator(episode, actions)

                Spacer(Modifier.weight(1f))
            }
        }

        Spacer(Modifier.width(4.dp))

        // Right-side action column: favourite, protection and three-dot menu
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
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp)
                )
            }

            Spacer(Modifier.height(2.dp))

            EpisodeMenu(episode, actions, tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
