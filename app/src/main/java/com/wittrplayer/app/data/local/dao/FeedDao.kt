package com.wittrplayer.app.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import com.wittrplayer.app.data.local.entity.FeedCategoryCrossRef
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.FeedProblem
import com.wittrplayer.app.data.local.entity.FeedRssUpdate
import com.wittrplayer.app.data.local.entity.EpisodeFilter
import com.wittrplayer.app.data.local.entity.EpisodeSortOrder
import com.wittrplayer.app.data.local.entity.FormerAddressEntity
import com.wittrplayer.app.data.local.entity.RemovedBookEntity
import com.wittrplayer.app.data.network.FeedUrl

@Dao
interface FeedDao {
    @Query("SELECT * FROM feeds WHERE isHidden = 0 ORDER BY sortOrder ASC, title ASC")
    fun getAllFeeds(): Flow<List<FeedEntity>>

    @Query("SELECT * FROM feeds WHERE isHidden = 0 ORDER BY sortOrder ASC, title ASC")
    suspend fun getAllFeedsList(): List<FeedEntity>

    /** Hidden feeds included. */
    @Query("SELECT id FROM feeds")
    suspend fun getAllFeedIds(): List<Long>

    @Query("SELECT id FROM feeds WHERE isVirtualFeed = 1")
    suspend fun getFolderFeedIds(): List<Long>

    /** Hidden ones included. */
    @Query("SELECT * FROM feeds WHERE isVirtualFeed = 1 ORDER BY id")
    suspend fun getFolderFeeds(): List<FeedEntity>

    @Query("UPDATE feeds SET virtualFeedFolderPath = :folder, folderRoot = :root, includesSubfolders = :includesSubfolders WHERE id = :feedId")
    suspend fun setFolder(feedId: Long, folder: String, root: String?, includesSubfolders: Boolean)

    /** Puts an entry in the folder entry [folderId] without touching anything else about it. Null and "" make it a folder entry itself. */
    @Query("UPDATE feeds SET inFolder = :folderId, pathInFolder = :path WHERE id = :feedId AND isVirtualFeed = 1")
    suspend fun setPlaceInFolder(feedId: Long, folderId: Long?, path: String)

    /** The books of folder entry [from] go to [to], where that entry is at [path]. */
    @Query("UPDATE feeds SET inFolder = :to, pathInFolder = :path || '/' || pathInFolder WHERE inFolder = :from")
    suspend fun moveBooks(from: Long, to: Long, path: String)

    /** A folder entry and every book in it, at all levels. */
    @Query("SELECT * FROM feeds WHERE id = :folderId OR inFolder = :folderId")
    fun getFolderWithBooks(folderId: Long): Flow<List<FeedEntity>>

    @Query("SELECT * FROM feeds WHERE inFolder = :folderId")
    suspend fun getBooksIn(folderId: Long): List<FeedEntity>

    /** For "Continue". Podcasts have no use for it, so their rows stay as they are. */
    @Query("UPDATE feeds SET lastPlayedAt = :now, lastPlayedEpisodeId = :episodeId WHERE id = :feedId AND isVirtualFeed = 1")
    suspend fun recordStarted(feedId: Long, episodeId: Long, now: Long)

    /** The picture of a folder on the phone, which the app keeps itself. See BookCovers. */
    @Query("UPDATE feeds SET imageUrl = :url WHERE id = :feedId AND isVirtualFeed = 1 AND imageUrl IS NOT :url")
    suspend fun setCover(feedId: Long, url: String?)

    /** @param problem why the folder cannot be read, or null when it can */
    @Query("UPDATE feeds SET lastUpdateError = :problem WHERE id = :feedId AND isVirtualFeed = 1 AND lastUpdateError IS NOT :problem")
    suspend fun setFolderProblem(feedId: Long, problem: String?)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addRemovedBook(book: RemovedBookEntity)

    @Query("SELECT folder FROM removed_books")
    suspend fun getRemovedBooks(): List<String>

    @Query("DELETE FROM removed_books WHERE root = :root")
    suspend fun forgetRemovedBooks(root: String)

    @Query("UPDATE feeds SET episodeFilter = :filter WHERE id = :feedId")
    suspend fun setEpisodeFilter(feedId: Long, filter: EpisodeFilter?)

    @Query("UPDATE feeds SET episodeSortOrder = :order WHERE id = :feedId")
    suspend fun setEpisodeSortOrder(feedId: Long, order: EpisodeSortOrder)

    @Query("SELECT * FROM feeds WHERE id = :feedId")
    suspend fun getFeedById(feedId: Long): FeedEntity?

    /** Live Room Flow for a single feed — emits on every DB write. Use in ViewModels
     *  that need to react to property changes (e.g. per-feed settings). */
    @Query("SELECT * FROM feeds WHERE id = :feedId")
    fun getFeedByIdFlow(feedId: Long): Flow<FeedEntity?>

    /** The feed with this address, also when it is written differently, see [FeedUrl]. */
    suspend fun getFeedByUrl(url: String): FeedEntity? = getFeedByUrlKey(FeedUrl.key(url))

    @Query("SELECT * FROM feeds WHERE urlKey = :urlKey")
    suspend fun getFeedByUrlKey(urlKey: String): FeedEntity?

    /**
     * Adds a feed after all others when its ID is 0, and otherwise writes the whole row. A refresh must use [updateFromRss] instead, so
     * it cannot undo user settings. Throws [android.database.sqlite.SQLiteConstraintException] when another feed has
     * the same address.
     */
    suspend fun upsertFeed(feed: FeedEntity): Long {
        val row = feed.copy(urlKey = FeedUrl.key(feed.url))
        return if (feed.id == 0L) insertAtEnd(row) else writeFeed(row)
    }

    @Transaction
    suspend fun insertAtEnd(feed: FeedEntity): Long = insertFeed(feed.copy(sortOrder = nextPlace()))

    @Query("SELECT COALESCE(MAX(sortOrder), 0) + 1 FROM feeds")
    suspend fun nextPlace(): Int

    @Query("UPDATE feeds SET sortOrder = :place WHERE id = :feedId")
    suspend fun setPlace(feedId: Long, place: Int)

    /** Puts the podcasts in the order of [ids], and the ones that are not in it after them. */
    @Transaction
    suspend fun reorder(ids: List<Long>) {
        val rank = ids.withIndex().associate { (index, id) -> id to index }
        getAllFeedsList().sortedBy { rank[it.id] ?: Int.MAX_VALUE }.forEachIndexed { index, feed -> setPlace(feed.id, index + 1) }
    }

    /** Call [upsertFeed] instead. An upsert would do nothing, without an error, when the address exists already. */
    @Insert
    suspend fun insertFeed(feed: FeedEntity): Long

    /** Call [upsertFeed] instead. */
    @Upsert
    suspend fun writeFeed(feed: FeedEntity): Long

    /** Stores the result of a refresh. Does nothing when the feed was deleted in the meantime. */
    @Update(entity = FeedEntity::class)
    suspend fun updateFromRss(update: FeedRssUpdate)

    /**
     * Stores where a feed has moved to, unless the user changed the URL since [oldUrl] was fetched. Does nothing when
     * another feed has the new address already: FeedRepositoryImpl merges the two then.
     */
    suspend fun replaceFeedUrl(feedId: Long, oldUrl: String, newUrl: String) =
        replaceFeedUrl(feedId, oldUrl, newUrl, FeedUrl.key(newUrl))

    /** Call the function without [newKey] instead. What the server of the old address said about its version does not count for the new one. */
    @Query("""
        UPDATE feeds SET url = :newUrl, urlKey = :newKey, etag = NULL, lastModified = NULL, lastFullFetchAt = NULL
        WHERE id = :feedId AND url = :oldUrl
        AND NOT EXISTS (SELECT 1 FROM feeds other WHERE other.urlKey = :newKey AND other.id != :feedId)
    """)
    suspend fun replaceFeedUrl(feedId: Long, oldUrl: String, newUrl: String, newKey: String)

    /** The feed was fetched in full just now, and this is what its server said about the version. See FeedFetchPolicy. */
    @Query("UPDATE feeds SET etag = :etag, lastModified = :lastModified, lastFullFetchAt = :now WHERE id = :feedId AND url = :url")
    suspend fun setFetchMark(feedId: Long, url: String, etag: String?, lastModified: String?, now: Long)

    /** The server says that the feed is the one that is stored. Only for a feed without trouble, so there is nothing to clear. */
    @Query("UPDATE feeds SET lastUpdated = :now WHERE id = :feedId AND url = :url AND lastUpdated != 0")
    suspend fun markUnchanged(feedId: Long, url: String, now: Long)

    /** The folder of this entry was looked through just now. For a folder, [FeedEntity.lastUpdated] says when. */
    @Query("UPDATE feeds SET lastUpdated = :now WHERE id = :feedId AND isVirtualFeed = 1")
    suspend fun markScanned(feedId: Long, now: Long)

    /** The podcast that had the address with this key before. Look for a podcast at the address itself first. */
    @Query("SELECT f.* FROM feeds f JOIN former_addresses a ON a.feedId = f.id WHERE a.urlKey = :urlKey")
    suspend fun getFeedByFormerKey(urlKey: String): FeedEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addFormerAddress(address: FormerAddressEntity)

    /**
     * Stores what a failed update says about a feed, for its screen. The next update that works clears it. Does nothing when
     * the feed has loaded or got another address since the update started ([lastUpdated], [url]).
     */
    @Query("""
        UPDATE feeds SET problem = :problem, failingSince = :failingSince, problemCheckedAt = :problemCheckedAt, lastUpdateError = :error
        WHERE id = :feedId AND url = :url AND lastUpdated = :lastUpdated
    """)
    suspend fun recordFailure(
        feedId: Long, url: String, lastUpdated: Long, problem: FeedProblem?, failingSince: Long?, problemCheckedAt: Long?, error: String?
    )

    /**
     * Marks a feed that keeps failing, which shows the warning in the list of podcasts. Returns 0 when it was marked
     * already, so the user hears about it once, until an update works again.
     */
    @Query("UPDATE feeds SET lastUpdateFailed = 1 WHERE id = :feedId AND lastUpdateFailed = 0")
    suspend fun markUpdateFailed(feedId: Long): Int

    @Delete
    suspend fun deleteFeed(feed: FeedEntity)

    /** @param autoUpdate false stops the updates of this podcast, null lets it follow the global setting */
    @Query("UPDATE feeds SET autoUpdate = :autoUpdate WHERE id = :feedId")
    suspend fun setAutoUpdate(feedId: Long, autoUpdate: Boolean?)

    @Query("UPDATE feeds SET playbackSpeed = :speed WHERE id = :feedId")
    suspend fun setPlaybackSpeed(feedId: Long, speed: Float?)

    @Query("UPDATE feeds SET primaryCategoryId = :categoryId WHERE id = :feedId")
    suspend fun updatePrimaryCategory(feedId: Long, categoryId: Long?)

    @Query("UPDATE feeds SET secondaryCategoryId = :categoryId WHERE id = :feedId")
    suspend fun updateSecondaryCategory(feedId: Long, categoryId: Long?)

    // ── Category cross-ref operations ─────────────────────────────────────────

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFeedCategoryRef(ref: FeedCategoryCrossRef)

    @Query("DELETE FROM feed_category_cross_ref WHERE feedId = :feedId AND isPrimary = :isPrimary")
    suspend fun deleteFeedCategoryRefByType(feedId: Long, isPrimary: Boolean)

    @Query("SELECT * FROM feed_category_cross_ref WHERE feedId = :feedId")
    suspend fun getCategoriesForFeed(feedId: Long): List<FeedCategoryCrossRef>

    // ── Category deletion helpers ─────────────────────────────────────────────
    // Used by CategoryRepository.deleteCategory() to implement the safe deletion
    // logic: never cascade to feeds; move them to Uncategorized instead.

    @Query("DELETE FROM feed_category_cross_ref WHERE categoryId = :categoryId")
    suspend fun deleteCrossRefsForCategory(categoryId: Long)

    /** The podcasts of category [from] join category [into], for a merge of the two. Run it in a transaction. */
    @Transaction
    suspend fun moveToCategory(from: Long, into: Long) {
        dropLinksOfFeedsInBoth(from, into)
        moveLinks(from, into)
        dropSecondaryOfFeedsInBoth(from, into)
        movePrimary(from, into)
        moveSecondary(from, into)
        markPrimaryLinks(into)
    }

    @Query("DELETE FROM feed_category_cross_ref WHERE categoryId = :from AND feedId IN (SELECT feedId FROM feed_category_cross_ref WHERE categoryId = :into)")
    suspend fun dropLinksOfFeedsInBoth(from: Long, into: Long)

    @Query("UPDATE feed_category_cross_ref SET categoryId = :into WHERE categoryId = :from")
    suspend fun moveLinks(from: Long, into: Long)

    /** A podcast that had one of the two as its main category and the other as its second one has one place left. */
    @Query("""
        UPDATE feeds SET secondaryCategoryId = NULL
        WHERE (primaryCategoryId = :from AND secondaryCategoryId = :into) OR (primaryCategoryId = :into AND secondaryCategoryId = :from)
    """)
    suspend fun dropSecondaryOfFeedsInBoth(from: Long, into: Long)

    @Query("UPDATE feeds SET primaryCategoryId = :into WHERE primaryCategoryId = :from")
    suspend fun movePrimary(from: Long, into: Long)

    @Query("UPDATE feeds SET secondaryCategoryId = :into WHERE secondaryCategoryId = :from")
    suspend fun moveSecondary(from: Long, into: Long)

    @Query("""
        UPDATE feed_category_cross_ref
        SET isPrimary = COALESCE((SELECT f.primaryCategoryId = :categoryId FROM feeds f WHERE f.id = feed_category_cross_ref.feedId), 0)
        WHERE categoryId = :categoryId
    """)
    suspend fun markPrimaryLinks(categoryId: Long)

    @Query("UPDATE feeds SET primaryCategoryId = NULL WHERE primaryCategoryId = :categoryId")
    suspend fun nullifyPrimaryCategory(categoryId: Long)

    @Query("UPDATE feeds SET secondaryCategoryId = NULL WHERE secondaryCategoryId = :categoryId")
    suspend fun nullifySecondaryCategory(categoryId: Long)

    // ── SmartPlay evaluation helpers ──────────────────────────────────────────

    /** Which feeds are in which categories, primary and secondary. */
    @Query("SELECT * FROM feed_category_cross_ref")
    fun getCategoryRefs(): Flow<List<FeedCategoryCrossRef>>

    @Query("SELECT * FROM feed_category_cross_ref")
    suspend fun getCategoryRefsList(): List<FeedCategoryCrossRef>
}
