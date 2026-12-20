package mobi.beyondpod.revival.data.repository

import kotlinx.coroutines.flow.Flow
import mobi.beyondpod.revival.data.local.entity.EpisodeEntity
import mobi.beyondpod.revival.data.local.entity.QueueSnapshotEntity

interface EpisodeRepository {
    fun getEpisodesForFeed(feedId: Long): Flow<List<EpisodeEntity>>
    suspend fun getEpisodeById(id: Long): EpisodeEntity?
    fun getEpisodeFlow(id: Long): Flow<EpisodeEntity?>

    /**
     * Auto-advance helpers — find the adjacent episode in the same feed by pubDate.
     * Used by PlaybackService when an episode finishes and CONTINUOUS_PLAYBACK is enabled.
     * [getNextNewerEpisode] returns the episode with the lowest pubDate strictly above [currentPubDate].
     * [getNextOlderEpisode] returns the episode with the highest pubDate strictly below [currentPubDate].
     */
    suspend fun getNextNewerEpisode(feedId: Long, currentPubDate: Long): EpisodeEntity?
    suspend fun getNextOlderEpisode(feedId: Long, currentPubDate: Long): EpisodeEntity?
    fun getQueuedEpisodes(): Flow<List<EpisodeEntity>>
    fun getActiveQueueSnapshot(): Flow<QueueSnapshotEntity?>
    fun searchEpisodes(query: String): Flow<List<EpisodeEntity>>

    // ── My Episodes ───────────────────────────────────────────────────────────
    /**
     * Returns My Episodes in the user-defined order stored in ManualPlaylistEpisodeCrossRef.
     */
    fun getMyEpisodes(): Flow<List<EpisodeEntity>>

    // ── What to Play sections ─────────────────────────────────────────────────
    fun getLatestEpisodes(limit: Int = 50): Flow<List<EpisodeEntity>>
    fun getLatestDownloads(limit: Int = 50): Flow<List<EpisodeEntity>>
    fun getRecentDownloads(limit: Int = 5): Flow<List<EpisodeEntity>>
    fun getRecentlyPlayed(limit: Int = 5): Flow<List<EpisodeEntity>>
    fun getStarredEpisodes(limit: Int = 50): Flow<List<EpisodeEntity>>

    /** Adds the episode at the end of My Episodes. Downloads are added automatically, see EpisodeDao.markDownloadComplete. */
    suspend fun addToMyEpisodes(episodeId: Long)

    /** For the menu item of an episode: adds it to My Episodes, or removes it when it is in there now. */
    suspend fun toggleMyEpisodes(episodeId: Long)

    /** Also drops it from a queue that was started from My Episodes. The episode and its download stay. */
    suspend fun removeFromMyEpisodes(episodeId: Long)

    /**
     * Puts My Episodes in the order of [orderedEpisodeIds]. A queue that was started from My Episodes follows, unless it
     * was shuffled or has an order of its own.
     */
    suspend fun reorderMyEpisodes(orderedEpisodeIds: List<Long>)

    /**
     * Remove all episodes from My Episodes, and clear the queue if it was started from My Episodes.
     * Does NOT delete episodes or their files.
     */
    suspend fun clearMyEpisodes()

    // ── Play state ────────────────────────────────────────────────────────────
    /**
     * The user marks the episode as played, without listening. Like every finished episode it leaves My Episodes,
     * whoever added it. The queue does not change.
     */
    suspend fun markPlayed(episodeId: Long)

    /**
     * The episode was played to the end. Marks it as played and records when, and one more play. [savePlayPosition]
     * does the same from 90%, and the two together count once.
     */
    suspend fun finishPlaying(episodeId: Long)
    suspend fun markUnplayed(episodeId: Long)

    /**
     * Persist the current playback position. Also computes and stores [playedFraction].
     * Call every 5 seconds during playback and on every pause event.
     */
    suspend fun savePlayPosition(episodeId: Long, positionMs: Long)

    suspend fun toggleStar(episodeId: Long)
    suspend fun toggleProtected(episodeId: Long)

    // ── Batch ─────────────────────────────────────────────────────────────────
    suspend fun batchMarkPlayed(episodeIds: List<Long>)
    suspend fun batchMarkUnplayed(episodeIds: List<Long>)
    suspend fun batchAddToMyEpisodes(episodeIds: List<Long>)

    /** A finished episode is being played again, so it counts as in progress until it finishes again. */
    suspend fun markReplaying(episodeId: Long)

    /** The episodes in [episodeIds] that are finished. */
    suspend fun getFinishedIds(episodeIds: List<Long>): Set<Long>

    // ── Queue snapshot ────────────────────────────────────────────────────────
    /**
     * Build a frozen queue snapshot from [episodeIds] in the given order.
     * [sourcePlaylistId] identifies which SmartPlaylist generated this (null = manual).
     * The queue starts at [startEpisodeId], or at the first episode when that is null or not in the list.
     * Episodes that no longer exist are left out. Replaces any existing active snapshot atomically.
     */
    suspend fun buildQueueSnapshot(
        sourcePlaylistId: Long?,
        episodeIds: List<Long>,
        startEpisodeId: Long? = null
    ): Result<Unit>

    // ── File operations ───────────────────────────────────────────────────────
    /**
     * Delete the local downloaded file for an episode. Sets downloadState = DELETED.
     * Returns failure if the episode is protected (isProtected veto).
     */
    suspend fun deleteEpisodeFile(episodeId: Long): Result<Unit>

    // ── Feed refresh ──────────────────────────────────────────────────────────
    /**
     * Store all [episodes] of one feed's RSS. [EpisodeMatcher] finds the ones that are already known, by GUID,
     * then URL, then title plus duration (§5.1). Those only get their RSS fields updated, so play history,
     * downloads and flags are kept. The rest are added as new.
     *
     * Returns the IDs of all episodes in the RSS. Callers must hold the feed's refresh lock, or have just
     * created the feed.
     */
    suspend fun upsertFromRss(feedId: Long, episodes: List<EpisodeEntity>): List<Long>
}
