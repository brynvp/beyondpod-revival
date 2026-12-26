package com.wittrplayer.app.ui.screens.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wittrplayer.app.data.local.dao.QueueSnapshotDao
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.local.entity.QueueSnapshotItemEntity
import com.wittrplayer.app.data.repository.EpisodeRepository
import com.wittrplayer.app.data.repository.FeedRepository
import com.wittrplayer.app.ui.components.UndoMessages
import com.wittrplayer.app.ui.frame.episodes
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
import com.wittrplayer.app.data.settings.ListArtwork
import javax.inject.Inject

/**
 * @param episode null when its feed was removed. The titles kept in the queue are shown then.
 * @param imageUrl of the episode, or else of its podcast
 * @param feedImageUrl of its podcast
 */
data class QueueItem(
    val snapshotItem: QueueSnapshotItemEntity, val episode: EpisodeEntity?, val imageUrl: String? = episode?.imageUrl, val feedImageUrl: String? = null
) {
    /** The picture to show: the one the user prefers, or else the other. */
    fun picture(artwork: ListArtwork): String? = if (artwork == ListArtwork.PODCAST) feedImageUrl ?: imageUrl else imageUrl


    /** What is left to play in ms, or null when the length is not known. [position] is where the player is now, for the episode in it. */
    fun remaining(position: Long? = null): Long? {
        val duration = episode?.duration?.takeIf { it > 0 } ?: return null
        val played = position ?: if (episode.playState == PlayState.IN_PROGRESS) episode.playPosition else 0L
        return (duration - played).coerceAtLeast(0L)
    }
}

/**
 * The queue as the user sees it: the episode the player is at and what follows. Episodes before it are left out.
 *
 * @param current null when there is no queue
 */
data class UpNext(val snapshotId: Long = 0, val current: QueueItem? = null, val following: List<QueueItem> = emptyList()) {
    /** With the current one. */
    val size: Int get() = following.size + if (current == null) 0 else 1

    /** "3 episodes · 2 h 5 min": what is left of all of them. [position] is where the player is in the current one. */
    fun summary(position: Long? = null): String {
        val times = listOfNotNull(current?.remaining(position).takeIf { current != null }) + following.mapNotNull { it.remaining() }
        val total = when {
            times.isEmpty()   -> null
            times.size < size -> "more than ${playingTime(times.sum())}"   // not every feed says how long its episodes are
            else              -> playingTime(times.sum())
        }
        return listOfNotNull(episodes(size), total).joinToString(" · ")
    }

    companion object {
        fun of(snapshotId: Long, items: List<QueueItem>, currentIndex: Int) =
            UpNext(snapshotId, items.getOrNull(currentIndex), items.drop(currentIndex + 1))
    }
}

/** "2 h 5 min", in whole minutes and never less than one. */
fun playingTime(ms: Long): String {
    val minutes = ((ms + 59_999) / 60_000).coerceAtLeast(1)
    return if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"
}

/** Changes the queue through [QueueSnapshotDao] only, so no episode is touched (CLAUDE.md rule #1). */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class UpNextViewModel @Inject constructor(
    private val queueSnapshotDao: QueueSnapshotDao,
    private val episodeRepository: EpisodeRepository,
    private val feedRepository: FeedRepository
) : ViewModel() {

    /** Null while it is being read. */
    val upNext: StateFlow<UpNext?> = queueSnapshotDao.getActiveSnapshot()
        .flatMapLatest { snapshot ->
            if (snapshot == null) flowOf(UpNext())
            else queueSnapshotDao.getSnapshotItems(snapshot.id).map { items ->
                // Only what the panel shows: the current one and what follows
                val shown = queueItems(items.drop(snapshot.currentItemIndex.coerceAtLeast(0)))
                if (snapshot.currentItemIndex !in items.indices) UpNext(snapshot.id) else UpNext(snapshot.id, shown.firstOrNull(), shown.drop(1))
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** A few queries for the whole queue: one for each item, and one more for its podcast, took long for a queue of thousands. */
    private suspend fun queueItems(items: List<QueueSnapshotItemEntity>): List<QueueItem> {
        val episodes = episodeRepository.getEpisodesByIds(items.map { it.episodeId }.distinct()).associateBy { it.id }
        val feedImages = mutableMapOf<Long, String?>()
        return items.map { item ->
            val episode = episodes[item.episodeId]
            val feedImage = episode?.let { feedImages.getOrPut(it.feedId) { feedRepository.getFeedById(it.feedId)?.imageUrl } }
            QueueItem(item, episode, episode?.imageUrl ?: feedImage, feedImage)
        }
    }

    fun remove(itemId: Long) = change {
        queueSnapshotDao.removeItem(itemId)?.let { removed -> UndoMessages.show("Removed from Up next") { queueSnapshotDao.restore(removed) } }
    }

    /**
     * "Add to Up next" on a card: at the end, or out again when it waits there. The episode that plays keeps its place.
     *
     * @param playingId the episode in the player, which a new queue starts with
     */
    fun toggle(episode: EpisodeEntity, playingId: Long?) = change {
        val waiting = upNext.value?.following?.firstOrNull { it.snapshotItem.episodeId == episode.id }
        if (waiting != null) {
            queueSnapshotDao.removeItem(waiting.snapshotItem.id)?.let { removed -> UndoMessages.show("Removed from Up next") { queueSnapshotDao.restore(removed) } }
            return@change
        }
        suspend fun item(of: EpisodeEntity) = QueueSnapshotItemEntity(
            snapshotId = 0L, position = 0, episodeId = of.id, episodeTitleSnapshot = of.title,
            feedTitleSnapshot = feedRepository.getFeedById(of.feedId)?.title.orEmpty(), localFilePathSnapshot = of.localFilePath, episodeUrlSnapshot = of.url
        )
        val playing = playingId?.takeIf { it != episode.id }?.let { episodeRepository.getEpisodeById(it) }
        val added = queueSnapshotDao.addAtEnd(item(episode), playing?.let { item(it) }) ?: return@change
        UndoMessages.show("Added to Up next") { queueSnapshotDao.removeItem(added) }
    }

    /**
     * "Add to Up next" for a selection: each of [episodes] that does not wait there yet goes to the end, in this order. One "Undo" takes
     * them all out again.
     */
    fun addAll(episodes: List<EpisodeEntity>, playingId: Long?) = change {
        val titles = mutableMapOf<Long, String>()
        suspend fun item(of: EpisodeEntity) = QueueSnapshotItemEntity(
            snapshotId = 0L, position = 0, episodeId = of.id, episodeTitleSnapshot = of.title,
            feedTitleSnapshot = titles.getOrPut(of.feedId) { feedRepository.getFeedById(of.feedId)?.title.orEmpty() },
            localFilePathSnapshot = of.localFilePath, episodeUrlSnapshot = of.url
        )
        val playing = playingId?.let { episodeRepository.getEpisodeById(it) }
        val added = episodes.mapNotNull { episode -> queueSnapshotDao.addAtEnd(item(episode), playing?.takeIf { it.id != episode.id }?.let { item(it) }) }
        if (added.isNotEmpty()) UndoMessages.show(if (added.size == 1) "Added to Up next" else "Added ${added.size} to Up next") {
            added.forEach { queueSnapshotDao.removeItem(it) }
        }
    }

    /** Saves the order after a drag or a move: [itemIds] is everything after the current episode. */
    fun reorder(itemIds: List<Long>) = change { queueSnapshotDao.reorderAfterCurrent(itemIds) }

    /** Playback stops after the current episode. */
    fun clear() = change { queueSnapshotDao.removeAfterCurrent() }

    /** Also finishes when the user closes the panel right after the change. */
    private fun change(block: suspend () -> Unit) {
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) { withContext(NonCancellable) { block() } }
    }
}
