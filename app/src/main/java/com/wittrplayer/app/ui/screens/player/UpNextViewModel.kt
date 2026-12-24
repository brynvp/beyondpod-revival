package com.wittrplayer.app.ui.screens.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wittrplayer.app.data.local.dao.QueueSnapshotDao
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.QueueSnapshotItemEntity
import com.wittrplayer.app.data.repository.EpisodeRepository
import com.wittrplayer.app.ui.components.UndoMessages
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** @param episode null when its feed was removed. The titles kept in the queue are shown then. */
data class QueueItem(val snapshotItem: QueueSnapshotItemEntity, val episode: EpisodeEntity?)

/**
 * The queue as the user sees it: the episode the player is at and what follows. Episodes before it are left out.
 *
 * @param current null when there is no queue
 */
data class UpNext(val snapshotId: Long = 0, val current: QueueItem? = null, val following: List<QueueItem> = emptyList()) {
    companion object {
        fun of(snapshotId: Long, items: List<QueueItem>, currentIndex: Int) =
            UpNext(snapshotId, items.getOrNull(currentIndex), items.drop(currentIndex + 1))
    }
}

/** Changes the queue through [QueueSnapshotDao] only, so no episode is touched (CLAUDE.md rule #1). */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class UpNextViewModel @Inject constructor(
    private val queueSnapshotDao: QueueSnapshotDao,
    private val episodeRepository: EpisodeRepository
) : ViewModel() {

    /** Null while it is being read. */
    val upNext: StateFlow<UpNext?> = queueSnapshotDao.getActiveSnapshot()
        .flatMapLatest { snapshot ->
            if (snapshot == null) flowOf(UpNext())
            else queueSnapshotDao.getSnapshotItems(snapshot.id).map { items ->
                UpNext.of(snapshot.id, items.map { QueueItem(it, episodeRepository.getEpisodeById(it.episodeId)) }, snapshot.currentItemIndex)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun remove(itemId: Long) = change {
        queueSnapshotDao.removeItem(itemId)?.let { removed -> UndoMessages.show("Removed from Up next") { queueSnapshotDao.restore(removed) } }
    }

    /** Saves the order after a drag: [itemIds] is everything after the current episode. */
    fun reorder(itemIds: List<Long>) = change { queueSnapshotDao.reorderAfterCurrent(itemIds) }

    /** Playback stops after the current episode. */
    fun clear() = change { queueSnapshotDao.removeAfterCurrent() }

    /** Also finishes when the user closes the sheet right after the change. */
    private fun change(block: suspend () -> Unit) {
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) { withContext(NonCancellable) { block() } }
    }
}
