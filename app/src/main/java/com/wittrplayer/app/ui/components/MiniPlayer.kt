package com.wittrplayer.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wittrplayer.app.data.settings.MiniPlayerSize
import com.wittrplayer.app.ui.frame.Artwork
import com.wittrplayer.app.ui.frame.BarText
import com.wittrplayer.app.ui.player.PlaybackViewModel
import com.wittrplayer.app.ui.screens.player.playingTime
import com.wittrplayer.app.ui.theme.LocalFrameColors

/**
 * The player below every screen but the full player (§7.6), as long as an episode is loaded, also when it is paused. The screens end
 * above it, so it never covers anything. A tap opens the full player, whose menu has "Stop playback". A swipe is for the side panels.
 */
@Composable
fun MiniPlayer(onTap: () -> Unit, viewModel: PlaybackViewModel, modifier: Modifier = Modifier) {
    val hasActiveEpisode by viewModel.hasActiveEpisode.collectAsState()
    val isPlaying        by viewModel.isPlaying.collectAsState()
    val title            by viewModel.currentTitle.collectAsState()
    val artist           by viewModel.currentArtist.collectAsState()
    val artworkUri       by viewModel.artworkUri.collectAsState()
    val size             by viewModel.miniPlayerSize.collectAsState()
    val position = viewModel.currentPosition.collectAsState()
    val duration = viewModel.duration.collectAsState()
    val left by remember { derivedStateOf { if (duration.value > 0) "${playingTime(duration.value - position.value)} left" else null } }

    AnimatedVisibility(visible = hasActiveEpisode, enter = slideInVertically { it }, exit = slideOutVertically { it }) {
        MiniPlayerBar(
            size, title.orEmpty(), left ?: artist.orEmpty(), artworkUri, isPlaying,
            progress = { if (duration.value > 0) (position.value.toFloat() / duration.value).coerceIn(0f, 1f) else 0f },
            onTap, viewModel::rewind, viewModel::togglePlayPause, viewModel::fastForward, modifier
        )
    }
}

/** The heights are minimums: with large text it grows. */
@Composable
internal fun MiniPlayerBar(
    size: MiniPlayerSize, title: String, details: String, artwork: Any?, isPlaying: Boolean, progress: () -> Float,
    onTap: () -> Unit, onRewind: () -> Unit, onPlayPause: () -> Unit, onForward: () -> Unit, modifier: Modifier = Modifier
) {
    val colors = LocalFrameColors.current
    val isLarge = size == MiniPlayerSize.LARGE
    Column(modifier.fillMaxWidth().background(colors.dock).testTag("mini_player")) {
        Box(Modifier.fillMaxWidth().height(3.dp).drawBehind {
            drawRect(colors.dockProgress, size = Size(this.size.width * progress(), this.size.height))
        })
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = "Open the player", onClick = onTap)
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .heightIn(min = if (isLarge) 93.dp else 61.dp)
                .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Artwork(artwork, if (isLarge) 66.dp else 40.dp)
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                // Between the picture and three buttons: with the largest text of the phone only a word of the title was left
                BarText {
                    Text(
                        title, style = if (isLarge) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold, color = colors.onDark, maxLines = if (isLarge) 2 else 1, overflow = TextOverflow.Ellipsis
                    )
                    if (details.isNotBlank()) Text(
                        details, style = if (isLarge) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall,
                        color = colors.onDarkMuted, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (isLarge) PlayerButton(Icons.Default.FastRewind, "Rewind", isLarge, onRewind)
            PlayerButton(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, if (isPlaying) "Pause" else "Play", isLarge, onPlayPause)
            PlayerButton(Icons.Default.FastForward, "Fast forward", isLarge, onForward)
        }
    }
}

@Composable
private fun PlayerButton(icon: ImageVector, description: String, isLarge: Boolean, onClick: () -> Unit) {
    IconButton(onClick) {
        Icon(icon, contentDescription = description, tint = LocalFrameColors.current.onDark, modifier = Modifier.size(if (isLarge) 32.dp else 24.dp))
    }
}
