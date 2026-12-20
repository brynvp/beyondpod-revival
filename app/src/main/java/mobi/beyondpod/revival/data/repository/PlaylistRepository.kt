package mobi.beyondpod.revival.data.repository

import kotlinx.coroutines.flow.Flow
import mobi.beyondpod.revival.data.local.entity.EpisodeEntity
import mobi.beyondpod.revival.data.local.entity.SmartPlaylistEntity

interface PlaylistRepository {
    fun getAllPlaylists(): Flow<List<SmartPlaylistEntity>>
    suspend fun getPlaylistById(id: Long): SmartPlaylistEntity?

    /** The playlist as it is stored now and after every change, or null when it does not exist. */
    fun getPlaylistFlow(id: Long): Flow<SmartPlaylistEntity?>

    /** Returns the My Episodes playlist (isDefault = true). May be null before first-run seeding. */
    suspend fun getMyEpisodesPlaylist(): SmartPlaylistEntity?

    /** The new playlist is always an ordinary one. Only My Episodes is the default, and it exists from the start. */
    suspend fun createPlaylist(playlist: SmartPlaylistEntity): Long
    /** Never changes which playlist is My Episodes. */
    /** Sets the speed of one playlist, or null for the speed of each feed. */
    suspend fun setPlaybackSpeed(playlistId: Long, speed: Float?)

    suspend fun updatePlaylist(playlist: SmartPlaylistEntity)

    /**
     * Delete a playlist. Throws [IllegalStateException] if [playlist.isDefault] is true —
     * the My Episodes playlist is indestructible (§7.5 rule #3).
     */
    suspend fun deletePlaylist(playlist: SmartPlaylistEntity)

    /**
     * Evaluate [playlist] rules against the current database state and return a live Flow
     * of matching episodes. Supports both SEQUENTIAL_BLOCKS and FILTER_RULES modes.
     * The returned Flow re-emits whenever episodes, feeds or categories change. [PlaylistEvaluator] holds the rules.
     */
    fun evaluateSmartPlaylist(playlist: SmartPlaylistEntity): Flow<List<EpisodeEntity>>

    /**
     * Seed the five default playlists on first run. No-op if already seeded.
     * Call from the Application on first launch.
     */
    suspend fun seedDefaultPlaylistsIfNeeded()
}
