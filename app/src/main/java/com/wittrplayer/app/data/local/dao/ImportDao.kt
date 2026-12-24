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

    @Query("UPDATE import_items SET hasMoved = 1 WHERE feedId = :feedId")
    suspend fun markMoved(feedId: Long)
}
