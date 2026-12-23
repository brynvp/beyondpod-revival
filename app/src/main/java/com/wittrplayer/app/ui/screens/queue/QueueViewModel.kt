package com.wittrplayer.app.ui.screens.queue

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.wittrplayer.app.data.local.dao.QueueSnapshotDao
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.QueueSnapshotEntity
import com.wittrplayer.app.data.local.entity.QueueSnapshotItemEntity
import com.wittrplayer.app.data.repository.EpisodeRepository
import javax.inject.Inject
import kotlinx.coroutines.withContext

data class QueueItem(
    val snapshotItem: QueueSnapshotItemEntity,
    val episode: EpisodeEntity?  // null = episode was deleted from DB; use snapshotItem fields as fallback
)

sealed interface QueueUiState {
    data object Empty : QueueUiState
    data class Active(
        val snapshot: QueueSnapshotEntity,
        val items: List<QueueItem>
    ) : QueueUiState
}

/**
 * ViewModel for QueueScreen.
 *
 * **Queue immutability rule (CLAUDE.md rule #1):**
 * ALL queue mutations go through [QueueSnapshotDao]. EpisodeEntity is NEVER modified
 * to reflect queue position or membership.
 *
 * - [removeItem] → [QueueSnapshotDao.removeItem] (one item; new positions + cursor)
 * - [reorderItems] → [QueueSnapshotDao.reorderActiveSnapshot] (new positions + cursor, same snapshot)
 * - [clearQueue] → [QueueSnapshotDao.deactivateAllSnapshots]
 *
 * The UI observes [uiState] which combines the active snapshot with its items and the
 * corresponding [EpisodeEntity] records (via [EpisodeRepository.getEpisodeById]).
 */
@HiltViewModel
class QueueViewModel @Inject constructor(
    private val queueSnapshotDao: QueueSnapshotDao,
    private val episodeRepository: EpisodeRepository
) : ViewModel() {

    val uiState: StateFlow<QueueUiState> = episodeRepository.getActiveQueueSnapshot()
        .flatMapLatest { snapshot ->
            if (snapshot == null) return@flatMapLatest flowOf(QueueUiState.Empty)
            queueSnapshotDao.getSnapshotItems(snapshot.id)
                .map { items ->
                    val queueItems = items.map { item ->
                        QueueItem(
                            snapshotItem = item,
                            episode = episodeRepository.getEpisodeById(item.episodeId)
                        )
                    }
                    // QE6: an active snapshot with 0 items should show Empty, not an empty Active state.
                    if (queueItems.isEmpty()) QueueUiState.Empty
                    else QueueUiState.Active(snapshot, queueItems)
                }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = QueueUiState.Empty
        )

    /** Takes an item out of the queue, also when the user leaves the screen right after the swipe. */
    fun removeItem(itemId: Long) {
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) { queueSnapshotDao.removeItem(itemId) }
        }
    }

    /** Saves the order after a drag, see [QueueSnapshotDao.reorderActiveSnapshot]. */
    fun reorderItems(reorderedItems: List<QueueItem>) {
        viewModelScope.launch {
            queueSnapshotDao.reorderActiveSnapshot(reorderedItems.map { it.snapshotItem.id })
        }
    }

    /**
     * Clear the entire queue. Deactivates all snapshots.
     * NEVER deletes episodes or modifies EpisodeEntity queue fields.
     */
    fun clearQueue() {
        viewModelScope.launch {
            queueSnapshotDao.deactivateAllSnapshots()
        }
    }
}
