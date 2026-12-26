package com.wittrplayer.app.data.repository

import kotlinx.coroutines.flow.Flow
import com.wittrplayer.app.data.local.entity.EpisodeFilter
import com.wittrplayer.app.data.local.entity.EpisodeSortOrder
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.parser.ParsedEpisode
import com.wittrplayer.app.service.NewEpisodes

/**
 * A feed that was fetched but not stored. [feed] has ID 0, unless the user is already subscribed: then it is the stored
 * feed, and [episodes] is empty.
 */
data class FeedPreview(val feed: FeedEntity, val episodes: List<ParsedEpisode>)

/** The address that the user entered for a feed belongs to [feedTitle] already. */
class DuplicateFeedException(val feedTitle: String) : Exception("Another feed has this address")

interface FeedRepository {
    fun getAllFeeds(): Flow<List<FeedEntity>>
    suspend fun getFeedById(id: Long): FeedEntity?

    /** Live Flow — emits every time this feed row is written. Use where the UI must
     *  reflect property changes immediately (e.g. per-feed settings screen). */
    fun getFeedByIdFlow(id: Long): Flow<FeedEntity?>

    /** Fetches and parses the feed at [url] without storing anything. */
    suspend fun previewFeed(url: String): Result<FeedPreview>

    /**
     * Stores a previewed feed with its episodes, all or nothing. Call it only once the user has confirmed. Returns the
     * stored feed, or the existing one when the user is already subscribed.
     */
    suspend fun subscribe(preview: FeedPreview): Result<FeedEntity>

    /** Fetches the feed at [url] and subscribes to it, for when the user confirms without a preview. */
    suspend fun subscribeToFeed(url: String): Result<FeedEntity>

    /** Sets the speed of one feed, or null for the global speed. */
    suspend fun setPlaybackSpeed(feedId: Long, speed: Float?)

    /**
     * Stores the address and the settings of [feed] that its settings screen offers. Everything else of the stored row stays.
     * Fails with [DuplicateFeedException] when the address was changed to that of another feed. Nothing is stored then.
     */
    suspend fun updateFeedProperties(feed: FeedEntity): Result<Unit>

    /**
     * Delete a feed. If [deleteDownloads] is true, all local episode files are
     * deleted from disk before removing the DB records (cascades via FK). If it is false, the files stay for good:
     * folder cleanup leaves them alone.
     *
     * @param includingProtected the user was told about the protected episodes and wants them gone too. Without it, a feed
     *                           that has any is left alone, and this throws [ProtectedEpisodesException].
     */
    suspend fun deleteFeed(id: Long, deleteDownloads: Boolean, includingProtected: Boolean = false)

    /** How many episodes of a feed are protected, downloaded or not. */
    suspend fun countProtectedEpisodes(id: Long): Int

    /** Call `StopFeedUpdatesUseCase` to stop them, which also cancels the automatic downloads. */
    suspend fun setUpdatesStopped(id: Long, isStopped: Boolean)

    /**
     * Re-fetch the RSS feed and upsert episodes.
     * A failure is only returned. FeedUpdateWorker decides whether the user has to know.
     *
     * Returns the episodes that were not known yet, or null when there are none. The first refresh of a feed finds
     * everything, so nothing counts as new then.
     */
    suspend fun refreshFeed(id: Long, isByHand: Boolean = false): Result<NewEpisodes?>

    /**
     * Move a feed into a category. Pass [categoryId] = null to move to Uncategorized.
     * [isPrimary] determines whether this becomes the primary or secondary category slot.
     */
    suspend fun moveFeedToCategory(feedId: Long, categoryId: Long?, isPrimary: Boolean = true)

    /**
     * Gives feed [id] another address, which the user picked. Stores nothing unless there is a podcast there. The
     * category, the settings and the history stay. Returns the feed that has the address now: another one when that was in
     * the list already, because the two are merged then.
     */
    suspend fun replaceAddress(id: Long, newUrl: String): Result<Long>

    /**
     * Parse an OPML string and subscribe to all feeds found that are not in the list yet. Every podcast in the file is stored for
     * [ImportStatus], which says what became of it.
     */
    suspend fun importFromOpml(opmlContent: String): Result<OpmlResult>

    /** Serialize all feed subscriptions to an OPML XML string. */
    suspend fun exportToOpml(): Result<String>

    /** How many books are in a folder entry. 0 for anything else. */
    suspend fun countBooks(id: Long): Int

    /** For "Continue" with a folder on the phone. Does nothing for a podcast. */
    suspend fun recordStarted(feedId: Long, episodeId: Long)

    /** "Sort by" on the screen of the podcast, see [FeedSort]. */
    suspend fun setEpisodeSortOrder(feedId: Long, order: EpisodeSortOrder)

    /** What the screen of the podcast shows of its episodes. Null shows all of them. */
    suspend fun setEpisodeFilter(feedId: Long, filter: EpisodeFilter?)

    /**
     * Compares a folder feed with its folder: a new audio file becomes an episode, and an episode whose file is gone is
     * marked as deleted, until the file comes back. Fails when the folder cannot be read. Then the feed says why, and its episodes stay
     * as they are. [FolderFeeds] adds folders.
     *
     * @param readTagsAgain also reads the title, artist and length of the files that are already known
     */
    suspend fun scanFolderFeed(feedId: Long, readTagsAgain: Boolean = false): Result<FolderScan>
}

/** @param total the podcasts in the file, [added] those that are new */
data class OpmlResult(val total: Int, val added: Int)

/** Removing the podcast would delete [count] protected episodes, which only the user can decide. */
class ProtectedEpisodesException(val count: Int) : Exception("The podcast has $count protected episodes")
