package com.wittrplayer.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.runtime.saveable.rememberSaveable
import com.wittrplayer.app.data.local.dao.MAX_SQL_LIST
import kotlinx.coroutines.flow.first
import com.wittrplayer.app.ui.navigation.navigateOnce
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlaylistRemove
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.local.entity.isFinished
import com.wittrplayer.app.data.local.entity.isOnItsWay
import com.wittrplayer.app.data.repository.DownloadRepository
import com.wittrplayer.app.data.repository.EpisodeRepository
import com.wittrplayer.app.data.repository.FeedRepository
import com.wittrplayer.app.ui.navigation.Screen
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** One line in the menu of an episode. */
enum class EpisodeAction {
    ADD_TO_MY_EPISODES, REMOVE_FROM_MY_EPISODES, DETAILS, MARK_PLAYED, MARK_UNPLAYED, DOWNLOAD, CANCEL_DOWNLOAD,
    DELETE_DOWNLOAD, PROTECT, UNPROTECT, ADD_FAVOURITE, REMOVE_FAVOURITE, SHARE, SELECT;

    companion object {
        /**
         * What the menu of [episode] offers now, in this order.
         *
         * @param isOwnFile true in a folder feed. Its files belong to the user: the app neither downloads nor deletes
         *                  them, so there is nothing to protect either.
         * @param canSelect in a list where several episodes can be ticked, which "Select" starts
         */
        fun of(episode: EpisodeEntity, isOwnFile: Boolean, canSelect: Boolean = false): List<EpisodeAction> = buildList {
            add(if (episode.isInMyEpisodes) REMOVE_FROM_MY_EPISODES else ADD_TO_MY_EPISODES)
            add(DETAILS)
            if (canSelect) add(SELECT)
            if (!episode.isFinished) add(MARK_PLAYED)
            if (episode.playState != PlayState.NEW) add(MARK_UNPLAYED)
            if (!isOwnFile) {
                add(when {
                    episode.isOnItsWay                                    -> CANCEL_DOWNLOAD
                    episode.downloadState == DownloadStateEnum.DOWNLOADED -> DELETE_DOWNLOAD
                    else                                                  -> DOWNLOAD
                })
                add(if (episode.isProtected) UNPROTECT else PROTECT)
            }
            add(if (episode.isStarred) REMOVE_FAVOURITE else ADD_FAVOURITE)
            add(SHARE)
        }
    }
}

/** Does what the user picks in the menu of an episode. Every list of episodes uses it, through [rememberEpisodeActions]. */
@HiltViewModel
class EpisodeActionsViewModel @Inject constructor(
    private val episodeRepository: EpisodeRepository,
    private val downloadRepository: DownloadRepository,
    private val feedRepository: FeedRepository
) : ViewModel() {

    /** The feeds that show a folder on the device, see [EpisodeAction.of]. */
    val folderFeedIds: StateFlow<Set<Long>> = feedRepository.getAllFeeds()
        .map { feeds -> feeds.filter { it.isVirtualFeed }.map { it.id }.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    private val active = downloadRepository.getActiveDownloads().shareIn(viewModelScope, SharingStarted.WhileSubscribed(1_000), replay = 1)

    /** Downloads that the system has but does nothing with now, from the same source as the Downloads screen. */
    val waitingIds: StateFlow<Set<Long>> = active
        .map { downloads -> downloads.filter { it.progress.stage.isWaiting }.map { it.episode.id }.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(1_000), emptySet())

    /** How far each running download is, in whole percent. One whose size is not known is left out. */
    val percents: StateFlow<Map<Long, Int>> = active
        .map { downloads -> downloads.mapNotNull { download -> download.progress.fraction?.let { download.episode.id to (it * 100).toInt() } }.toMap() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(1_000), emptyMap())

    private val _downloadToConfirm = MutableStateFlow<Long?>(null)

    /** Set while a download waits for the user to allow mobile data. */
    val downloadToConfirm: StateFlow<Long?> = _downloadToConfirm.asStateFlow()

    fun episodeFlow(episodeId: Long): Flow<EpisodeEntity?> = episodeRepository.getEpisodeFlow(episodeId)

    /** Downloads an episode, asking first when Wi-Fi only is on and the network is metered. */
    fun download(episode: EpisodeEntity) = launch {
        if (downloadRepository.checkMobileDownloadBlocked(episode.feedId)) _downloadToConfirm.value = episode.id
        else downloadRepository.enqueueDownload(episode.id)
    }

    fun confirmMobileDownload() {
        val episodeId = _downloadToConfirm.value ?: return
        _downloadToConfirm.value = null
        launch { downloadRepository.enqueueDownload(episodeId, mobileAllowed = true) }
    }

    fun dismissMobileDownload() { _downloadToConfirm.value = null }

    fun cancelDownload(episodeId: Long) = launch { downloadRepository.cancelDownload(episodeId) }

    private val _downloadToDelete = MutableStateFlow<EpisodeEntity?>(null)

    /** Set while the user is asked whether a file may go. */
    val downloadToDelete: StateFlow<EpisodeEntity?> = _downloadToDelete.asStateFlow()

    fun askToDelete(episode: EpisodeEntity) { _downloadToDelete.value = episode }
    fun keepDownload() { _downloadToDelete.value = null }

    /** The repository refuses when the episode has been protected in the meantime. */
    fun deleteDownload() {
        val episode = _downloadToDelete.value ?: return
        _downloadToDelete.value = null
        launch { downloadRepository.deleteDownload(episode.id) }
    }

    private val _bulkDelete = MutableStateFlow<BulkDelete?>(null)

    /** Set while the user is asked whether the files of several episodes may go. */
    val bulkDelete: StateFlow<BulkDelete?> = _bulkDelete.asStateFlow()

    private val _bulkDownload = MutableStateFlow<List<EpisodeEntity>?>(null)

    /** Set while the downloads of several episodes wait for the user to allow mobile data. */
    val bulkDownload: StateFlow<List<EpisodeEntity>?> = _bulkDownload.asStateFlow()

    /**
     * Does [action] for the episodes with [ids], in that order, leaving out those it does nothing for. Everything goes the way it does
     * for one episode: deleting asks first, a protected episode keeps its file, a download on mobile data asks, and what leaves a
     * list can be undone.
     *
     * @param upNextIds what plays now or waits behind it
     * @param addToUpNext adds the episodes it is given at the end of Up next, with its own "Undo"
     */
    fun runBulk(action: BulkAction, ids: List<Long>, upNextIds: Set<Long>, addToUpNext: (List<EpisodeEntity>) -> Unit) = launch {
        val folders = feedRepository.getAllFeeds().first().filter { it.isVirtualFeed }.map { it.id }.toSet()
        val byId = ids.chunked(MAX_SQL_LIST).flatMap { episodeRepository.getEpisodesByIds(it) }.associateBy { it.id }
        val selected = ids.mapNotNull { byId[it] }
        val targets = selected.filter { action.appliesTo(it, it.feedId in folders, it.id in upNextIds) }
        when (action) {
            BulkAction.DOWNLOAD -> {
                val isBlocked = targets.map { it.feedId }.distinct().any { downloadRepository.checkMobileDownloadBlocked(it) }
                if (isBlocked) _bulkDownload.value = targets else targets.forEach { downloadRepository.enqueueDownload(it.id) }
            }
            BulkAction.DELETE_DOWNLOAD -> {
                val protectedKept = selected.count { it.isProtected && it.downloadState == DownloadStateEnum.DOWNLOADED && it.feedId !in folders }
                if (targets.isNotEmpty() || protectedKept > 0) _bulkDelete.value = BulkDelete(targets, protectedKept)
            }
            BulkAction.MARK_PLAYED -> {
                // It also takes the episodes out of My Episodes, so it can be undone like any removal from a list
                val marked = episodeRepository.markAllPlayed(targets.map { it.id })
                if (marked.count > 0) UndoMessages.show(if (marked.count == 1) "Marked 1 episode as played" else "Marked ${marked.count} episodes as played") {
                    episodeRepository.undoMarkPlayed(marked)
                }
            }
            BulkAction.MARK_UNPLAYED -> targets.forEach { episodeRepository.markUnplayed(it.id) }
            BulkAction.ADD_TO_MY_EPISODES -> targets.forEach { episodeRepository.addToMyEpisodes(it.id) }
            BulkAction.REMOVE_FROM_MY_EPISODES -> {
                val removed = targets.mapNotNull { episodeRepository.removeFromMyEpisodes(it.id) }
                if (removed.isNotEmpty()) UndoMessages.show(if (removed.size == 1) "Removed from My Episodes" else "Removed ${removed.size} from My Episodes") {
                    removed.asReversed().forEach { episodeRepository.restoreToMyEpisodes(it) }   // the last one out goes back first, each to its place
                }
            }
            BulkAction.ADD_TO_UP_NEXT -> if (targets.isNotEmpty()) addToUpNext(targets)
        }
    }

    fun confirmBulkDownload() {
        val episodes = _bulkDownload.value ?: return
        _bulkDownload.value = null
        launch { episodes.forEach { downloadRepository.enqueueDownload(it.id, mobileAllowed = true) } }
    }

    fun dismissBulkDownload() { _bulkDownload.value = null }

    /** The repository refuses each episode that has been protected in the meantime. */
    fun confirmBulkDelete() {
        val delete = _bulkDelete.value ?: return
        _bulkDelete.value = null
        launch { delete.episodes.forEach { downloadRepository.deleteDownload(it.id) } }
    }

    fun dismissBulkDelete() { _bulkDelete.value = null }

    fun addToMyEpisodes(episodeId: Long) = launch { episodeRepository.addToMyEpisodes(episodeId) }
    fun removeFromMyEpisodes(episodeId: Long) = launch {
        val removed = episodeRepository.removeFromMyEpisodes(episodeId) ?: return@launch
        UndoMessages.show("Removed from My Episodes") { episodeRepository.restoreToMyEpisodes(removed) }
    }
    fun markPlayed(episodeId: Long) = launch { episodeRepository.batchMarkPlayed(listOf(episodeId)) }
    fun markUnplayed(episodeId: Long) = launch { episodeRepository.markUnplayed(episodeId) }
    fun setProtected(episodeId: Long, isProtected: Boolean) = launch { episodeRepository.setProtected(episodeId, isProtected) }
    fun setFavourite(episodeId: Long, isFavourite: Boolean) = launch { episodeRepository.setFavourite(episodeId, isFavourite) }

    fun share(context: Context, episode: EpisodeEntity) = launch {
        feedRepository.getFeedById(episode.feedId)?.let { ShareEpisode.start(context, episode, it) }
    }

    private fun launch(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }
}

/** The actions for the episodes on one screen. */
class EpisodeActions(
    private val viewModel: EpisodeActionsViewModel,
    private val context: Context,
    private val folderFeedIds: Set<Long>,
    private val waitingIds: Set<Long>,
    private val percents: () -> Map<Long, Int> = { emptyMap() },
    val selection: EpisodeSelection = EpisodeSelection(),
    val canSelect: Boolean = false,
    private val openDetails: (Long) -> Unit
) {
    /** A bulk action of the selection, see [EpisodeActionsViewModel.runBulk]. */
    fun runBulk(action: BulkAction, ids: List<Long>, player: CardPlayer) = viewModel.runBulk(action, ids, player.upNextIds(), player.addToUpNext)

    /** How far the download of [episode] is, or null. Read it where it is shown: it changes often. */
    fun percent(episode: EpisodeEntity): Int? = percents()[episode.id]

    fun isOwnFile(episode: EpisodeEntity) = episode.feedId in folderFeedIds
    fun shownDownload(episode: EpisodeEntity) = ShownDownload.of(episode, isOwnFile(episode), isWaiting = episode.id in waitingIds)
    fun showDetails(episode: EpisodeEntity) = openDetails(episode.id)
    fun download(episode: EpisodeEntity) = viewModel.download(episode)
    fun episodeFlow(episodeId: Long) = viewModel.episodeFlow(episodeId)

    fun run(action: EpisodeAction, episode: EpisodeEntity) = when (action) {
        EpisodeAction.ADD_TO_MY_EPISODES      -> viewModel.addToMyEpisodes(episode.id)
        EpisodeAction.REMOVE_FROM_MY_EPISODES -> viewModel.removeFromMyEpisodes(episode.id)
        EpisodeAction.DETAILS                 -> openDetails(episode.id)
        EpisodeAction.MARK_PLAYED             -> viewModel.markPlayed(episode.id)
        EpisodeAction.MARK_UNPLAYED           -> viewModel.markUnplayed(episode.id)
        EpisodeAction.DOWNLOAD                -> viewModel.download(episode)
        EpisodeAction.CANCEL_DOWNLOAD         -> viewModel.cancelDownload(episode.id)
        EpisodeAction.DELETE_DOWNLOAD         -> viewModel.askToDelete(episode)
        EpisodeAction.PROTECT                 -> viewModel.setProtected(episode.id, true)
        EpisodeAction.UNPROTECT               -> viewModel.setProtected(episode.id, false)
        EpisodeAction.ADD_FAVOURITE           -> viewModel.setFavourite(episode.id, true)
        EpisodeAction.REMOVE_FAVOURITE        -> viewModel.setFavourite(episode.id, false)
        EpisodeAction.SHARE                   -> viewModel.share(context, episode)
        EpisodeAction.SELECT                  -> selection.toggle(episode.id)
    }
}

/** Call this once on a screen with episodes. It also shows the questions about mobile data and about deleting a file. */
/** @param canSelect true on a screen with a list in which several episodes can be ticked. It shows [EpisodeSelectionBar] while that goes on */
@Composable
fun rememberEpisodeActions(
    navController: NavController,
    viewModel: EpisodeActionsViewModel = hiltViewModel(),
    canSelect: Boolean = false
): EpisodeActions {
    val context = LocalContext.current
    val folderFeedIds by viewModel.folderFeedIds.collectAsState()
    val waitingIds by viewModel.waitingIds.collectAsStateWithLifecycle()   // nothing asks for progress in the background
    val downloadToConfirm by viewModel.downloadToConfirm.collectAsState()
    if (downloadToConfirm != null) {
        MobileDownloadDialog(
            onConfirm = viewModel::confirmMobileDownload,
            onOpenSettings = { navController.navigate(Screen.Settings.route) },
            onDismiss = viewModel::dismissMobileDownload
        )
    }
    val downloadToDelete by viewModel.downloadToDelete.collectAsState()
    downloadToDelete?.let { DeleteDownloadDialog(it.title, onDelete = viewModel::deleteDownload, onDismiss = viewModel::keepDownload) }
    val percents = viewModel.percents.collectAsStateWithLifecycle()
    val selection = rememberSaveable(saver = EpisodeSelection.Saver) { EpisodeSelection() }
    BackHandler(enabled = selection.isSelecting, onBack = selection::stop)
    val bulkDelete by viewModel.bulkDelete.collectAsState()
    bulkDelete?.let { BulkDeleteDialog(it, onDelete = viewModel::confirmBulkDelete, onDismiss = viewModel::dismissBulkDelete) }
    val bulkDownload by viewModel.bulkDownload.collectAsState()
    if (bulkDownload != null) MobileDownloadDialog(
        onConfirm = viewModel::confirmBulkDownload,
        onOpenSettings = { viewModel.dismissBulkDownload(); navController.navigate(Screen.Settings.route) },
        onDismiss = viewModel::dismissBulkDownload
    )
    return remember(viewModel, context, folderFeedIds, waitingIds, navController, canSelect) {
        EpisodeActions(viewModel, context, folderFeedIds, waitingIds, { percents.value }, selection, canSelect) { navController.navigateOnce(Screen.EpisodeNotes.createRoute(it)) }
    }
}

@Composable
internal fun DeleteDownloadDialog(title: String, onDelete: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete download?") },
        text = { Text("The file of “$title” is deleted from this phone. What you played is kept.") },
        confirmButton = { TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** A line in the menu that only one place has, such as "Remove from Up next". */
class ExtraMenuItem(val label: String, val icon: ImageVector, val onClick: () -> Unit)

/**
 * The menu button of an episode, the same in every list and in the player.
 *
 * @param episode null for one whose podcast was removed. The menu then has only [extras].
 * @param extras shown first, in this order
 */
@Composable
fun EpisodeMenu(
    episode: EpisodeEntity?,
    actions: EpisodeActions,
    tint: Color = LocalContentColor.current,
    extras: List<ExtraMenuItem> = emptyList()
) {
    var isExpanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { isExpanded = true }) {
            Icon(Icons.Default.MoreVert, contentDescription = "More options", tint = tint)
        }
        DropdownMenu(expanded = isExpanded, onDismissRequest = { isExpanded = false }) {
            extras.forEach { extra ->
                DropdownMenuItem(
                    text = { Text(extra.label) },
                    leadingIcon = { Icon(extra.icon, contentDescription = null) },
                    onClick = {
                        isExpanded = false
                        extra.onClick()
                    }
                )
            }
            if (episode == null) return@DropdownMenu
            // Not every list follows the database, so the menu does that itself while it is open
            val flow = remember(episode.id) { actions.episodeFlow(episode.id) }
            val current = flow.collectAsState(episode).value ?: episode
            EpisodeAction.of(current, actions.isOwnFile(current), actions.canSelect).forEach { action ->
                val isVetoed = action == EpisodeAction.DELETE_DOWNLOAD && current.isProtected
                DropdownMenuItem(
                    text = { Text(if (isVetoed) "Delete download (protected)" else action.label) },
                    leadingIcon = { Icon(action.icon, contentDescription = null, tint = action.tint) },
                    enabled = !isVetoed,
                    onClick = {
                        isExpanded = false
                        actions.run(action, current)
                    }
                )
            }
        }
    }
}

private val EpisodeAction.label: String
    get() = when (this) {
        EpisodeAction.ADD_TO_MY_EPISODES      -> "Add to My Episodes"
        EpisodeAction.REMOVE_FROM_MY_EPISODES -> "Remove from My Episodes"
        EpisodeAction.DETAILS                 -> "Episode details"
        EpisodeAction.MARK_PLAYED             -> "Mark as played"
        EpisodeAction.MARK_UNPLAYED           -> "Mark as unplayed"
        EpisodeAction.DOWNLOAD                -> "Download"
        EpisodeAction.CANCEL_DOWNLOAD         -> "Cancel download"
        EpisodeAction.DELETE_DOWNLOAD         -> "Delete download"
        EpisodeAction.PROTECT                 -> "Protect from deletion"
        EpisodeAction.UNPROTECT               -> "Remove protection"
        EpisodeAction.ADD_FAVOURITE           -> "Add favourite"
        EpisodeAction.REMOVE_FAVOURITE        -> "Remove favourite"
        EpisodeAction.SHARE                   -> "Share"
        EpisodeAction.SELECT                  -> "Select"
    }

private val EpisodeAction.icon: ImageVector
    get() = when (this) {
        EpisodeAction.ADD_TO_MY_EPISODES      -> Icons.AutoMirrored.Filled.PlaylistAdd
        EpisodeAction.REMOVE_FROM_MY_EPISODES -> Icons.Default.PlaylistRemove
        EpisodeAction.DETAILS                 -> Icons.Outlined.Info
        EpisodeAction.MARK_PLAYED             -> Icons.Default.CheckCircle
        EpisodeAction.MARK_UNPLAYED           -> Icons.Default.RadioButtonUnchecked
        EpisodeAction.DOWNLOAD                -> Icons.Default.Download
        EpisodeAction.CANCEL_DOWNLOAD         -> Icons.Default.Close
        EpisodeAction.DELETE_DOWNLOAD         -> Icons.Default.Delete
        EpisodeAction.PROTECT                 -> Icons.Default.Lock
        EpisodeAction.UNPROTECT               -> Icons.Default.LockOpen
        EpisodeAction.ADD_FAVOURITE           -> Icons.Default.FavoriteBorder
        EpisodeAction.REMOVE_FAVOURITE        -> Icons.Default.Favorite
        EpisodeAction.SHARE                   -> Icons.Default.Share
        EpisodeAction.SELECT                  -> Icons.Default.CheckBox
    }

private val EpisodeAction.tint: Color
    @Composable get() = when (this) {
        EpisodeAction.DELETE_DOWNLOAD, EpisodeAction.ADD_FAVOURITE, EpisodeAction.REMOVE_FAVOURITE -> MaterialTheme.colorScheme.error
        else -> LocalContentColor.current
    }
