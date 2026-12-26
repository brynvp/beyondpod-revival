package com.wittrplayer.app.ui.screens.player

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Stop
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import com.wittrplayer.app.service.PlaybackSpeedPolicy
import com.wittrplayer.app.service.SleepTimer
import com.wittrplayer.app.ui.components.EpisodeMenu
import com.wittrplayer.app.ui.components.ExtraMenuItem
import com.wittrplayer.app.ui.components.FailureMessage
import com.wittrplayer.app.ui.components.MiddleText
import com.wittrplayer.app.ui.components.OptionPickerDialog
import com.wittrplayer.app.ui.components.rememberEpisodeActions
import com.wittrplayer.app.ui.frame.AppBar
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.ui.navigation.navigateOnce
import com.wittrplayer.app.ui.player.PlaybackViewModel

/**
 * The full player (§7.6), inside the sheet that comes up from the mini player: the artwork, the title and the podcast, the progress with
 * the time played and the time left, the buttons, the speed and the sleep timer, and the way to Up next and to the notes.
 *
 * Only the parts that show the position follow the player twice a second. The rest is drawn again when something about the episode changes.
 *
 * @param onClose takes the player away. Playback goes on, in the mini player
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun PlayerScreen(navController: NavController, viewModel: PlaybackViewModel, onOpenUpNext: () -> Unit, onClose: () -> Unit) {
    val isPlaying        by viewModel.isPlaying.collectAsState()
    val title            by viewModel.currentTitle.collectAsState()
    val artist           by viewModel.currentArtist.collectAsState()
    val artworkUri       by viewModel.artworkUri.collectAsState()
    val sleepTimer       by viewModel.sleepTimer.collectAsState()
    val isVideo          by viewModel.isVideoWithoutPicture.collectAsState()
    val currentEpisodeId by viewModel.currentEpisodeId.collectAsState()
    val pubDate          by viewModel.episodePubDate.collectAsState()
    val hasPrev          by viewModel.hasPrev.collectAsState()
    val hasNext          by viewModel.hasNext.collectAsState()
    val nextTitle        by viewModel.nextTitle.collectAsState()
    val playbackSpeed    by viewModel.playbackSpeed.collectAsState()
    val skipBack         by viewModel.skipBackSeconds.collectAsState()
    val skipForward      by viewModel.skipForwardSeconds.collectAsState()
    val currentEpisode   by viewModel.currentEpisode.collectAsState()
    val actions = rememberEpisodeActions(navController)
    var showSleepDialog  by rememberSaveable { mutableStateOf(false) }
    var showSpeedDialog  by rememberSaveable { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    Column(Modifier.fillMaxSize()) {
        AppBar(
            "Now playing", onBack = onClose,
            menuButton = {
                // Also for an episode whose podcast was removed: it has no other actions, but it must be possible to stop it.
                // Stopping is what a swipe to the left on the mini player does: both players close, the position is kept, and "Undo" brings it back
                EpisodeMenu(currentEpisode, actions, extras = listOf(ExtraMenuItem("Stop playback", Icons.Default.Stop) {
                    viewModel.closePlayer()
                    onClose()
                }))
            }
        )
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // As large as the screen allows, with room for what is below it
            val artwork = minOf(maxWidth - 96.dp, maxHeight * 0.36f, 320.dp).coerceAtLeast(96.dp)
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(Modifier.height(20.dp))
                Box(
                    Modifier.size(artwork).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    if (artworkUri != null) AsyncImage(
                        model = artworkUri, contentDescription = "Episode artwork", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
                    ) else Text("♪", style = MaterialTheme.typography.displayLarge, color = muted)
                }

                if (isVideo) Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer, shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.VideocamOff, contentDescription = null)
                        Spacer(Modifier.width(12.dp))
                        Text("This is a video episode. This version of the app plays only its sound.", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                currentEpisode?.playbackError?.takeIf { !isPlaying }?.let {
                    FailureMessage("Could not be played", it, Modifier.fillMaxWidth().padding(top = 12.dp))
                }

                Spacer(Modifier.height(18.dp))
                MiddleText(
                    title ?: "No episode playing", Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.titleLarge.copy(textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold), maxLines = 3
                )
                val below = listOfNotNull(artist?.takeIf { it.isNotBlank() }, pubDate?.takeIf { it > 0L }?.let(::formatDate)).joinToString(" · ")
                if (below.isNotEmpty()) MiddleText(
                    below, Modifier.fillMaxWidth().padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium.copy(textAlign = TextAlign.Center),
                    color = muted
                )

                Spacer(Modifier.height(12.dp))
                Progress(viewModel)

                // ── Previous, back, play or pause, forward, next ─────────────────────
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                    IconButton(onClick = viewModel::skipToPrev, enabled = hasPrev) {
                        Icon(Icons.Default.SkipPrevious, contentDescription = "Previous episode", modifier = Modifier.size(28.dp))
                    }
                    SkipButton(skipBack, isForward = false, onClick = viewModel::rewind)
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
                            if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(40.dp)
                        )
                    }
                    SkipButton(skipForward, isForward = true, onClick = viewModel::fastForward)
                    IconButton(onClick = viewModel::skipToNext, enabled = hasNext) {
                        Icon(Icons.Default.SkipNext, contentDescription = "Next episode", modifier = Modifier.size(28.dp))
                    }
                }

                // ── Speed and sleep timer ────────────────────────────────────────────
                FlowRow(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.Center, itemVerticalAlignment = Alignment.CenterVertically) {
                    // Tap for the next speed, long press to choose one
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .combinedClickable(
                                onClickLabel = "Next speed", onLongClickLabel = "Choose speed",
                                onLongClick = { showSpeedDialog = true }, onClick = viewModel::cyclePlaybackSpeed
                            )
                            .semantics { contentDescription = "Playback speed ${PlaybackSpeedPolicy.label(playbackSpeed)}" }
                            .heightIn(min = 48.dp).padding(horizontal = 20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(PlaybackSpeedPolicy.label(playbackSpeed), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    }
                    // Shows the time that is left while it runs
                    if (sleepTimer != SleepTimer.Off) {
                        TextButton(onClick = { showSleepDialog = true }, Modifier.heightIn(min = 48.dp)) {
                            Icon(Icons.Default.Bedtime, contentDescription = "Sleep timer")
                            Spacer(Modifier.width(4.dp))
                            if (sleepTimer == SleepTimer.EndOfEpisode) Text("Episode end") else SleepTime(viewModel)
                        }
                        if (sleepTimer is SleepTimer.At) {
                            TextButton(onClick = viewModel::extendSleepTimer, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
                                Text("+${SleepTimer.EXTRA_MINUTES} min")
                            }
                        }
                    } else {
                        IconButton(onClick = { showSleepDialog = true }) {
                            Icon(Icons.Default.Bedtime, contentDescription = "Set sleep timer", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }

                // ── Up next and Notes ────────────────────────────────────────────────
                // Below each other when they do not fit side by side: with large text "Notes" stood there letter by letter
                FlowRow(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(onClick = onOpenUpNext, Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Up next", softWrap = false)
                    }
                    val episodeId = currentEpisodeId?.takeIf { it > 0 && currentEpisode != null }
                    if (episodeId != null) OutlinedButton(
                        onClick = {
                            onClose()
                            navController.navigateOnce(Screen.EpisodeNotes.createRoute(episodeId))
                        },
                        Modifier.heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Notes, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Notes", softWrap = false)
                    }
                }
                Text(
                    if (nextTitle != null) "Next: $nextTitle" else "Nothing after this episode", style = MaterialTheme.typography.bodySmall, color = muted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp, bottom = 24.dp)
                )
            }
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

/** The slider with the time played and the time left. It seeks when the finger leaves it, not on the way. */
@Composable
private fun Progress(viewModel: PlaybackViewModel) {
    val currentPosition by viewModel.currentPosition.collectAsState()
    val duration by viewModel.duration.collectAsState()
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPosition by remember { mutableFloatStateOf(0f) }
    val shown = if (isScrubbing) (scrubPosition * duration).toLong() else currentPosition
    Slider(
        value = if (isScrubbing) scrubPosition else if (duration > 0L) (currentPosition.toFloat() / duration).coerceIn(0f, 1f) else 0f,
        onValueChange = { fraction ->
            isScrubbing = true
            scrubPosition = fraction
        },
        onValueChangeFinished = {
            if (duration > 0L) viewModel.seek((scrubPosition * duration).toLong())
            isScrubbing = false
        },
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Seek bar" }
    )
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        val style = MaterialTheme.typography.bodyMedium
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        Text(formatDuration(shown), style = style, color = muted, modifier = Modifier.semantics { contentDescription = "Played: ${formatDuration(shown)}" })
        Text(if (duration > 0L) "${formatDuration((duration - shown).coerceAtLeast(0L))} left" else "", style = style, color = muted)
    }
}

@Composable
private fun SleepTime(viewModel: PlaybackViewModel) {
    val remaining by viewModel.sleepTimerRemainingMs.collectAsState()
    Text(formatDuration(remaining))
}

/** Back or forward by the user's own amount, which the button shows. */
@Composable
private fun SkipButton(seconds: Int, isForward: Boolean, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(56.dp).semantics { contentDescription = "Skip ${if (isForward) "forward" else "back"} $seconds seconds" }
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Replay, contentDescription = null, modifier = Modifier.size(44.dp).graphicsLayer { scaleX = if (isForward) -1f else 1f })
            Text("$seconds", fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp).clearAndSetSemantics {})
        }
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
