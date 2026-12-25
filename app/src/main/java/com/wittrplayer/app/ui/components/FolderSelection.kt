package com.wittrplayer.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.ui.frame.AppBar

/**
 * "Select" in a folder: the books that the user ticked, to remove several at once. Kept by the screen, also when the phone is turned.
 *
 * @param menu the menu of a row, with "Select"
 * @param books what is ticked, of the books that are shown
 */
class FolderSelection(val selection: FeedSelection, val menu: FeedMenu, val books: List<FeedEntity>) {
    val isSelecting: Boolean get() = selection.ids != null
}

/**
 * @param shown the books of the folder as they are now. One that is gone is no longer ticked
 * @param menu the menu of the rows without "Select"
 * @param remove asks, once for all of them, and removes (FeedFixViewModel.askToRemove)
 */
@Composable
fun rememberFolderSelection(shown: List<FeedEntity>, menu: FeedMenu, remove: (List<FeedEntity>) -> Unit): FolderSelection {
    var ticked by rememberSaveable { mutableStateOf<ArrayList<Long>?>(null) }
    val stop = { ticked = null }
    fun toggle(id: Long) { ticked = ArrayList(ticked.orEmpty().let { if (id in it) it - id else it + id }) }
    BackHandler(enabled = ticked != null, onBack = stop)
    val ids = ticked?.toSet()
    return FolderSelection(
        FeedSelection(ids, ::toggle, stop, remove),
        FeedMenu(menu.play, menu.update, menu.edit, menu.remove, select = { toggle(it.id) }),
        shown.filter { ids != null && it.id in ids }
    )
}

/** In place of the title bar while the user selects. */
@Composable
fun SelectionBar(selected: List<FeedEntity>, selection: FeedSelection) =
    AppBar("${selected.size} selected", onBack = selection.stop, actions = { RemoveSelectedButton(selected.size) { selection.remove(selected) } })
