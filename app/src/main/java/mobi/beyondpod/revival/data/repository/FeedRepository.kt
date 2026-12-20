package mobi.beyondpod.revival.data.repository

import kotlinx.coroutines.flow.Flow
import mobi.beyondpod.revival.data.local.entity.FeedEntity
import mobi.beyondpod.revival.data.parser.ParsedEpisode
import mobi.beyondpod.revival.service.NewEpisodes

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

    /** Fails with [DuplicateFeedException] when the address was changed to that of another feed. Nothing is stored then. */
    suspend fun updateFeedProperties(feed: FeedEntity): Result<Unit>

    /**
     * Delete a feed. If [deleteDownloads] is true, all local episode files are
     * deleted from disk before removing the DB records (cascades via FK). If it is false, the files stay for good:
     * folder cleanup leaves them alone.
     */
    suspend fun deleteFeed(id: Long, deleteDownloads: Boolean)

    /**
     * Re-fetch the RSS feed and upsert episodes.
     * [markFailure] controls whether a fetch error is persisted to [FeedEntity.lastUpdateFailed].
     * Pass true (default) for manual pull-to-refresh so the user sees the error indicator.
     * Pass false for background worker runs — transient failures should be silent.
     *
     * Returns the episodes that were not known yet, or null when there are none. The first refresh of a feed finds
     * everything, so nothing counts as new then.
     */
    suspend fun refreshFeed(id: Long, markFailure: Boolean = true): Result<NewEpisodes?>

    /**
     * Move a feed into a category. Pass [categoryId] = null to move to Uncategorized.
     * [isPrimary] determines whether this becomes the primary or secondary category slot.
     */
    suspend fun moveFeedToCategory(feedId: Long, categoryId: Long?, isPrimary: Boolean = true)

    /**
     * Reset any stale lastUpdateFailed=true flags left by the pre-fix background worker.
     * Safe to call on every app launch — no-ops if no stale flags exist.
     */
    suspend fun clearStaleUpdateFailedFlags()

    /**
     * Parse an OPML string and subscribe to all feeds found. Returns the count of
     * successfully imported feeds. Stub — full SAX parsing is Phase 7.
     */
    suspend fun importFromOpml(opmlContent: String): Result<Int>

    /** Serialize all feed subscriptions to an OPML XML string. */
    suspend fun exportToOpml(): Result<String>

    /**
     * Create a virtual feed backed by a local folder (SAF content:// tree URI).
     * The folder will be scanned immediately after creation. Returns the new [FeedEntity].
     */
    suspend fun addFolderFeed(folderUri: String, displayName: String): Result<FeedEntity>

    /**
     * Scan a virtual folder feed for new audio files and upsert an [EpisodeEntity]
     * for each one not already in the DB. Returns count of newly added episodes.
     */
    suspend fun scanFolderFeed(feedId: Long): Result<Int>
}
