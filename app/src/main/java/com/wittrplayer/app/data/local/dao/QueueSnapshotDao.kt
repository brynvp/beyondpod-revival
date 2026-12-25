package com.wittrplayer.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import com.wittrplayer.app.data.local.entity.QueueSnapshotEntity
import com.wittrplayer.app.data.local.entity.QueueSnapshotItemEntity

/**
 * Items that the user took out of the queue, for "Undo".
 *
 * @param before the whole queue as it was, with [removedIds] still in it
 */
data class RemovedFromQueue(val snapshotId: Long, val before: List<QueueSnapshotItemEntity>, val currentIndex: Int, val removedIds: Set<Long>)

/**
 * All queue mutations go through this DAO. EpisodeDao must never write queue state.
 * The queue is ALWAYS a snapshot — never a live query over episodes.
 */
@Dao
interface QueueSnapshotDao {
    // Get the active snapshot (reactive)
    @Query("SELECT * FROM queue_snapshots WHERE isActive = 1 LIMIT 1")
    fun getActiveSnapshot(): Flow<QueueSnapshotEntity?>

    // One-shot read for backup/export
    @Query("SELECT * FROM queue_snapshots WHERE isActive = 1 LIMIT 1")
    suspend fun getActiveSnapshotOnce(): QueueSnapshotEntity?

    @Query("""
        SELECT * FROM queue_snapshot_items
        WHERE snapshotId = :snapshotId
        ORDER BY position ASC
    """)
    fun getSnapshotItems(snapshotId: Long): Flow<List<QueueSnapshotItemEntity>>

    @Query("""
        SELECT * FROM queue_snapshot_items
        WHERE snapshotId = :snapshotId
        ORDER BY position ASC
    """)
    suspend fun getSnapshotItemsList(snapshotId: Long): List<QueueSnapshotItemEntity>

    /** The episodes that wait in Up next: those after the current one. An episode can be there twice. */
    @Query("""
        SELECT i.episodeId FROM queue_snapshot_items i JOIN queue_snapshots s ON s.id = i.snapshotId
        WHERE s.isActive = 1 AND i.position > s.currentItemIndex
    """)
    suspend fun getWaitingEpisodeIds(): List<Long>

    // Atomic snapshot replacement — delete all old snapshots, insert new one + items
    @Transaction
    suspend fun replaceActiveSnapshot(
        snapshot: QueueSnapshotEntity,
        items: List<QueueSnapshotItemEntity>
    ) {
        // DELETE (not deactivate) — CASCADE removes all queue_snapshot_items automatically.
        // Old deactivateAllSnapshots only set isActive=0, leaving thousands of orphan item rows.
        deleteAllSnapshots()
        val newId = insertSnapshot(snapshot)
        insertItems(items.map { it.copy(snapshotId = newId) })
    }

    /** Hard-delete all snapshots (CASCADE also removes all queue_snapshot_items). */
    @Query("DELETE FROM queue_snapshots")
    suspend fun deleteAllSnapshots()

    @Query("UPDATE queue_snapshots SET isActive = 0")
    suspend fun deactivateAllSnapshots()

    @Insert
    suspend fun insertSnapshot(snapshot: QueueSnapshotEntity): Long

    @Insert
    suspend fun insertItems(items: List<QueueSnapshotItemEntity>)

    // Update current position pointer (called every 5s during playback)
    @Query("""
        UPDATE queue_snapshots
        SET currentItemIndex = :index, currentItemPositionMs = :positionMs
        WHERE isActive = 1
    """)
    suspend fun updatePlaybackPosition(index: Int, positionMs: Long)

    // Remove specific episodes from the active snapshot (e.g., the user removes them)
    @Query("""
        DELETE FROM queue_snapshot_items
        WHERE snapshotId = (SELECT id FROM queue_snapshots WHERE isActive = 1 LIMIT 1)
        AND episodeId IN (:episodeIds)
    """)
    suspend fun removeItemsFromActiveSnapshot(episodeIds: List<Long>)

    @Query("DELETE FROM queue_snapshot_items WHERE id = :itemId")
    suspend fun deleteItem(itemId: Long)

    /**
     * Takes one item out of the active queue, by the id of its [QueueSnapshotItemEntity], and keeps the cursor on the
     * item it is on. When that is the one that goes, the cursor moves to the item after it, or to the last one.
     */
    @Transaction
    suspend fun removeItem(itemId: Long): RemovedFromQueue? {
        val snapshot = getActiveSnapshotOnce() ?: return null
        val items = getSnapshotItemsList(snapshot.id)
        val removed = items.indexOfFirst { it.id == itemId }
        if (removed < 0) return null
        deleteItem(itemId)
        compactPositions()
        val current = snapshot.currentItemIndex
        updateCurrentIndex((if (removed < current) current - 1 else current).coerceIn(0, maxOf(0, items.size - 2)))
        return RemovedFromQueue(snapshot.id, items, current, setOf(itemId))
    }

    /**
     * Puts items back after "Undo", each behind the item that it followed. What was still to be played stays so, also when playback has
     * moved on. Does nothing when another queue has started.
     */
    @Transaction
    suspend fun restore(removed: RemovedFromQueue) {
        val snapshot = getActiveSnapshotOnce()?.takeIf { it.id == removed.snapshotId } ?: return
        val items = getSnapshotItemsList(snapshot.id)
        val current = items.getOrNull(snapshot.currentItemIndex)
        val order = items.toMutableList()
        removed.before.forEachIndexed { index, item ->
            if (item.id !in removed.removedIds || order.any { it.id == item.id }) return@forEachIndexed
            val previous = removed.before.take(index).asReversed().map { p -> order.indexOfFirst { it.id == p.id } }.firstOrNull { it >= 0 }
            val place = (previous ?: -1) + 1
            order.add(if (index > removed.currentIndex) maxOf(place, order.indexOf(current) + 1) else place, item)
        }
        insertItems(order - items.toSet())
        order.forEachIndexed { index, item -> updateItemPosition(item.id, index) }
        updateCurrentIndex(order.indexOf(current).coerceAtLeast(0))
    }

    /**
     * Renumbers the positions after a removal, so that they are 0, 1, 2 and so on again. Done here and not in one SQL
     * statement: that one counted, for every item, the items before it, which took very long for a queue of thousands.
     */
    @Transaction
    suspend fun compactPositions() {
        val snapshot = getActiveSnapshotOnce() ?: return
        getItemPositions(snapshot.id).forEachIndexed { index, item -> if (item.position != index) updateItemPosition(item.id, index) }
    }

    /** In the order of the queue. */
    @Query("SELECT id, position FROM queue_snapshot_items WHERE snapshotId = :snapshotId ORDER BY position, id")
    suspend fun getItemPositions(snapshotId: Long): List<ItemPosition>

    // Q7: Update the current-item cursor in the active snapshot.
    // Called after a removal shifts the playing item's effective index.
    @Query("UPDATE queue_snapshots SET currentItemIndex = :index WHERE isActive = 1")
    suspend fun updateCurrentIndex(index: Int)

    /**
     * Q6+Q7: Atomic remove → compact → index-fix.
     *
     * [newCurrentIndex] is worked out by the caller, from the queue before the removal:
     * - removed item was before current  → decrement index by 1
     * - removed item was the current     → clamp to min(old, remaining count - 1)
     * - removed item was after current   → unchanged
     */
    @Transaction
    suspend fun removeAndCompact(episodeIds: List<Long>, newCurrentIndex: Int) {
        removeItemsFromActiveSnapshot(episodeIds)
        compactPositions()
        updateCurrentIndex(newCurrentIndex)
    }

    @Query("UPDATE queue_snapshot_items SET position = :position WHERE id = :itemId")
    suspend fun updateItemPosition(itemId: Long, position: Int)

    /**
     * Puts the active queue in the order of [itemIds] (ids of [QueueSnapshotItemEntity]) and keeps the cursor on
     * the item it is on. The snapshot itself stays: replacing it would make the list on screen start over.
     *
     * Works on the queue as it is now, which can differ from what was on screen: unknown ids are ignored, and
     * items missing from [itemIds] go to the end.
     */
    @Transaction
    suspend fun reorderActiveSnapshot(itemIds: List<Long>) {
        val snapshot = getActiveSnapshotOnce() ?: return
        val items = getSnapshotItemsList(snapshot.id)
        val rank = itemIds.withIndex().associate { (index, id) -> id to index }
        val reordered = items.sortedBy { rank[it.id] ?: Int.MAX_VALUE }
        if (reordered == items) return

        reordered.forEachIndexed { index, item ->
            if (item.position != index) updateItemPosition(item.id, index)
        }
        items.getOrNull(snapshot.currentItemIndex)?.let { updateCurrentIndex(reordered.indexOf(it)) }
    }

    /** Puts everything after the current item in the order of [itemIds], see [reorderActiveSnapshot]. The rest keeps its place. */
    @Transaction
    suspend fun reorderAfterCurrent(itemIds: List<Long>) {
        val snapshot = getActiveSnapshotOnce() ?: return
        val upToCurrent = getSnapshotItemsList(snapshot.id).take(snapshot.currentItemIndex + 1).map { it.id }
        reorderActiveSnapshot(upToCurrent + (itemIds - upToCurrent.toSet()))   // playback can have moved on during the drag
    }

    @Query("""
        DELETE FROM queue_snapshot_items WHERE EXISTS (
            SELECT 1 FROM queue_snapshots q WHERE q.id = snapshotId AND q.isActive = 1 AND position > q.currentItemIndex
        )
    """)
    suspend fun removeAfterCurrent()

    @Query("UPDATE queue_snapshot_items SET position = position + 1 WHERE snapshotId = :snapshotId AND position > :position")
    suspend fun makeRoomAfter(snapshotId: Long, position: Int)

    // ── My Episodes (§7.5) ────────────────────────────────────────────────────
    // What the user does to My Episodes also applies to the queue while that was started from it. A change the app makes
    // by itself, such as a finished episode leaving the list, never touches the queue.

    /**
     * Follows a drag in My Episodes from [before] to [after]. Items that are no longer in the list keep their place. A
     * queue in another order, because it was shuffled or reordered itself, stays as it is.
     */
    @Transaction
    suspend fun reorderQueueFrom(playlistId: Long, before: List<Long>, after: List<Long>) {
        val snapshot = getActiveSnapshotOnce()?.takeIf { it.sourcePlaylistId == playlistId } ?: return
        val items = getSnapshotItemsList(snapshot.id)
        val oldRank = before.withIndex().associate { (index, id) -> id to index }
        val newRank = after.withIndex().associate { (index, id) -> id to index }
        val listed = items.filter { it.episodeId in oldRank && it.episodeId in newRank }
        if (listed != listed.sortedBy { oldRank[it.episodeId] }) return

        val moved = listed.sortedBy { newRank[it.episodeId] }.iterator()
        val inList = listed.map { it.id }.toSet()
        reorderActiveSnapshot(items.map { if (it.id in inList) moved.next().id else it.id })
    }

    /** Drops an episode that the user removed from My Episodes, unless the queue is at that episode right now. */
    @Transaction
    suspend fun removeFromQueueFrom(playlistId: Long, episodeId: Long): RemovedFromQueue? {
        val snapshot = getActiveSnapshotOnce()?.takeIf { it.sourcePlaylistId == playlistId } ?: return null
        val items = getSnapshotItemsList(snapshot.id)
        val current = items.getOrNull(snapshot.currentItemIndex)
        if (current?.episodeId == episodeId || items.none { it.episodeId == episodeId }) return null
        val remaining = items.filter { it.episodeId != episodeId }
        removeAndCompact(listOf(episodeId), remaining.indexOf(current).coerceAtLeast(0))
        return RemovedFromQueue(snapshot.id, items, snapshot.currentItemIndex, items.map { it.id }.toSet() - remaining.map { it.id }.toSet())
    }

    /** The episode the queue is at, when it was started from My Episodes. */
    @Transaction
    suspend fun currentEpisodeFrom(playlistId: Long): Long? {
        val snapshot = getActiveSnapshotOnce()?.takeIf { it.sourcePlaylistId == playlistId } ?: return null
        return getSnapshotItemsList(snapshot.id).getOrNull(snapshot.currentItemIndex)?.episodeId
    }

    /** Puts [item] right after the current one, for a manual download that plays next. Once, if it is called twice. */
    @Transaction
    suspend fun playNextFrom(playlistId: Long, item: QueueSnapshotItemEntity) {
        val snapshot = getActiveSnapshotOnce()?.takeIf { it.sourcePlaylistId == playlistId } ?: return
        val current = snapshot.currentItemIndex
        val items = getSnapshotItemsList(snapshot.id)
        if (current !in items.indices || items.drop(current).any { it.episodeId == item.episodeId }) return
        makeRoomAfter(snapshot.id, current)
        insertItems(listOf(item.copy(id = 0L, snapshotId = snapshot.id, position = current + 1)))
    }

    /**
     * "Add to Up next": puts [item] at the end of the active queue. With no queue to add to, it starts one, behind [playing], the episode
     * in the player, when there is one. Returns the id of the new item, or null when the episode already waits there.
     */
    @Transaction
    suspend fun addAtEnd(item: QueueSnapshotItemEntity, playing: QueueSnapshotItemEntity? = null): Long? {
        val snapshot = getActiveSnapshotOnce()
        val items = snapshot?.let { getSnapshotItemsList(it.id) }.orEmpty()
        if (snapshot == null || snapshot.currentItemIndex !in items.indices) {
            val first = playing?.takeIf { it.episodeId != item.episodeId }
            replaceActiveSnapshot(QueueSnapshotEntity(), listOfNotNull(first, item).mapIndexed { index, it -> it.copy(id = 0L, position = index) })
            return getActiveSnapshotOnce()?.let { getSnapshotItemsList(it.id).lastOrNull()?.id }
        }
        if (items.drop(snapshot.currentItemIndex).any { it.episodeId == item.episodeId }) return null
        insertItems(listOf(item.copy(id = 0L, snapshotId = snapshot.id, position = items.maxOf { it.position } + 1)))
        return getSnapshotItemsList(snapshot.id).lastOrNull()?.id
    }

    @Transaction
    suspend fun clearQueueFrom(playlistId: Long) {
        if (getActiveSnapshotOnce()?.sourcePlaylistId == playlistId) deactivateAllSnapshots()
    }
}

/** Where an item of a queue is, see [QueueSnapshotDao.compactPositions]. */
data class ItemPosition(val id: Long, val position: Int)
