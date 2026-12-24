package com.wittrplayer.app.ui.components

import android.content.Context
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.repository.FeedHealth
import com.wittrplayer.app.data.repository.FeedRepository
import com.wittrplayer.app.data.repository.PlayChoice
import com.wittrplayer.app.data.repository.PlayFeed
import com.wittrplayer.app.service.FeedUpdateScheduler
import com.wittrplayer.app.service.NewQueue
import com.wittrplayer.app.service.PlaybackMessages
import com.wittrplayer.app.service.PlaybackService
import com.wittrplayer.app.ui.navigation.Screen
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class FeedMenuViewModel @Inject constructor(
    private val playFeed: PlayFeed, private val feeds: FeedRepository, private val scheduler: FeedUpdateScheduler,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val updating = mutableSetOf<Long>()

    /** Says when it is done, because in a list nothing else shows it. */
    fun update(feed: FeedEntity) {
        if (!updating.add(feed.id)) return
        viewModelScope.launch {
            PlaybackMessages.message.value = "Updating “${feed.title}”"
            scheduler.refreshByHand(feed.id, feeds.getFeedByIdFlow(feed.id))
            updating -= feed.id
            val now = feeds.getFeedById(feed.id) ?: return@launch
            PlaybackMessages.message.value = FeedHealth.describe(now) ?: "“${now.title}” is up to date."
        }
    }

    /** @param onOpen for a folder with several books, when none of them was begun */
    fun play(feed: FeedEntity, onOpen: () -> Unit = {}) {
        viewModelScope.launch {
            when (val choice = playFeed.choose(feed)) {
                is PlayChoice.Play     -> context.startService(PlaybackService.playListIntent(context, NewQueue(choice.episodeIds)))
                PlayChoice.OpenFolder  -> onOpen()
                PlayChoice.NothingLeft -> PlaybackMessages.message.value =
                    if (feed.isVirtualFeed) "You have finished this book. Open it to play a part again." else ALL_FINISHED_MESSAGE
            }
        }
    }
}

/**
 * What the menu of a podcast or folder does.
 *
 * @param select null where only one can be chosen
 */
class FeedMenu(
    val play: (FeedEntity) -> Unit, val update: (FeedEntity) -> Unit, val edit: (FeedEntity) -> Unit, val remove: (FeedEntity) -> Unit,
    val select: ((FeedEntity) -> Unit)? = null
)

/**
 * The same menu in every list.
 *
 * @param navigate opens a route
 */
@Composable
fun rememberFeedMenu(navigate: (route: String) -> Unit, fix: FeedFixViewModel, select: ((FeedEntity) -> Unit)? = null): FeedMenu {
    val viewModel: FeedMenuViewModel = hiltViewModel()
    return FeedMenu(
        play = { feed -> viewModel.play(feed) { navigate(Screen.FeedEpisodes.createRoute(feed.id)) } },
        update = viewModel::update,
        edit = { navigate(Screen.FeedSettings.createRoute(it.id)) },
        remove = fix::askToRemove,
        select = select
    )
}

/**
 * The row of a podcast or folder in a list. A long press and the button with three dots open the same menu. While the user selects
 * entries, a tap ticks the row instead. The long press takes the gesture only when the finger stays where it is, so scrolling and the
 * swipes of the panels work on the row as everywhere else.
 *
 * @param isSelected null when nothing is being selected
 */
@Composable
fun FeedMenuRow(
    feed: FeedEntity, menu: FeedMenu, onOpen: () -> Unit, padding: PaddingValues, modifier: Modifier = Modifier,
    isSelected: Boolean? = null, onToggle: () -> Unit = {}, content: @Composable RowScope.() -> Unit
) {
    var isOpen by remember { mutableStateOf(false) }
    Row(
        modifier.fillMaxWidth()
            .then(
                if (isSelected != null) Modifier.toggleable(isSelected, role = Role.Checkbox) { onToggle() }
                else Modifier.combinedClickable(onClickLabel = "Open", onLongClickLabel = "Show menu", onLongClick = { isOpen = true }, onClick = onOpen)
            )
            .padding(padding),
        verticalAlignment = Alignment.CenterVertically
    ) {
        content()
        if (isSelected != null) Box(Modifier.size(48.dp), Alignment.Center) { Checkbox(isSelected, onCheckedChange = null) }
        else Box {
            IconButton(onClick = { isOpen = true }) {
                Icon(Icons.Default.MoreVert, contentDescription = "Options for ${feed.title}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
                @Composable
                fun item(text: String, icon: ImageVector, action: (FeedEntity) -> Unit) = DropdownMenuItem(
                    text = { Text(text) }, leadingIcon = { Icon(icon, contentDescription = null) }, onClick = { isOpen = false; action(feed) }
                )
                item("Play", Icons.Default.PlayArrow, menu.play)
                item("Update", Icons.Default.Refresh, menu.update)
                item("Edit", Icons.Default.Tune, menu.edit)
                menu.select?.let { item("Select", Icons.Default.CheckBox, it) }
                item("Remove", Icons.Default.Delete, menu.remove)
            }
        }
    }
}

/** @param ids what is ticked, or null when nothing is being selected */
class FeedSelection(val ids: Set<Long>? = null, val toggle: (Long) -> Unit = {}, val stop: () -> Unit = {}, val remove: (List<FeedEntity>) -> Unit = {})

/** The buttons of a bar while the user selects entries. */
@Composable
fun RemoveSelectedButton(count: Int, onRemove: () -> Unit) =
    IconButton(onClick = onRemove, enabled = count > 0) { Icon(Icons.Default.Delete, contentDescription = "Remove selected") }

@Composable
fun StopSelectingButton(onStop: () -> Unit) = IconButton(onClick = onStop) { Icon(Icons.Default.Close, contentDescription = "Stop selecting") }
