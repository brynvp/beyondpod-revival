package com.wittrplayer.app.ui.screens.feeddetail

import androidx.compose.foundation.layout.PaddingValues
import com.wittrplayer.app.ui.components.CARD_GAP
import com.wittrplayer.app.ui.components.SelectionBar
import com.wittrplayer.app.ui.components.rememberFolderSelection
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import com.wittrplayer.app.data.repository.BookFolder
import com.wittrplayer.app.data.repository.FolderLevel
import com.wittrplayer.app.data.repository.FolderRow
import com.wittrplayer.app.ui.components.FeedFixDialogs
import com.wittrplayer.app.ui.components.FeedFixViewModel
import com.wittrplayer.app.ui.components.folderRows
import com.wittrplayer.app.ui.components.rememberFeedMenu
import com.wittrplayer.app.ui.frame.AppBar
import com.wittrplayer.app.ui.navigation.Screen
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import com.wittrplayer.app.ui.frame.clearOfPlayer

/** @param level null when there is nothing in the folder any more */
data class FolderUiState(val level: FolderLevel?)

@HiltViewModel
class FolderViewModel @Inject constructor(state: SavedStateHandle, folder: BookFolder) : ViewModel() {
    val path: String = checkNotNull(state[Screen.Folder.ARG_PATH])

    /** Null until it is read. */
    val state: StateFlow<FolderUiState?> = folder.level(checkNotNull(state[Screen.Folder.ARG_FEED_ID]), path)
        .map { level -> FolderUiState(level?.takeIf { it.rows.isNotEmpty() }) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

/** A folder without audio of its own, between a folder entry and its books. */
@Composable
fun FolderScreen(navController: NavController, viewModel: FolderViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    val leave = rememberLeave(navController)
    LaunchedEffect(state) { if (state != null && state?.level == null) leave() }

    val fix: FeedFixViewModel = hiltViewModel()
    val books = state?.level?.rows.orEmpty().mapNotNull { it.book }
    val selecting = rememberFolderSelection(books, rememberFeedMenu({ navController.navigate(it) }, fix), fix::askToRemove)
    FeedFixDialogs(fix, onRemoved = selecting.selection.stop)
    Scaffold(
        topBar = {
            if (selecting.isSelecting) SelectionBar(selecting.books, selecting.selection)
            else AppBar(viewModel.path.substringAfterLast('/'), onBack = { navController.popBackStack() })
        }
    ) { innerPadding ->
        LazyColumn(Modifier.padding(innerPadding).fillMaxSize(), contentPadding = PaddingValues(vertical = CARD_GAP / 2).clearOfPlayer()) {
            state?.level?.let { level ->
                folderRows(level, selecting.menu, onContinue = selecting.menu.play, selection = selecting.selection) { navController.open(level, it) }
            }
        }
    }
}

internal fun NavController.open(level: FolderLevel, row: FolderRow) =
    navigate(row.book?.let { Screen.FeedEpisodes.createRoute(it.id) } ?: Screen.Folder.createRoute(level.entry.id, row.path))

/** Goes back, but only while this screen is the one that is shown. What it shows can disappear twice: here and from a panel. */
@Composable
internal fun rememberLeave(navController: NavController): () -> Unit {
    val here = (LocalLifecycleOwner.current as? NavBackStackEntry)?.id
    return { if (navController.currentBackStackEntry?.id == here) navController.popBackStack() }
}
