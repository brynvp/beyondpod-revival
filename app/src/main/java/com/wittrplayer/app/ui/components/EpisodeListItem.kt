package com.wittrplayer.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistAddCheck
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.wittrplayer.app.data.settings.ListArtwork
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.local.entity.isFinished
import com.wittrplayer.app.data.parser.HtmlText
import com.wittrplayer.app.ui.screens.player.playingTime
import com.wittrplayer.app.ui.theme.EpisodeInProgress
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * What a card needs to know about the player and Up next. AppShell provides it. Everything is read through functions, so that only the
 * card of the episode that plays follows the player.
 *
 * @param duration of the episode in the player as the player knows it, which can differ from what its feed says, or 0
 * @param upNextIds the episode in the player and those that wait behind it
 * @param toggleUpNext "Add to Up next", or out of it again
 * @param addToUpNext several at once, at the end, for a selection
 * @param listArtwork the picture that My Episodes shows, the user's choice
 */
class CardPlayer(
    val playingId: () -> Long? = { null },
    val isPlaying: () -> Boolean = { false },
    val position: () -> Long = { 0L },
    val duration: () -> Long = { 0L },
    val playPause: () -> Unit = {},
    val upNextIds: () -> Set<Long> = { emptySet() },
    val toggleUpNext: (EpisodeEntity) -> Unit = {},
    val addToUpNext: (List<EpisodeEntity>) -> Unit = {},
    val listArtwork: () -> ListArtwork = { ListArtwork.PODCAST }
)

val LocalCardPlayer = staticCompositionLocalOf { CardPlayer() }

/** The space around a list of cards, and between two of them. */
val CARD_GAP = 10.dp

/** How a card is laid out. */
enum class CardStyle {
    /** The date and the podcast, the title, two lines of the notes, and the download state as an icon. */
    LIST,

    /**
     * My Episodes: the podcast on a line of its own, no notes, the date beside the length, and a download state only when it is the
     * exception, in words. Nearly everything there is downloaded, so a tick on every card says nothing.
     */
    MY_EPISODES
}

/**
 * An episode as a card (§12), the same in every list: the artwork, the date and the podcast, the title, two lines of the notes, and a row
 * with play or pause, the length or what is left, one download state, "Add to Up next" and the menu. A tap on the upper part opens
 * Episode details. Nothing here reacts to a swipe.
 *
 * @param onPlay starts this episode from the list it is in. The card itself pauses and continues the episode that is in the player
 * @param dragHandle while the user orders the list: a handle in place of "Add to Up next" and the menu
 * @param artwork which picture comes first, where the episode and its podcast both have one
 */
@Composable
fun EpisodeCard(
    episode: EpisodeEntity,
    onPlay: () -> Unit,
    actions: EpisodeActions,
    modifier: Modifier = Modifier,
    feedTitle: String? = null,
    feedImageUrl: Any? = null,
    extras: List<ExtraMenuItem> = emptyList(),
    dragHandle: Modifier? = null,
    elevation: Dp = 0.dp,
    style: CardStyle = CardStyle.LIST,
    artwork: ListArtwork = ListArtwork.EPISODE
) {
    val player = LocalCardPlayer.current
    val isCurrent by remember(episode.id) { derivedStateOf { player.playingId() == episode.id } }
    val isPlaying by remember(episode.id) { derivedStateOf { isCurrent && player.isPlaying() } }
    val isInUpNext by remember(episode.id) { derivedStateOf { episode.id in player.upNextIds() } }
    val time by remember(episode.id, episode.duration, episode.playPosition, episode.playState) {
        derivedStateOf { if (isCurrent) timeText(episode, player.position(), player.duration()) else timeText(episode, null) }
    }
    // With a solid colour: see-through text is too hard to read
    val isDimmed = episode.isFinished || episode.isArchived
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val isMyEpisodes = style == CardStyle.MY_EPISODES
    // While the user selects, the whole card ticks the episode and none of its buttons is there to be hit
    val selection = actions.selection
    val isSelecting = selection.isSelecting
    val isSelected = selection.isSelected(episode.id)
    val date = formatCardDate(episode.pubDate)

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(10.dp), shadowElevation = elevation,
        border = if (isSelected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = modifier.fillMaxWidth().padding(horizontal = CARD_GAP, vertical = CARD_GAP / 2)
    ) {
        Column(if (isSelecting) Modifier.toggleable(isSelected, role = Role.Checkbox) { selection.toggle(episode.id) } else Modifier) {
            Column(
                Modifier.fillMaxWidth()
                    .then(
                        if (isSelecting) Modifier
                        // A long press starts selecting. It ends when the finger moves, so scrolling and the panels keep their gestures,
                        // and there is none while the cards have handles to drag
                        else Modifier.combinedClickable(
                            onClickLabel = "Episode details", onLongClickLabel = "Select",
                            onLongClick = if (actions.canSelect && dragHandle == null) ({ selection.toggle(episode.id) }) else null
                        ) { actions.showDetails(episode) }
                    )
                    .padding(start = 12.dp, end = 12.dp, top = 12.dp)
            ) {
                Row {
                    Box(
                        Modifier.size(64.dp).alpha(if (isDimmed) 0.45f else 1f).clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        (if (artwork == ListArtwork.PODCAST) feedImageUrl ?: episode.imageUrl else episode.imageUrl ?: feedImageUrl)?.let {
                            AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isMyEpisodes) {
                                MiddleText(feedTitle.orEmpty().uppercase(), Modifier.weight(1f), style = PODCAST_STYLE, color = MaterialTheme.colorScheme.primary)
                            } else {
                                val meta = listOfNotNull(
                                    date.takeIf { it.isNotEmpty() }, feedTitle?.takeIf { it.isNotBlank() }, NO_LONGER_IN_FEED.takeIf { episode.isArchived }
                                ).joinToString(" · ")
                                MiddleText(meta, Modifier.weight(1f), style = META_STYLE, color = muted)
                            }
                            if (isCurrent) Icon(
                                Icons.AutoMirrored.Filled.VolumeUp, contentDescription = "In the player", tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(start = 6.dp).size(16.dp)
                            )
                            if (episode.isStarred) Icon(
                                Icons.Default.Favorite, contentDescription = "Favourite", tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(start = 6.dp).size(14.dp)
                            )
                            if (episode.isProtected && !actions.isOwnFile(episode)) Icon(
                                Icons.Default.Lock, contentDescription = "Protected from deletion", tint = muted,
                                modifier = Modifier.padding(start = 6.dp).size(14.dp)
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        MiddleText(
                            episode.title, style = titleStyle(style), maxLines = 3,
                            color = if (isDimmed) muted else MaterialTheme.colorScheme.onSurface
                        )
                        if (isMyEpisodes && episode.isArchived) Text(NO_LONGER_IN_FEED, style = META_STYLE, color = muted)
                    }
                }
                val description = remember(episode.description, isMyEpisodes) { if (isMyEpisodes) "" else HtmlText.plain(episode.description) }
                if (description.isNotEmpty()) Text(
                    description, style = MaterialTheme.typography.bodyMedium, color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 8.dp)
                )
                if (episode.playState == PlayState.IN_PROGRESS && episode.playedFraction > 0f) LinearProgressIndicator(
                    progress = { episode.playedFraction }, color = EpisodeInProgress, trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    gapSize = 0.dp, drawStopIndicator = {},
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).clearAndSetSemantics {}   // the time below says it
                )
            }
            if (isSelecting) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    listOf(time, date.replace(' ', '\u00A0').takeIf { isMyEpisodes }.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium, color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                )
                Box(Modifier.size(48.dp), Alignment.Center) {
                    Icon(
                        if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked, contentDescription = null,
                        tint = if (isSelected) MaterialTheme.colorScheme.primary else muted
                    )
                }
            } else Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { if (isCurrent) player.playPause() else onPlay() }) {
                    Icon(
                        if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isPlaying) "Pause ${episode.title}" else "Play ${episode.title}",
                        tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp)
                    )
                }
                if (isMyEpisodes) {
                    // The date stands here, in one piece, and the text may take a second line: at large text one line cut the time short
                    FlowRow(
                        Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            listOf(time, date.replace(' ', '\u00A0')).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = muted,
                            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 4.dp)
                        )
                        DownloadIndicator(episode, actions, onlyExceptions = true)
                    }
                } else {
                    Text(
                        time, style = MaterialTheme.typography.bodyMedium, color = muted, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    DownloadIndicator(episode, actions)
                }
                if (dragHandle != null) Box(dragHandle.size(56.dp, 48.dp), Alignment.Center) {
                    Icon(Icons.Default.DragHandle, contentDescription = "Drag to reorder", tint = muted)
                } else {
                IconButton(onClick = { player.toggleUpNext(episode) }, enabled = !isCurrent) {
                    Icon(
                        if (isInUpNext) Icons.AutoMirrored.Filled.PlaylistAddCheck else Icons.AutoMirrored.Filled.PlaylistAdd,
                        contentDescription = if (isInUpNext) "In Up next. Remove" else "Add to Up next",
                        tint = if (isCurrent) muted else MaterialTheme.colorScheme.primary
                    )
                }
                EpisodeMenu(episode, actions, muted, extras)
                }
            }
        }
    }
}

/** The card of an episode in a list that the user does not order. */
@Composable
fun EpisodeListItem(
    episode: EpisodeEntity,
    onClick: () -> Unit,
    actions: EpisodeActions,
    feedImageUrl: Any? = null,
    feedTitle: String? = null,
    modifier: Modifier = Modifier
) = EpisodeCard(episode, onClick, actions, modifier, feedTitle, feedImageUrl)

private const val NO_LONGER_IN_FEED = "No longer listed"
// In capitals and in the colour of the app, of regular weight
private val PODCAST_STYLE = TextStyle(fontSize = 12.5.sp, lineHeight = 17.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.04.em)
private val META_STYLE = TextStyle(fontSize = 12.5.sp, lineHeight = 17.sp)
private val TITLE_STYLE = TextStyle(fontSize = 16.5.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold)

/**
 * How the title of an episode is set. In My Episodes it is of regular weight, the owner's choice: size, colour and lines are those of every
 * other list, and a finished episode still differs by its grey title and its faded picture.
 */
internal fun titleStyle(style: CardStyle): TextStyle =
    if (style == CardStyle.MY_EPISODES) TITLE_STYLE.copy(fontWeight = FontWeight.Normal) else TITLE_STYLE

/** "38 min left" for an episode that was begun, else its length. Empty when the feed does not say how long it is. */
internal fun timeText(episode: EpisodeEntity, playerPosition: Long?, playerDuration: Long = 0L): String {
    val duration = playerDuration.takeIf { it > 0 && playerPosition != null } ?: episode.duration
    if (duration <= 0) return ""
    val played = playerPosition ?: episode.playPosition.takeIf { episode.playState == PlayState.IN_PROGRESS && it > 0 }
    return if (played == null) playingTime(duration) else "${playingTime((duration - played).coerceAtLeast(0))} left"
}

private val CARD_DATE = SimpleDateFormat("d MMM", Locale.getDefault())
private val CARD_DATE_WITH_YEAR = SimpleDateFormat("d MMM yyyy", Locale.getDefault())

private fun formatCardDate(epochMs: Long): String {
    if (epochMs == 0L) return ""
    val date = Date(epochMs)
    val isThisYear = Calendar.getInstance().get(Calendar.YEAR) == Calendar.getInstance().apply { time = date }.get(Calendar.YEAR)
    return (if (isThisYear) CARD_DATE else CARD_DATE_WITH_YEAR).format(date)
}
