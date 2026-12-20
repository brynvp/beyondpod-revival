package mobi.beyondpod.revival.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import mobi.beyondpod.revival.data.local.entity.ManualPlaylistEpisodeCrossRef

/** The order of My Episodes. [EpisodeDao] changes it, together with the membership that is stored with the episode. */
@Dao
interface ManualPlaylistDao {
    @Query("SELECT * FROM manual_playlist_episodes WHERE playlistId = :playlistId ORDER BY position ASC")
    suspend fun getPlaylistItems(playlistId: Long): List<ManualPlaylistEpisodeCrossRef>

    /**
     * Remove all cross-refs for a set of episode IDs.
     * Called during feed deletion so My Episodes doesn't retain orphaned references
     * to episodes whose rows were CASCADE-deleted with their feed.
     */
    @Transaction
    suspend fun removeEpisodes(episodeIds: List<Long>) {
        episodeIds.chunked(MAX_SQL_LIST).forEach { deleteEpisodeRefs(it) }
    }

    /** At most [MAX_SQL_LIST] IDs. Call [removeEpisodes] instead. */
    @Query("DELETE FROM manual_playlist_episodes WHERE episodeId IN (:episodeIds)")
    suspend fun deleteEpisodeRefs(episodeIds: List<Long>)
}
