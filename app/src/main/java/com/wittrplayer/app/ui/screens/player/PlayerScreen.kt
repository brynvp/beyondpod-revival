package com.wittrplayer.app.ui.screens.player

import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.saveable.rememberSaveable
import com.wittrplayer.app.ui.navigation.navigateOnce
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wittrplayer.app.ui.components.FailureMessage
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import com.wittrplayer.app.service.PlaybackSpeedPolicy
import com.wittrplayer.app.ui.frame.AppBar
import com.wittrplayer.app.service.SleepTimer
import com.wittrplayer.app.ui.components.EpisodeMenu
import com.wittrplayer.app.ui.components.ExtraMenuItem
import com.wittrplayer.app.ui.components.OptionPickerDialog
import com.wittrplayer.app.ui.components.rememberEpisodeActions
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.ui.player.PlaybackViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlayerScreen(
    navController: NavController,
    viewModel: PlaybackViewModel,
    onOpenUpNext: () -> Unit
) {
    val isPlaying        by viewModel.isPlaying.collectAsState()
    val title            by viewModel.currentTitle.collectAsState()
    val artist           by viewModel.currentArtist.collectAsState()
    val artworkUri       by viewModel.artworkUri.collectAsState()
    val currentPosition  by viewModel.currentPosition.collectAsState()
    val duration         by viewModel.duration.collectAsState()
    val sleepTimer       by viewModel.sleepTimer.collectAsState()
    val isVideo          by viewModel.isVideoWithoutPicture.collectAsState()
    val sleepTimerMs     by viewModel.sleepTimerRemainingMs.collectAsState()
    val description      by viewModel.episodeDescription.collectAsState()
    val currentEpisodeId by viewModel.currentEpisodeId.collectAsState()
    val pubDate          by viewModel.episodePubDate.collectAsState()
    val hasPrev          by viewModel.hasPrev.collectAsState()
    val hasNext          by viewModel.hasNext.collectAsState()
    val nextTitle        by viewModel.nextTitle.collectAsState()
    val playbackSpeed    by viewModel.playbackSpeed.collectAsState()

    var showSleepDialog  by rememberSaveable { mutableStateOf(false) }
    val currentEpisode   by viewModel.currentEpisode.collectAsState()
    val actions = rememberEpisodeActions(navController)
    var showSpeedDialog  by rememberSaveable { mutableStateOf(false) }

    // Scrubber drag state — seek fires only on finger-up (onValueChangeFinished), not every frame
    var isScrubbing      by remember { mutableStateOf(false) }
    var scrubPosition    by remember { mutableFloatStateOf(0f) }
    val displayProgress  = if (isScrubbing) scrubPosition
                           else if (duration > 0L) currentPosition.toFloat() / duration.toFloat()
                           else 0f

    Column(Modifier.fillMaxSize()) {
        AppBar(
            "Now playing", onBack = { navController.popBackStack() },   // playback continues, in the mini player
            menuButton = {
                // Also for an episode whose podcast was removed: it has no other actions, but it must be possible to stop it.
                // Stopping also closes the mini player. The position is kept
                EpisodeMenu(currentEpisode, actions, extras = listOf(ExtraMenuItem("Stop playback", Icons.Default.Stop) {
                    viewModel.stopPlayback()
                    navController.popBackStack()
                }))
            }
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(16.dp))

            // ── Artwork ───────────────────────────────────────────────────────────
            if (artworkUri != null) {
                AsyncImage(
                    model = artworkUri,
                    contentDescription = "Episode artwork",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(280.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(280.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "♪",
                        style = MaterialTheme.typography.displayLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (isVideo) {
                Spacer(Modifier.height(12.dp))
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp)
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.VideocamOff, contentDescription = null)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "This is a video episode. This version of the app plays only its sound.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }

            currentEpisode?.playbackError?.takeIf { !isPlaying }?.let {
                Spacer(Modifier.height(12.dp))
                FailureMessage("Could not be played", it, Modifier.fillMaxWidth().padding(horizontal = 24.dp))
            }

            Spacer(Modifier.height(24.dp))

            // ── Title + Podcast name + Date ───────────────────────────────────────
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = title ?: "No episode playing",
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
                if (!artist.isNullOrBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = artist!!,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (pubDate != null && pubDate!! > 0L) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = formatDate(pubDate!!),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            Spacer(Modifier.height(24.dp))

            // ── Progress scrubber — seeks on finger-up only to avoid jank ─────────
            Column(modifier = Modifier.padding(horizontal = 24.dp)) {
                Slider(
                    value = displayProgress,
                    onValueChange = { fraction ->
                        isScrubbing = true
                        scrubPosition = fraction
                    },
                    onValueChangeFinished = {
                        if (duration > 0L) viewModel.seek((scrubPosition * duration).toLong())
                        isScrubbing = false
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = "Seek bar" }
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val displayMs = if (isScrubbing) (scrubPosition * duration).toLong() else currentPosition
                    Text(
                        text = formatDuration(displayMs),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (duration > 0L) formatDuration(duration) else "--:--",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            // ── Playback controls ─────────────────────────────────────────────────
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Skip to previous episode
                IconButton(
                    onClick    = { viewModel.skipToPrev() },
                    enabled    = hasPrev,
                    modifier   = Modifier
                        .size(48.dp)
                        .semantics { contentDescription = "Previous episode" }
                ) {
                    Icon(
                        imageVector = Icons.Default.SkipPrevious,
                        contentDescription = null,
                        modifier = Modifier.size(28.dp),
                        tint = if (hasPrev) MaterialTheme.colorScheme.onSurface
                               else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
                    )
                }

                Spacer(Modifier.width(4.dp))

                // Rewind
                IconButton(
                    onClick = { viewModel.rewind() },
                    modifier = Modifier
                        .size(56.dp)
                        .semantics { contentDescription = "Rewind" }
                ) {
                    Icon(
                        imageVector = Icons.Default.Replay10,
                        contentDescription = null,
                        modifier = Modifier.size(36.dp)
                    )
                }

                Spacer(Modifier.width(8.dp))

                // Play / Pause (large, centred)
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .clickable(role = Role.Button) { viewModel.togglePlayPause() }
                        .semantics { contentDescription = if (isPlaying) "Pause" else "Play" },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(40.dp)
                    )
                }

                Spacer(Modifier.width(8.dp))

                // Fast-forward
                IconButton(
                    onClick = { viewModel.fastForward() },
                    modifier = Modifier
                        .size(56.dp)
                        .semantics { contentDescription = "Fast forward" }
                ) {
                    Icon(
                        imageVector = Icons.Default.Forward30,
                        contentDescription = null,
                        modifier = Modifier.size(36.dp)
                    )
                }

                Spacer(Modifier.width(4.dp))

                // Skip to next episode
                IconButton(
                    onClick    = { viewModel.skipToNext() },
                    enabled    = hasNext,
                    modifier   = Modifier
                        .size(48.dp)
                        .semantics { contentDescription = "Next episode" }
                ) {
                    Icon(
                        imageVector = Icons.Default.SkipNext,
                        contentDescription = null,
                        modifier = Modifier.size(28.dp),
                        tint = if (hasNext) MaterialTheme.colorScheme.onSurface
                               else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
                    )
                }
            }

            // ── Playback speed and sleep timer ────────────────────────────────────
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                // Tap for the next speed, long press to choose one
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .combinedClickable(
                            onClickLabel = "Next speed",
                            onLongClickLabel = "Choose speed",
                            onLongClick = { showSpeedDialog = true },
                            onClick = viewModel::cyclePlaybackSpeed
                        )
                        .semantics { contentDescription = "Playback speed ${PlaybackSpeedPolicy.label(playbackSpeed)}" }
                        .padding(horizontal = 20.dp, vertical = 14.dp)
                ) {
                    Text(
                        text = PlaybackSpeedPolicy.label(playbackSpeed),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                // Shows the time that is left while it runs
                if (sleepTimer != SleepTimer.Off) {
                    TextButton(onClick = { showSleepDialog = true }) {
                        Icon(Icons.Default.Bedtime, contentDescription = "Sleep timer")
                        Spacer(Modifier.width(4.dp))
                        Text(if (sleepTimer == SleepTimer.EndOfEpisode) "Episode end" else formatDuration(sleepTimerMs))
                    }
                    if (sleepTimer is SleepTimer.At) {
                        TextButton(onClick = viewModel::extendSleepTimer, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Text("+${SleepTimer.EXTRA_MINUTES} min")
                        }
                    }
                } else {
                    IconButton(onClick = { showSleepDialog = true }) {
                        Icon(Icons.Default.Bedtime, contentDescription = "Set sleep timer", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }

            Spacer(Modifier.height(24.dp))

            // ── Up next ───────────────────────────────────────────────────────────
            Surface(
                onClick = onOpenUpNext,
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp)
            ) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("Up next", style = MaterialTheme.typography.titleSmall)
                        Text(
                            nextTitle ?: "Nothing", style = MaterialTheme.typography.bodySmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(Modifier.height(24.dp))

            // ── Episode description (tap → full notes) ────────────────────────────
            if (description.isNotBlank() && currentEpisodeId != null && currentEpisodeId!! > 0) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                ) {
                    Text(
                        text = "Episode Notes",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                currentEpisodeId?.let { navController.navigateOnce(Screen.EpisodeNotes.createRoute(it)) }
                            }
                            .semantics { contentDescription = "Episode notes — tap to read full description" }
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Read more…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable {
                            currentEpisodeId?.let { navController.navigateOnce(Screen.EpisodeNotes.createRoute(it)) }
                        }
                    )
                }
            }

            Spacer(Modifier.height(32.dp))
        }
    }

    if (showSpeedDialog) {
        OptionPickerDialog(
            title     = "Playback speed",
            options   = PlaybackSpeedPolicy.SPEEDS,
            current   = playbackSpeed,
            label     = PlaybackSpeedPolicy::label,
            onSelect  = viewModel::setPlaybackSpeed,
            onDismiss = { showSpeedDialog = false },
            note      = "If this playlist or podcast has its own speed, this changes that. Otherwise it changes the speed for all podcasts."
        )
    }

    // ── Sleep timer dialog (outside Column so it overlays correctly) ──────────
    if (showSleepDialog) {
        SleepTimerDialog(
            isActive = sleepTimer != SleepTimer.Off,
            onDismiss = { showSleepDialog = false },
            onSelect = { minutes ->
                viewModel.setSleepTimer(minutes)
                showSleepDialog = false
            },
            onEpisodeEnd = {
                viewModel.sleepAtEpisodeEnd()
                showSleepDialog = false
            },
            onCancel = {
                viewModel.cancelSleepTimer()
                showSleepDialog = false
            }
        )
    }
}

// ── Sleep timer dialog ────────────────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SleepTimerDialog(
    isActive: Boolean,
    onDismiss: () -> Unit,
    onSelect: (minutes: Int) -> Unit,
    onEpisodeEnd: () -> Unit,
    onCancel: () -> Unit
) {
    var custom by rememberSaveable { mutableStateOf("") }
    val customMinutes = SleepTimer.parseMinutes(custom)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sleep timer") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                FilledTonalButton(onClick = onEpisodeEnd, modifier = Modifier.fillMaxWidth()) { Text("End of episode") }
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SleepTimer.MINUTES.forEach { minutes ->
                        OutlinedButton(onClick = { onSelect(minutes) }) { Text("$minutes min") }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = custom,
                        onValueChange = { custom = it },
                        label = { Text("Other, in minutes") },
                        singleLine = true,
                        isError = custom.isNotBlank() && customMinutes == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { customMinutes?.let(onSelect) }, enabled = customMinutes != null) { Text("Set") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        dismissButton = {
            if (isActive) TextButton(onClick = onCancel) { Text("Cancel timer", color = MaterialTheme.colorScheme.error) }
        }
    )
}

// ── Helpers ───────────────────────────────────────────────────────────────────

private fun formatDuration(ms: Long): String {
    val totalSec = ms / 1000L
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

private fun formatDate(ms: Long): String {
    val sdf = java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.getDefault())
    return sdf.format(java.util.Date(ms))
}
