package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.PlayState
import kotlinx.coroutines.flow.Flow
import com.wittrplayer.app.data.local.dao.RemovedFromQueue
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.EpisodeSummary
import com.wittrplayer.app.data.local.entity.QueueSnapshotEntity

/** An episode that the user took out of My Episodes. [before] is the list with it still in there. */
data class RemovedFromMyEpisodes(
    val episodeId: Long, val before: List<Long>, val isAutoAdded: Boolean, val addedAt: Long, val queue: RemovedFromQueue?
)

/**
 * What "Mark All Played" changed, for Undo: the episodes that were not finished before, with what they were, and those that
 * left My Episodes.
 */
class MarkedPlayed(val before: Map<Long, Pair<PlayState, Boolean>>, val leftMyEpisodes: List<RemovedFromMyEpisodes>) {
    val count: Int get() = before.size
}

interface EpisodeRepository {
    /** All episodes of a feed, the ones no longer in the RSS last, otherwise newest first. */
    fun getSummariesForFeed(feedId: Long): Flow<List<EpisodeSummary>>

    /** For each podcast, how many of its episodes are on the phone and not finished. Podcasts without any are left out. */
    fun getUnplayedOnPhoneCounts(): Flow<Map<Long, Int>>

    /** Episodes with [word] in their title, those on the phone first, then the newest. */
    suspend fun findByTitleWord(word: String, limit: Int): List<EpisodeSummary>

    /** The full rows for one page of a list, see [EpisodePager]. */
    suspend fun getEpisodesByIds(ids: List<Long>): List<EpisodeEntity>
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
    fun getActiveQueueSnapshot(): Flow<QueueSnapshotEntity?>

    // ── My Episodes ───────────────────────────────────────────────────────────
    /**
     * Returns My Episodes in the user-defined order stored in ManualPlaylistEpisodeCrossRef.
     */
    fun getMyEpisodes(): Flow<List<EpisodeEntity>>

    // ── What to Play sections ─────────────────────────────────────────────────
    fun getRecentlyPlayed(limit: Int = 5): Flow<List<EpisodeEntity>>
    fun getStarredEpisodes(limit: Int = 50): Flow<List<EpisodeEntity>>

    /** Adds the episode at the end of My Episodes. Downloads are added automatically, see EpisodeDao.markDownloadComplete. */
    suspend fun addToMyEpisodes(episodeId: Long)

    /**
     * Also drops it from a queue that was started from My Episodes. The episode and its download stay. Returns what [restoreToMyEpisodes]
     * needs, or null when it was not in the list.
     */
    suspend fun removeFromMyEpisodes(episodeId: Long): RemovedFromMyEpisodes?

    /** "Undo": puts the episode back in its place, also in the queue. */
    suspend fun restoreToMyEpisodes(removed: RemovedFromMyEpisodes)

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
     * The episode was played to the end. Marks it as played and records when, and one more play. [savePlayPosition]
     * does the same from 90%, and the two together count once.
     */
    suspend fun finishPlaying(episodeId: Long)

    /**
     * Persist the current playback position. Also computes and stores [playedFraction].
     * Call every 5 seconds during playback and on every pause event.
     */
    suspend fun savePlayPosition(episodeId: Long, positionMs: Long)

    /** Why the episode could not be played, for its details, or null once it plays. */
    suspend fun setPlaybackError(episodeId: Long, reason: String?)

    /**
     * A new favourite is also protected, so cleanup never deletes it. The protection stays when it is no longer a
     * favourite, because the user may have set that separately. [setProtected] removes it.
     */
    suspend fun setFavourite(episodeId: Long, isFavourite: Boolean)

    /** Protected means that no cleanup deletes the download, whatever the settings say. */
    suspend fun setProtected(episodeId: Long, isProtected: Boolean)

    /** Makes the episode new again, so it starts from the beginning. */
    suspend fun markUnplayed(episodeId: Long)

    // ── Batch ─────────────────────────────────────────────────────────────────
    /**
     * The user marks episodes as played, without listening. Like every finished episode they leave My Episodes,
     * whoever added them. The queue does not change.
     */
    suspend fun batchMarkPlayed(episodeIds: List<Long>)

    /** As [batchMarkPlayed], and returns what changed, for [undoMarkPlayed]. */
    suspend fun markAllPlayed(episodeIds: List<Long>): MarkedPlayed

    /** Puts back what [markAllPlayed] changed, and keeps whatever happened to an episode since. */
    suspend fun undoMarkPlayed(marked: MarkedPlayed)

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
