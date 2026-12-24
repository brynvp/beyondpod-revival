package com.wittrplayer.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.wittrplayer.app.data.local.entity.ImportItemEntity
import kotlinx.coroutines.flow.Flow

/** The podcasts of the last import. */
@Dao
interface ImportDao {
    @Query("SELECT * FROM import_items ORDER BY id")
    fun getItems(): Flow<List<ImportItemEntity>>

    @Insert
    suspend fun insert(items: List<ImportItemEntity>)

    @Query("DELETE FROM import_items")
    suspend fun clear()

    /** Feed [from] was merged into feed [to]. */
    @Query("UPDATE import_items SET feedId = :to, outcome = 'MERGED' WHERE feedId = :from")
    suspend fun markMerged(from: Long, to: Long)

    /**
     * True when feed [feedId] comes from the last import and feed [other] was in the list before it. Call it for a feed that has not
     * loaded yet.
     */
    @Query("""
        SELECT EXISTS (SELECT 1 FROM import_items WHERE feedId = :feedId)
        AND NOT EXISTS (SELECT 1 FROM import_items WHERE feedId = :other AND outcome = 'NEW')
    """)
    suspend fun wasThereBefore(feedId: Long, other: Long): Boolean

    /** Feed [from] turned out to be feed [to], which was in the list before the import. */
    @Query("UPDATE import_items SET feedId = :to, outcome = 'KNOWN' WHERE feedId = :from")
    suspend fun markKnown(from: Long, to: Long)

    /** Feed [feedId] was in the list, and the import gave it a category. */
    @Query("UPDATE import_items SET outcome = 'PLACED' WHERE id = (SELECT MIN(id) FROM import_items WHERE feedId = :feedId)")
    suspend fun markPlaced(feedId: Long)

    @Query("UPDATE import_items SET hasMoved = 1 WHERE feedId = :feedId")
    suspend fun markMoved(feedId: Long)
}
