package mobi.beyondpod.revival.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import mobi.beyondpod.revival.data.local.entity.DownloadStateEnum
import mobi.beyondpod.revival.data.local.entity.EpisodeEntity
import mobi.beyondpod.revival.data.local.entity.EpisodeIdentity
import mobi.beyondpod.revival.data.local.entity.EpisodeQueueFields
import mobi.beyondpod.revival.data.local.entity.EpisodeRssUpdate
import mobi.beyondpod.revival.data.local.entity.PlayState

/**
 * Most values to pass to one `IN (:list)`. SQLite allows 999 variables in a statement on Android 8 to 11 (API 26 to
 * 30) and throws "too many SQL variables" above that. Split any list that grows with the size of a feed.
 */
const val MAX_SQL_LIST = 900

@Dao
interface EpisodeDao {
    // G5: isArchived ASC pushes archived episodes to the bottom of each feed's list.
    // Within each group (live vs archived), episodes are sorted newest-first.
    @Query("SELECT * FROM episodes WHERE feedId = :feedId ORDER BY isArchived ASC, pubDate DESC")
    fun getEpisodesForFeed(feedId: Long): Flow<List<EpisodeEntity>>

    @Query("SELECT * FROM episodes WHERE feedId = :feedId ORDER BY isArchived ASC, pubDate DESC")
    suspend fun getEpisodesForFeedList(feedId: Long): List<EpisodeEntity>

    @Query("""
        SELECT * FROM episodes
        WHERE feedId = :feedId AND playState != 'PLAYED'
        ORDER BY pubDate DESC
        LIMIT :limit
    """)
    fun getUnplayedEpisodesForFeed(feedId: Long, limit: Int = 50): Flow<List<EpisodeEntity>>

    @Query("SELECT * FROM episodes ORDER BY pubDate DESC")
    fun getAllEpisodes(): Flow<List<EpisodeEntity>>

    // "What to Play" flat feed — all episodes newest-first, no download filter
    @Query("SELECT * FROM episodes ORDER BY pubDate DESC LIMIT :limit")
    fun getLatestEpisodes(limit: Int): Flow<List<EpisodeEntity>>

    // "What to Play" — only DOWNLOADED episodes, newest pubDate first
    @Query("SELECT * FROM episodes WHERE downloadState = 'DOWNLOADED' ORDER BY pubDate DESC LIMIT :limit")
    fun getDownloadedByPubDate(limit: Int): Flow<List<EpisodeEntity>>

    @Query("SELECT * FROM episodes WHERE id = :episodeId")
    suspend fun getEpisodeById(episodeId: Long): EpisodeEntity?

    @Query("SELECT * FROM episodes WHERE guid = :guid AND feedId = :feedId LIMIT 1")
    suspend fun getEpisodeByGuid(guid: String, feedId: Long): EpisodeEntity?

    /** What a queue item copies from its episode, in no particular order. At most [MAX_SQL_LIST] IDs. */
    @Query("SELECT id, feedId, title, url, localFilePath FROM episodes WHERE id IN (:episodeIds)")
    suspend fun getQueueFields(episodeIds: List<Long>): List<EpisodeQueueFields>

    /** The episodes in [episodeIds] that are finished. At most [MAX_SQL_LIST] IDs. */
    @Query("SELECT id FROM episodes WHERE id IN (:episodeIds) AND playState = 'PLAYED'")
    suspend fun getFinishedIds(episodeIds: List<Long>): List<Long>

    /** Every episode of a feed, reduced to what [mobi.beyondpod.revival.data.repository.EpisodeMatcher] needs. */
    @Query("SELECT id, guid, url, title, duration, pubDate FROM episodes WHERE feedId = :feedId ORDER BY id")
    suspend fun getEpisodeIdentities(feedId: Long): List<EpisodeIdentity>

    // Widget query — recent NEW or IN_PROGRESS episodes, newest first
    @Query("""
        SELECT * FROM episodes
        WHERE playState IN ('NEW', 'IN_PROGRESS')
        ORDER BY pubDate DESC
        LIMIT :limit
    """)
    suspend fun getRecentUnplayedForWidget(limit: Int): List<EpisodeEntity>

    @Upsert
    suspend fun upsertEpisode(episode: EpisodeEntity): Long

    @Insert
    suspend fun insertEpisodes(episodes: List<EpisodeEntity>): List<Long>

    /** Refreshes the RSS columns of stored episodes. Play, download and user state is not touched. */
    @Update(entity = EpisodeEntity::class)
    suspend fun updateFromRss(updates: List<EpisodeRssUpdate>)

    /** Stores the file sizes that the RSS gives, by episode ID. See [updateFileSizeFromRss]. */
    @Transaction
    suspend fun updateFileSizesFromRss(sizes: Map<Long, Long>) {
        sizes.forEach { (id, bytes) -> if (bytes > 0) updateFileSizeFromRss(id, bytes) }
    }

    /** Does nothing for an episode with a local file: the size on disk is the real one, the RSS often is not. */
    @Query("""
        UPDATE episodes SET fileSizeBytes = :bytes
        WHERE id = :episodeId AND localFilePath IS NULL AND fileSizeBytes != :bytes
    """)
    suspend fun updateFileSizeFromRss(episodeId: Long, bytes: Long)

    @Query("UPDATE episodes SET playState = :state, replayPending = 0 WHERE id = :episodeId")
    suspend fun updatePlayState(episodeId: Long, state: PlayState)

    @Query("UPDATE episodes SET playPosition = :position WHERE id = :episodeId")
    suspend fun updatePlayPosition(episodeId: Long, position: Long)

    @Query("UPDATE episodes SET playPosition = :position, playedFraction = :fraction WHERE id = :episodeId")
    suspend fun updatePlayPositionAndFraction(episodeId: Long, position: Long, fraction: Float)

    @Query("UPDATE episodes SET isStarred = :starred WHERE id = :episodeId")
    suspend fun updateIsStarred(episodeId: Long, starred: Boolean)

    @Query("UPDATE episodes SET isProtected = :protected WHERE id = :episodeId")
    suspend fun updateIsProtected(episodeId: Long, protected: Boolean)

    @Query("UPDATE episodes SET isInMyEpisodes = :inMyEpisodes, addedToMyEpisodes = :addedAt WHERE id = :episodeId")
    suspend fun updateIsInMyEpisodes(episodeId: Long, inMyEpisodes: Boolean, addedAt: Long?)

    @Query("UPDATE episodes SET isInMyEpisodes = 0, addedToMyEpisodes = NULL WHERE isInMyEpisodes = 1")
    suspend fun clearAllMyEpisodesFlags()

    /** Live list of My Episodes in the order they were added (oldest add first). */
    @Query("SELECT * FROM episodes WHERE isInMyEpisodes = 1 ORDER BY addedToMyEpisodes ASC")
    fun getMyEpisodesOrdered(): Flow<List<EpisodeEntity>>

    /** One-time backfill — marks all currently DOWNLOADED episodes as isInMyEpisodes. */
    @Query("""
        UPDATE episodes
        SET isInMyEpisodes = 1, addedToMyEpisodes = :timestamp
        WHERE downloadState = 'DOWNLOADED'
          AND isInMyEpisodes = 0
    """)
    suspend fun backfillDownloadedEpisodesToMyEpisodes(timestamp: Long)

    // NOTE: No updateQueueState() or isInQueue/queuePosition operations here.
    // All queue read/write goes through QueueSnapshotDao. (QA finding #1.)

    @Query("UPDATE episodes SET downloadState = :state, localFilePath = :path WHERE id = :episodeId")
    suspend fun updateDownloadState(episodeId: Long, state: DownloadStateEnum, path: String?)

    /**
     * Records a finished download, with the real file size, and adds the episode to My Episodes. Does nothing when the
     * episode no longer waits for system download [dmId], so a result that is handled twice counts once.
     */
    @Query("""
        UPDATE episodes
        SET downloadState = 'DOWNLOADED', localFilePath = :path, fileSizeBytes = :fileSizeBytes,
            downloadedAt = :now, isInMyEpisodes = 1, addedToMyEpisodes = :now
        WHERE id = :episodeId AND downloadId = :dmId AND downloadState IN ('DOWNLOADING', 'QUEUED')
    """)
    suspend fun markDownloadComplete(episodeId: Long, dmId: Long, path: String, fileSizeBytes: Long, now: Long): Int

    // Queue membership query — join through snapshot, not episode-level flags
    @Query("""
        SELECT e.* FROM episodes e
        INNER JOIN queue_snapshot_items qi ON e.id = qi.episodeId
        INNER JOIN queue_snapshots qs ON qi.snapshotId = qs.id
        WHERE qs.isActive = 1
        ORDER BY qi.position ASC
    """)
    fun getQueuedEpisodes(): Flow<List<EpisodeEntity>>

    // Check if a specific episode is in the active queue
    @Query("""
        SELECT COUNT(*) FROM queue_snapshot_items qi
        INNER JOIN queue_snapshots qs ON qi.snapshotId = qs.id
        WHERE qs.isActive = 1 AND qi.episodeId = :episodeId
    """)
    suspend fun isEpisodeInActiveQueue(episodeId: Long): Int  // > 0 means in queue

    @Query("SELECT * FROM episodes WHERE downloadState = 'DOWNLOADED' ORDER BY downloadedAt DESC")
    fun getDownloadedEpisodes(): Flow<List<EpisodeEntity>>

    @Query("SELECT * FROM episodes WHERE isStarred = 1 ORDER BY pubDate DESC")
    fun getStarredEpisodes(): Flow<List<EpisodeEntity>>

    @Query("""
        SELECT * FROM episodes
        WHERE playState IN ('PLAYED', 'IN_PROGRESS')
        ORDER BY COALESCE(lastPlayed, pubDate) DESC
        LIMIT :limit
    """)
    fun getRecentlyPlayed(limit: Int = 5): Flow<List<EpisodeEntity>>

    @Query("""
        SELECT e.* FROM episodes e
        WHERE e.playState = 'NEW'
        AND e.feedId IN (
            SELECT f.id FROM feeds f
            INNER JOIN feed_category_cross_ref x ON f.id = x.feedId
            WHERE x.categoryId = :categoryId
        )
        ORDER BY e.pubDate DESC
        LIMIT :limit
    """)
    fun getNewEpisodesForCategory(categoryId: Long, limit: Int = 100): Flow<List<EpisodeEntity>>

    // Full-text search across title and description
    @Query("""
        SELECT * FROM episodes
        WHERE title LIKE '%' || :query || '%'
        OR description LIKE '%' || :query || '%'
        ORDER BY pubDate DESC
    """)
    fun searchEpisodes(query: String): Flow<List<EpisodeEntity>>

    // Returns played downloaded non-protected episodes eligible for cleanup, oldest first.
    // isProtected = 0 is enforced here; the caller must NOT delete protected episodes.
    @Query("""
        SELECT * FROM episodes
        WHERE feedId = :feedId
        AND downloadState = 'DOWNLOADED'
        AND isProtected = 0
        AND playState = 'PLAYED'
        ORDER BY pubDate ASC
    """)
    suspend fun getPlayedDownloadedForCleanup(feedId: Long): List<EpisodeEntity>

    // Returns ALL downloaded non-protected episodes (played and unplayed), newest first.
    // Used for retention cleanup — keep the newest N, delete the rest.
    // isProtected = 0 enforced here; absolute veto rule #4 applies.
    //
    // Secondary sort: id ASC breaks ties when pubDate is equal (including when all = 0).
    // RSS feeds list newest episodes first, so lower row IDs = newer episodes. This ensures
    // retention always keeps the newest RSS episodes when pubDates are missing/corrupt.
    @Query("""
        SELECT * FROM episodes
        WHERE feedId = :feedId
        AND downloadState = 'DOWNLOADED'
        AND isProtected = 0
        ORDER BY pubDate DESC, id ASC
    """)
    suspend fun getAllDownloadedNonProtected(feedId: Long): List<EpisodeEntity>

    // Count episodes currently being downloaded or waiting to stream — used to calculate
    // how many slots remain before hitting the keepCount ceiling.
    @Query("""
        SELECT COUNT(*) FROM episodes
        WHERE feedId = :feedId AND downloadState IN ('DOWNLOADING', 'QUEUED')
    """)
    suspend fun countInFlightDownloads(feedId: Long): Int

    // Unplayed episodes that auto-download has ready on the device — the DOWNLOAD_IN_ORDER backlog.
    // Manual downloads are left out, so they never hold up the series.
    @Query("""
        SELECT COUNT(*) FROM episodes
        WHERE feedId = :feedId AND downloadState = 'DOWNLOADED'
        AND playState IN ('NEW', 'IN_PROGRESS') AND isManualDownload = 0
    """)
    suspend fun countUnplayedAutoDownloads(feedId: Long): Int

    // Episodes available for auto-download in serial order, oldest first.
    // Excludes archived episodes — they're no longer in the RSS and should not be auto-downloaded.
    // Only unplayed episodes: a played one would not count towards countUnplayedAutoDownloads, so
    // auto-download would keep fetching.
    // Secondary sort: id DESC breaks pubDate ties — higher id = parsed later in RSS = older episode.
    @Query("""
        SELECT * FROM episodes
        WHERE feedId = :feedId AND downloadState = 'NOT_DOWNLOADED' AND isArchived = 0
        AND playState IN ('NEW', 'IN_PROGRESS')
        ORDER BY pubDate ASC, id DESC LIMIT :count
    """)
    suspend fun getNotDownloadedOldest(feedId: Long, count: Int): List<EpisodeEntity>

    // Target download window: the keepCount newest non-archived episodes, any download state.
    // Used by GLOBAL/DOWNLOAD_NEWEST to define WHICH episodes SHOULD be on disk — the canonical
    // "keep the Y newest" window. DELETED episodes are intentionally excluded: a user-deleted
    // episode should not hold a window slot and block newer content from being downloaded.
    // Excluding DELETED means deleting ep5 causes ep6 to slide into the window automatically,
    // so the next auto-chain call enqueues ep6 without ping-pong re-downloading ep5.
    // (Retention-cleaned episodes are also DELETED and equally should not re-block the window.)
    @Query("""
        SELECT * FROM episodes
        WHERE feedId = :feedId AND isArchived = 0 AND downloadState != 'DELETED'
        ORDER BY pubDate DESC, id ASC
        LIMIT :count
    """)
    suspend fun getNewestEpisodesForWindow(feedId: Long, count: Int): List<EpisodeEntity>

    // Auto-advance: nearest episode in same feed with pubDate strictly after current (ascending = oldest match first)
    @Query("SELECT * FROM episodes WHERE feedId = :feedId AND pubDate > :currentPubDate ORDER BY pubDate ASC LIMIT 1")
    suspend fun getNextNewerEpisode(feedId: Long, currentPubDate: Long): EpisodeEntity?

    // Auto-advance: nearest episode in same feed with pubDate strictly before current (descending = newest match first)
    @Query("SELECT * FROM episodes WHERE feedId = :feedId AND pubDate < :currentPubDate ORDER BY pubDate DESC LIMIT 1")
    suspend fun getNextOlderEpisode(feedId: Long, currentPubDate: Long): EpisodeEntity?

    /**
     * Claims an episode for one download, before anything slow happens. Returns 1 for the caller that may start it and
     * 0 for everyone else: the episode is already on its way or on the device. [attachDownload] completes the claim.
     */
    @Query("""
        UPDATE episodes
        SET downloadState = 'DOWNLOADING', downloadId = NULL, isManualDownload = :isManual,
            replayPending = (:isManual AND playState = 'PLAYED')
        WHERE id = :episodeId AND downloadState NOT IN ('DOWNLOADING', 'QUEUED', 'DOWNLOADED')
    """)
    suspend fun claimDownload(episodeId: Long, isManual: Boolean): Int

    /** Stores the system download ID of a claimed episode. Returns 0 when the download was cancelled meanwhile. */
    @Query("""
        UPDATE episodes SET downloadId = :dmId
        WHERE id = :episodeId AND downloadState = 'DOWNLOADING' AND downloadId IS NULL
    """)
    suspend fun attachDownload(episodeId: Long, dmId: Long): Int

    /** Ends a claim that never got a system download. Does nothing once it has one. */
    @Query("""
        UPDATE episodes SET downloadState = :state
        WHERE id = :episodeId AND downloadState = 'DOWNLOADING' AND downloadId IS NULL
    """)
    suspend fun releaseDownload(episodeId: Long, state: DownloadStateEnum = DownloadStateEnum.NOT_DOWNLOADED): Int

    // The user asked for an episode that auto-download is already fetching
    @Query("UPDATE episodes SET isManualDownload = 1, replayPending = (playState = 'PLAYED') WHERE id = :episodeId")
    suspend fun markManualDownload(episodeId: Long)

    // Look up an episode by the DownloadManager ID stored at enqueue time
    @Query("SELECT * FROM episodes WHERE downloadId = :downloadManagerId LIMIT 1")
    suspend fun getEpisodeByDownloadManagerId(downloadManagerId: Long): EpisodeEntity?

    // G11: episodes currently in-flight (DOWNLOADING or QUEUED) for a given feed.
    // Called before feedDao.deleteFeed() so the CASCADE hasn't wiped the rows yet.
    @Query("""
        SELECT * FROM episodes
        WHERE feedId = :feedId AND downloadState IN ('DOWNLOADING', 'QUEUED')
        AND downloadId IS NOT NULL
    """)
    suspend fun getDownloadingEpisodesForFeed(feedId: Long): List<EpisodeEntity>

    /** The same for every feed, hidden ones included. */
    @Query("SELECT * FROM episodes WHERE downloadState IN ('DOWNLOADING', 'QUEUED') AND downloadId IS NOT NULL")
    suspend fun getAllDownloadingEpisodes(): List<EpisodeEntity>

    // STREAM_NEWEST streaming placeholders — QUEUED episodes with no DownloadManager ID.
    // QUEUED + null downloadId = marked for streaming (STREAM_NEWEST strategy).
    // QUEUED + non-null downloadId = actual download waiting in DownloadManager (other strategies).
    // This query returns only the streaming placeholders so we can clean up stale ones.
    @Query("""
        SELECT * FROM episodes
        WHERE feedId = :feedId
        AND downloadState = 'QUEUED'
        AND downloadId IS NULL
    """)
    suspend fun getStreamQueuedForFeed(feedId: Long): List<EpisodeEntity>

    // Claims without a DownloadManager ID. Either the download is being started right now, or the app was
    // killed while starting it (a "ghost"). Ghosts are counted by countInFlightDownloads but invisible to
    // getDownloadingEpisodesForFeed (downloadId IS NOT NULL), so they must be released: they would inflate
    // inFlight → slots=0 forever.
    //
    // NOTE: QUEUED + null downloadId is intentional for STREAM_NEWEST strategy — those rows
    // are valid "streamable" placeholders and are NOT claims.
    @Query("SELECT * FROM episodes WHERE downloadState = 'DOWNLOADING' AND downloadId IS NULL")
    suspend fun getClaimedEpisodes(): List<EpisodeEntity>

    // Partial download resume support (legacy — kept for DB schema compatibility)
    @Query("UPDATE episodes SET downloadBytesDownloaded = :bytes WHERE id = :episodeId")
    suspend fun updateDownloadProgress(episodeId: Long, bytes: Long)

    // Mark as archived (episode no longer appears in feed RSS)
    @Transaction
    suspend fun archiveRemovedEpisodes(feedId: Long, activeIds: List<Long>) {
        (getLiveEpisodeIds(feedId) - activeIds.toSet()).chunked(MAX_SQL_LIST).forEach { archiveEpisodes(it) }
    }

    @Query("SELECT id FROM episodes WHERE feedId = :feedId AND isArchived = 0")
    suspend fun getLiveEpisodeIds(feedId: Long): List<Long>

    /** At most [MAX_SQL_LIST] IDs. Call [archiveRemovedEpisodes] instead. */
    @Query("UPDATE episodes SET isArchived = 1 WHERE id IN (:episodeIds)")
    suspend fun archiveEpisodes(episodeIds: List<Long>)

    /**
     * Frees the space that old show notes take up. The row itself always stays, with its identity fields and
     * play state: deleting it loses the play history, and the episode comes back as new when the RSS still
     * lists it or lists it again.
     *
     * Only episodes that have left the RSS (archived) are reduced. A refresh would fill the others again.
     * Starred, protected and downloaded episodes keep everything.
     */
    @Query("""
        UPDATE episodes
        SET description = '', htmlDescription = '', author = '',
            imageUrl = NULL, chapterUrl = NULL, transcriptUrl = NULL
        WHERE feedId = :feedId
          AND isArchived = 1
          AND downloadState IN ('NOT_DOWNLOADED', 'DELETED')
          AND playState = 'PLAYED'
          AND isProtected = 0
          AND isStarred = 0
          AND pubDate < :cutoffMs
          AND (description != '' OR htmlDescription != '' OR author != '' OR imageUrl IS NOT NULL
               OR chapterUrl IS NOT NULL OR transcriptUrl IS NOT NULL)
    """)
    suspend fun purgeOldEpisodeDetails(feedId: Long, cutoffMs: Long): Int

    // Played fraction update (for "Played Portion" sort)
    @Query("UPDATE episodes SET playedFraction = :fraction WHERE id = :episodeId")
    suspend fun updatePlayedFraction(episodeId: Long, fraction: Float)

    // Batch operations support
    @Transaction
    suspend fun batchUpdatePlayState(episodeIds: List<Long>, state: PlayState) {
        episodeIds.chunked(MAX_SQL_LIST).forEach { updatePlayStates(it, state) }
    }

    /** At most [MAX_SQL_LIST] IDs. Call [batchUpdatePlayState] instead. */
    @Query("UPDATE episodes SET playState = :state, replayPending = 0 WHERE id IN (:episodeIds)")
    suspend fun updatePlayStates(episodeIds: List<Long>, state: PlayState)
}
