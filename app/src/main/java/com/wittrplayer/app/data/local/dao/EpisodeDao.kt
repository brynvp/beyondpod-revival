package com.wittrplayer.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import com.wittrplayer.app.data.local.entity.DOWNLOAD_CANCELLED
import com.wittrplayer.app.data.local.entity.DownloadClaim
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.BookProgress
import com.wittrplayer.app.data.local.entity.EpisodeSummary
import com.wittrplayer.app.data.local.entity.EpisodeIdentity
import com.wittrplayer.app.data.local.entity.EpisodeQueueFields
import com.wittrplayer.app.data.local.entity.EpisodeRssUpdate
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.settings.MyEpisodesPlace

/**
 * Most values to pass to one `IN (:list)`. SQLite allows 999 variables in a statement on Android 8 to 11 (API 26 to
 * 30) and throws "too many SQL variables" above that. Split any list that grows with the size of a feed.
 */
const val MAX_SQL_LIST = 900

private const val MY_EPISODES_ID = "(SELECT id FROM smart_playlists WHERE isDefault = 1 ORDER BY sortOrder, id LIMIT 1)"

private const val FROM_MY_EPISODES = """
    FROM episodes e
    LEFT JOIN manual_playlist_episodes m ON m.episodeId = e.id AND m.playlistId = $MY_EPISODES_ID
    WHERE e.isInMyEpisodes = 1
    ORDER BY m.position IS NULL, m.position, e.addedToMyEpisodes, e.id
"""

/** The columns of [EpisodeSummary]. */
private const val SUMMARY = "e.id, e.feedId, e.title, e.pubDate, e.mimeType, e.duration, e.playState, e.playedFraction, e.playCount, " +
    "e.lastPlayed, e.isStarred, e.isProtected, e.isArchived, e.downloadState, e.downloadError, e.playbackError, e.localFilePath, e.filePath, e.downloadedAt, e.replayPending, e.isInMyEpisodes"

@Dao
interface EpisodeDao {
    // G5: isArchived ASC pushes archived episodes to the bottom of each feed's list.
    // Within each group (live vs archived), episodes are sorted newest-first.
    // The ID keeps the order of the feed for episodes with the same date.
    @Query("SELECT $SUMMARY FROM episodes e WHERE feedId = :feedId ORDER BY isArchived ASC, pubDate DESC, id")
    fun getSummariesForFeed(feedId: Long): Flow<List<EpisodeSummary>>

    @Query("SELECT * FROM episodes WHERE feedId = :feedId ORDER BY isArchived ASC, pubDate DESC")
    suspend fun getEpisodesForFeedList(feedId: Long): List<EpisodeEntity>

    @Query("SELECT $SUMMARY FROM episodes e ORDER BY pubDate DESC")
    fun getAllSummaries(): Flow<List<EpisodeSummary>>

    @Query("SELECT $SUMMARY FROM episodes e WHERE feedId = :feedId ORDER BY pubDate DESC, id")
    suspend fun getFolderSummaries(feedId: Long): List<EpisodeSummary>

    /**
     * Episodes with [word] in their title, for a search by voice: those on the phone first, then the newest. [word] is taken as it
     * is written, so it must not hold "%" or "_".
     */
    @Query("""
        SELECT $SUMMARY FROM episodes e WHERE e.title LIKE '%' || :word || '%'
        ORDER BY e.downloadState = 'DOWNLOADED' DESC, e.pubDate DESC, e.id LIMIT :limit
    """)
    suspend fun findByTitleWord(word: String, limit: Int): List<EpisodeSummary>

    /** In no particular order. For one page of a list, so at most [MAX_SQL_LIST] IDs. */
    @Query("SELECT * FROM episodes WHERE id IN (:episodeIds)")
    suspend fun getEpisodesByIds(episodeIds: List<Long>): List<EpisodeEntity>

    @Query("SELECT * FROM episodes WHERE id = :episodeId")
    suspend fun getEpisodeById(episodeId: Long): EpisodeEntity?

    @Query("SELECT * FROM episodes WHERE id = :episodeId")
    fun getEpisodeFlow(episodeId: Long): Flow<EpisodeEntity?>

    @Query("SELECT * FROM episodes WHERE guid = :guid AND feedId = :feedId LIMIT 1")
    suspend fun getEpisodeByGuid(guid: String, feedId: Long): EpisodeEntity?

    /** What a queue item copies from its episode, in no particular order. At most [MAX_SQL_LIST] IDs. */
    @Query("SELECT id, feedId, title, url, localFilePath FROM episodes WHERE id IN (:episodeIds)")
    suspend fun getQueueFields(episodeIds: List<Long>): List<EpisodeQueueFields>

    /** The episodes in [episodeIds] that are finished, see [com.wittrplayer.app.data.local.entity.isFinished]. At most [MAX_SQL_LIST] IDs. */
    @Query("SELECT id FROM episodes WHERE id IN (:episodeIds) AND playState = 'PLAYED' AND replayPending = 0")
    suspend fun getFinishedIds(episodeIds: List<Long>): List<Long>

    @Query("SELECT id FROM episodes WHERE feedId = :feedId")
    suspend fun getEpisodeIds(feedId: Long): List<Long>

    /** Every episode of a feed, reduced to what [com.wittrplayer.app.data.repository.EpisodeMatcher] needs. */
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

    /** What [updateFromRss] would replace, to leave rows alone that have not changed. At most [MAX_SQL_LIST] IDs. */
    @Query("""
        SELECT id, guid, title, description, descriptionLinks, pubDate, url, mimeType, duration, imageUrl, author, chapterUrl,
               transcriptUrl, link, isArchived
        FROM episodes WHERE id IN (:episodeIds)
    """)
    suspend fun getRssColumns(episodeIds: List<Long>): List<EpisodeRssUpdate>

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

    /**
     * The user listened to this episode until 90% or the end: it becomes PLAYED and counts as one more play. Does
     * nothing when that is recorded already, so 90% and the end count once, until the episode is replayed.
     * Marking an episode as played by hand is not a play, and uses [updatePlayState].
     */
    @Query("""
        UPDATE episodes SET playState = 'PLAYED', replayPending = 0, lastPlayed = :now, playCount = playCount + 1
        WHERE id = :episodeId AND (playState != 'PLAYED' OR replayPending = 1)
    """)
    suspend fun recordFinishedPlay(episodeId: Long, now: Long): Int

    @Query("UPDATE episodes SET playState = :state, replayPending = 0 WHERE id = :episodeId")
    suspend fun updatePlayState(episodeId: Long, state: PlayState)

    /** As if it was never played. How often and when it was played before stays recorded. */
    @Query("UPDATE episodes SET playState = 'NEW', replayPending = 0, playPosition = 0, playedFraction = 0 WHERE id = :episodeId")
    suspend fun markUnplayed(episodeId: Long)

    @Query("UPDATE episodes SET playPosition = :position WHERE id = :episodeId")
    suspend fun updatePlayPosition(episodeId: Long, position: Long)

    @Query("UPDATE episodes SET playPosition = :position, playedFraction = :fraction WHERE id = :episodeId")
    suspend fun updatePlayPositionAndFraction(episodeId: Long, position: Long, fraction: Float)

    @Query("UPDATE episodes SET isStarred = :starred WHERE id = :episodeId")
    suspend fun updateIsStarred(episodeId: Long, starred: Boolean)

    @Query("UPDATE episodes SET isProtected = :protected WHERE id = :episodeId")
    suspend fun updateIsProtected(episodeId: Long, protected: Boolean)

    // ── My Episodes (§7.5) ────────────────────────────────────────────────────
    // isInMyEpisodes says what is in the list, manual_playlist_episodes in which order. Change them only here, so
    // they always change together. None of this touches the queue, the episode itself or its file.

    /** Live list of My Episodes in the user's order. */
    @Query("SELECT e.* $FROM_MY_EPISODES")
    fun getMyEpisodesOrdered(): Flow<List<EpisodeEntity>>

    @Query("SELECT $SUMMARY $FROM_MY_EPISODES")
    fun getMyEpisodesSummaries(): Flow<List<EpisodeSummary>>

    @Query("SELECT e.id $FROM_MY_EPISODES")
    suspend fun getMyEpisodesIds(): List<Long>

    /** Adds the episode at the end, for the user. Does nothing when it is already in the list. */
    @Transaction
    suspend fun addToMyEpisodes(episodeId: Long, now: Long) {
        if (joinMyEpisodes(episodeId, now) > 0) appendToMyEpisodes(episodeId, isAutoAdded = false)
    }

    @Transaction
    suspend fun removeFromMyEpisodes(episodeIds: List<Long>) {
        episodeIds.chunked(MAX_SQL_LIST).forEach {
            deleteMyEpisodesPositions(it)
            leaveMyEpisodes(it)
        }
    }

    @Transaction
    suspend fun clearMyEpisodes() = removeFromMyEpisodes(getMyEpisodesIds())

    /** Puts My Episodes in the order of [episodeIds]. Other IDs are ignored, and episodes it leaves out go to the end. */
    @Transaction
    suspend fun reorderMyEpisodes(episodeIds: List<Long>) {
        val rank = episodeIds.withIndex().associate { (index, id) -> id to index }
        getMyEpisodesIds().sortedBy { rank[it] ?: Int.MAX_VALUE }.forEachIndexed { index, id -> setMyEpisodesPosition(id, index) }
    }

    /** Returns 0 when the episode is already in the list or does not exist. */
    @Query("UPDATE episodes SET isInMyEpisodes = 1, addedToMyEpisodes = :now WHERE id = :episodeId AND isInMyEpisodes = 0")
    suspend fun joinMyEpisodes(episodeId: Long, now: Long): Int

    /**
     * The same for an automatic download that has just finished. A finished episode is left out, unless the user wants to
     * hear it again.
     */
    @Query("""
        UPDATE episodes SET isInMyEpisodes = 1, addedToMyEpisodes = :now
        WHERE id = :episodeId AND isInMyEpisodes = 0 AND isManualDownload = 0 AND playState != 'PLAYED'
    """)
    suspend fun autoJoinMyEpisodes(episodeId: Long, now: Long): Int

    /** [joinMyEpisodes] for a manual download of any feed, unless the episode was finished while it was downloading. */
    @Query("""
        UPDATE episodes SET isInMyEpisodes = 1, addedToMyEpisodes = :now
        WHERE id = :episodeId AND isInMyEpisodes = 0 AND isManualDownload = 1
        AND (playState != 'PLAYED' OR replayPending = 1)
    """)
    suspend fun manualDownloadJoinsMyEpisodes(episodeId: Long, now: Long): Int

    @Query("""
        INSERT OR REPLACE INTO manual_playlist_episodes (playlistId, episodeId, position, isAutoAdded)
        SELECT p.id, :episodeId,
            (SELECT COALESCE(MAX(position), -1) + 1 FROM manual_playlist_episodes WHERE playlistId = p.id), :isAutoAdded
        FROM smart_playlists p WHERE p.id = $MY_EPISODES_ID
    """)
    suspend fun appendToMyEpisodes(episodeId: Long, isAutoAdded: Boolean)

    /** At most [MAX_SQL_LIST] IDs. Call [removeFromMyEpisodes] instead. */
    @Query("UPDATE episodes SET isInMyEpisodes = 0, addedToMyEpisodes = NULL WHERE id IN (:episodeIds) AND isInMyEpisodes = 1")
    suspend fun leaveMyEpisodes(episodeIds: List<Long>)

    /** At most [MAX_SQL_LIST] IDs. Call [removeFromMyEpisodes] instead. */
    @Query("DELETE FROM manual_playlist_episodes WHERE playlistId = $MY_EPISODES_ID AND episodeId IN (:episodeIds)")
    suspend fun deleteMyEpisodesPositions(episodeIds: List<Long>)

    @Query("""
        UPDATE manual_playlist_episodes SET position = :position
        WHERE playlistId = $MY_EPISODES_ID AND episodeId = :episodeId AND position != :position
    """)
    suspend fun setMyEpisodesPosition(episodeId: Long, position: Int)

    @Query("""
        SELECT COUNT(*) FROM manual_playlist_episodes
        WHERE playlistId = $MY_EPISODES_ID AND episodeId = :episodeId AND isAutoAdded = 1
    """)
    suspend fun isAutoAddedToMyEpisodes(episodeId: Long): Int

    // NOTE: No updateQueueState() or isInQueue/queuePosition operations here.
    // All queue read/write goes through QueueSnapshotDao. (QA finding #1.)

    @Query("UPDATE episodes SET downloadState = :state, localFilePath = :path WHERE id = :episodeId")
    suspend fun updateDownloadState(episodeId: Long, state: DownloadStateEnum, path: String?)

    /**
     * From one state to another, and nothing when the episode is in a third state by now: the user may have asked for it, or
     * cancelled it, since the caller looked. Returns 1 when it changed.
     */
    @Query("UPDATE episodes SET downloadState = :to, localFilePath = NULL WHERE id = :episodeId AND downloadState = :from")
    suspend fun changeDownloadState(episodeId: Long, from: DownloadStateEnum, to: DownloadStateEnum): Int

    /** As [markDownloadFailed], for a download that runs: nothing when it was cancelled or released meanwhile. Returns 1 when it failed. */
    @Query("UPDATE episodes SET downloadState = 'FAILED', localFilePath = NULL, downloadError = :error WHERE id = :episodeId AND downloadState = 'DOWNLOADING'")
    suspend fun markRunningDownloadFailed(episodeId: Long, error: String): Int

    /** Use FinishedDownloads.fail, which also tells the user about a download they asked for. */
    @Query("UPDATE episodes SET downloadState = 'FAILED', localFilePath = NULL, downloadError = :error WHERE id = :episodeId")
    suspend fun markDownloadFailed(episodeId: Long, error: String)

    @Query("UPDATE episodes SET playbackError = :error WHERE id = :episodeId AND playbackError IS NOT :error")
    suspend fun setPlaybackError(episodeId: Long, error: String?)

    /** Downloads that failed and that the user did not dismiss. */
    @Query("""
        SELECT * FROM episodes WHERE downloadState = 'FAILED' AND downloadError IS NOT '$DOWNLOAD_CANCELLED'
        ORDER BY pubDate DESC, id
    """)
    fun getFailedDownloads(): Flow<List<EpisodeEntity>>

    /** The user does not want to see this failure any more. The episode then counts as a download they cancelled. */
    @Query("UPDATE episodes SET downloadError = '$DOWNLOAD_CANCELLED' WHERE id = :episodeId AND downloadState = 'FAILED'")
    suspend fun dismissFailedDownload(episodeId: Long)

    /** "Undo" for [dismissFailedDownload]. */
    @Query("""
        UPDATE episodes SET downloadError = :error
        WHERE id = :episodeId AND downloadState = 'FAILED' AND downloadError = '$DOWNLOAD_CANCELLED'
    """)
    suspend fun showFailedDownloadAgain(episodeId: Long, error: String?)

    @Query("SELECT * FROM episodes WHERE feedId = :feedId AND downloadState = 'FAILED'")
    suspend fun getFailedDownloadsOfFeed(feedId: Long): List<EpisodeEntity>

    /** The user stopped this download. Auto-download leaves it alone from now on, see [DOWNLOAD_CANCELLED]. */
    @Query("""
        UPDATE episodes SET downloadState = 'FAILED', localFilePath = NULL, downloadError = '$DOWNLOAD_CANCELLED', replayPending = 0
        WHERE id = :episodeId AND downloadState = 'DOWNLOADING'
    """)
    suspend fun markDownloadCancelled(episodeId: Long)

    /** What the file of a folder feed says about itself. */
    @Query("UPDATE episodes SET title = :title, author = :author, duration = :durationMs WHERE id = :episodeId")
    suspend fun updateTags(episodeId: Long, title: String, author: String, durationMs: Long)

    /**
     * The file of this episode was deleted, by the user or by cleanup. An episode that is in My Episodes only because it
     * was downloaded leaves the list as well. One that the user added stays, and can still be streamed.
     */
    @Transaction
    suspend fun markDownloadDeleted(episodeId: Long) {
        updateDownloadState(episodeId, DownloadStateEnum.DELETED, null)
        if (isAutoAddedToMyEpisodes(episodeId) > 0) removeFromMyEpisodes(listOf(episodeId))
    }

    /**
     * Records a finished download, with the real file size, and adds the episode to My Episodes: an automatic download at
     * the end, if its feed is set to, and a manual one at [manualPlace], unless that is null. An episode that is in the
     * list already keeps its place.
     *
     * Does nothing when the episode is no longer being downloaded, because the user cancelled it in the last moment.
     *
     * @param addsAutomatic whether an automatic download of this feed is added, see FeedSettings.addsDownloadsToMyEpisodes
     * @param topIsAfter the episode that plays from My Episodes now. "Top" is then the place right after it, so the
     *                   download plays next.
     */
    @Transaction
    suspend fun markDownloadComplete(
        episodeId: Long, path: String, fileSizeBytes: Long, now: Long,
        addsAutomatic: Boolean,
        manualPlace: MyEpisodesPlace? = MyEpisodesPlace.TOP, topIsAfter: Long? = null
    ): Int {
        val changed = storeFinishedDownload(episodeId, path, fileSizeBytes, now)
        if (changed == 0) return 0
        if (addsAutomatic && autoJoinMyEpisodes(episodeId, now) > 0) {
            appendToMyEpisodes(episodeId, isAutoAdded = true)
        } else if (manualPlace != null && manualDownloadJoinsMyEpisodes(episodeId, now) > 0) {
            appendToMyEpisodes(episodeId, isAutoAdded = true)
            if (manualPlace == MyEpisodesPlace.TOP) {
                val others = getMyEpisodesIds() - episodeId
                val index = others.indexOf(topIsAfter) + 1
                reorderMyEpisodes(others.take(index) + episodeId + others.drop(index))
            }
        }
        return changed
    }

    // ── Folder feeds ──────────────────────────────────────────────────────────

    /** Every file of every folder feed, also those that are gone. */
    @Query("SELECT guid, feedId FROM episodes WHERE feedId IN (SELECT id FROM feeds WHERE isVirtualFeed = 1)")
    suspend fun getFolderFiles(): List<FolderFileOwner>

    /** How far the user is in each book of a folder entry, and in the files directly in it. Files that are gone do not count. */
    @Query("""
        SELECT feedId, COUNT(*) AS files,
            SUM(playState = 'PLAYED' AND replayPending = 0) AS finished,
            SUM(playState = 'IN_PROGRESS') AS started,
            SUM(duration) AS durationMs,
            SUM(CASE WHEN playState = 'PLAYED' AND replayPending = 0 THEN duration
                WHEN playState = 'IN_PROGRESS' THEN MIN(playPosition, duration) ELSE 0 END) AS playedMs
        FROM episodes
        WHERE feedId IN (SELECT id FROM feeds WHERE id = :folderId OR inFolder = :folderId) AND downloadState != 'DELETED'
        GROUP BY feedId
    """)
    fun getBookProgress(folderId: Long): Flow<List<BookProgress>>

    /** @param uri through which the file can be opened now, @param path its place in the folder */
    @Query("UPDATE episodes SET url = :uri, localFilePath = :uri, filePath = :path WHERE id = :episodeId")
    suspend fun setFolderFile(episodeId: Long, uri: String, path: String)

    /** Call [markDownloadComplete] instead. */
    @Query("""
        UPDATE episodes
        SET downloadState = 'DOWNLOADED', localFilePath = :path, fileSizeBytes = :fileSizeBytes,
            downloadedAt = :now, downloadError = NULL, playbackError = NULL, downloadId = NULL
        WHERE id = :episodeId AND downloadState = 'DOWNLOADING'
    """)
    suspend fun storeFinishedDownload(episodeId: Long, path: String, fileSizeBytes: Long, now: Long): Int

    /** What the app downloaded and still has. The files of a folder feed are the user's own. */
    @Query("""
        SELECT $SUMMARY FROM episodes e
        WHERE downloadState = 'DOWNLOADED' AND feedId IN (SELECT id FROM feeds WHERE isVirtualFeed = 0)
        ORDER BY downloadedAt DESC, id
    """)
    fun getDownloadedSummaries(): Flow<List<EpisodeSummary>>

    /** How large each file of [getDownloadedSummaries] is. */
    @Query("""
        SELECT id, fileSizeBytes AS bytes FROM episodes
        WHERE downloadState = 'DOWNLOADED' AND feedId IN (SELECT id FROM feeds WHERE isVirtualFeed = 0)
    """)
    fun getDownloadSizes(): Flow<List<DownloadSize>>

    @Query("SELECT localFilePath FROM episodes WHERE localFilePath IS NOT NULL")
    suspend fun getDownloadedPaths(): List<String>

    /** Downloaded or not. For a folder entry also those in its books. */
    @Query("SELECT COUNT(*) FROM episodes WHERE isProtected = 1 AND feedId IN (SELECT id FROM feeds WHERE id = :feedId OR inFolder = :feedId)")
    suspend fun countProtected(feedId: Long): Int

    @Query("SELECT id, title FROM episodes WHERE isProtected = 1")
    suspend fun getProtectedTitles(): List<EpisodeTitle>

    @Query("SELECT * FROM episodes WHERE isStarred = 1 ORDER BY pubDate DESC")
    fun getStarredEpisodes(): Flow<List<EpisodeEntity>>

    @Query("""
        SELECT * FROM episodes
        WHERE playState IN ('PLAYED', 'IN_PROGRESS')
        ORDER BY COALESCE(lastPlayed, pubDate) DESC
        LIMIT :limit
    """)
    fun getRecentlyPlayed(limit: Int = 5): Flow<List<EpisodeEntity>>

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
     * Claims an episode for one download. Returns 1 for the caller that did, and 0 for everyone else: the episode is
     * already on its way or on the device. DownloadRunner downloads what is claimed. An episode that is only marked for
     * streaming can be downloaded by the user, not by auto-download.
     */
    @Query("""
        UPDATE episodes
        SET downloadState = 'DOWNLOADING', downloadId = NULL, isManualDownload = :isManual,
            replayPending = (:isManual AND playState = 'PLAYED'),
            downloadMobileAllowed = :mobileAllowed, downloadAttempts = 0, downloadRetryAt = NULL, downloadRetries = 0
        WHERE id = :episodeId AND (
            downloadState NOT IN ('DOWNLOADING', 'QUEUED', 'DOWNLOADED')
            OR (:isManual AND downloadState = 'QUEUED')
        )
    """)
    suspend fun claimDownload(episodeId: Long, isManual: Boolean, mobileAllowed: Boolean = false): Int

    /** The user retries. An old reason would make the same failure look like a repeated automatic one. */
    @Query("UPDATE episodes SET downloadError = NULL WHERE id = :episodeId AND downloadState != 'DOWNLOADING'")
    suspend fun forgetDownloadError(episodeId: Long)

    /**
     * A feed update tries a download of the user again that failed for a reason that can pass. At most [max] times in a row:
     * a server that is gone for good would otherwise be asked at every update, for ever. Returns 0 when it was left alone.
     */
    @Query("""
        UPDATE episodes
        SET downloadState = 'DOWNLOADING', downloadId = NULL, downloadMobileAllowed = 0, downloadAttempts = 0, downloadRetryAt = NULL,
            downloadRetries = downloadRetries + 1
        WHERE id = :episodeId AND downloadState = 'FAILED' AND isManualDownload = 1 AND downloadRetries < :max
    """)
    suspend fun retryFailedDownload(episodeId: Long, max: Int): Int

    /** Ends the claim of an automatic download that has not become one of the user meanwhile. */
    @Query("UPDATE episodes SET downloadState = 'NOT_DOWNLOADED' WHERE id = :episodeId AND downloadState = 'DOWNLOADING' AND isManualDownload = 0")
    suspend fun releaseAutomaticDownload(episodeId: Long): Int

    /**
     * The keep window: the newest [count] episodes that are in the feed or on the phone. A download whose episode has left the
     * feed counts too, or a podcast whose feed lists 3 episodes could never keep 5.
     */
    @Query("""
        SELECT * FROM episodes
        WHERE feedId = :feedId AND downloadState != 'DELETED' AND (isArchived = 0 OR downloadState = 'DOWNLOADED')
        ORDER BY pubDate DESC, id ASC
        LIMIT :count
    """)
    suspend fun getKeepWindow(feedId: Long, count: Int): List<EpisodeEntity>

    /** Ends a claim without a file. */
    @Query("UPDATE episodes SET downloadState = :state WHERE id = :episodeId AND downloadState = 'DOWNLOADING'")
    suspend fun releaseDownload(episodeId: Long, state: DownloadStateEnum = DownloadStateEnum.NOT_DOWNLOADED): Int

    /** The user asked for an episode that auto-download is already fetching. It starts, or tries again, at once. */
    @Query("""
        UPDATE episodes SET isManualDownload = 1, replayPending = (playState = 'PLAYED'), downloadRetryAt = NULL,
            downloadMobileAllowed = MAX(downloadMobileAllowed, :mobileAllowed)
        WHERE id = :episodeId
    """)
    suspend fun markManualDownload(episodeId: Long, mobileAllowed: Boolean = false)

    /** The connection broke for the [attempts]th time in a row. */
    @Query("UPDATE episodes SET downloadAttempts = :attempts, downloadRetryAt = :retryAt WHERE id = :episodeId")
    suspend fun setDownloadRetry(episodeId: Long, attempts: Int, retryAt: Long?)

    /** Everything that waits to be downloaded or is downloading now, without what [getSystemDownloads] still has. */
    @Query("""
        SELECT id, feedId, isManualDownload, downloadMobileAllowed, downloadAttempts, downloadRetryAt
        FROM episodes WHERE downloadState = 'DOWNLOADING' AND downloadId IS NULL
    """)
    suspend fun getClaims(): List<DownloadClaim>

    @Query("SELECT * FROM episodes WHERE feedId = :feedId AND downloadState = 'DOWNLOADING'")
    suspend fun getDownloadingEpisodesForFeed(feedId: Long): List<EpisodeEntity>

    /** Every feed, hidden ones included. */
    @Query("SELECT * FROM episodes WHERE downloadState = 'DOWNLOADING' ORDER BY id")
    fun getActiveDownloads(): Flow<List<EpisodeEntity>>

    /**
     * For each podcast, how many of its episodes are on the phone and not finished. One that the user downloaded again to hear once
     * more counts. Podcasts without any are left out.
     */
    @Query("""
        SELECT feedId, COUNT(*) AS count FROM episodes
        WHERE downloadState = 'DOWNLOADED' AND NOT (playState = 'PLAYED' AND replayPending = 0)
        GROUP BY feedId
    """)
    fun getUnplayedOnPhoneCounts(): Flow<List<FeedCount>>

    /** Downloads that an earlier version of the app gave to Android's DownloadManager. */
    @Query("SELECT * FROM episodes WHERE downloadId IS NOT NULL AND downloadState IN ('DOWNLOADING', 'QUEUED')")
    suspend fun getSystemDownloads(): List<EpisodeEntity>

    /** From now on the app downloads this one itself. */
    @Query("UPDATE episodes SET downloadId = NULL, downloadState = 'DOWNLOADING' WHERE id = :episodeId AND downloadId IS NOT NULL")
    suspend fun takeOverDownload(episodeId: Long)

    /** Episodes that only wait to be streamed (STREAM_NEWEST). */
    @Query("SELECT * FROM episodes WHERE feedId = :feedId AND downloadState = 'QUEUED'")
    suspend fun getStreamQueuedForFeed(feedId: Long): List<EpisodeEntity>

    @Query("SELECT id FROM episodes WHERE downloadState = 'FAILED'")
    suspend fun getFailedDownloadIds(): List<Long>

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
        SET description = '', htmlDescription = '', descriptionLinks = NULL, author = '',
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

    // Batch operations support
    @Transaction
    suspend fun batchUpdatePlayState(episodeIds: List<Long>, state: PlayState) {
        episodeIds.chunked(MAX_SQL_LIST).forEach { updatePlayStates(it, state) }
    }

    /** Undoes "Mark All Played" for one episode, unless something else happened to it since. */
    @Query("UPDATE episodes SET playState = :state, replayPending = :replayPending WHERE id = :episodeId AND playState = 'PLAYED' AND replayPending = 0")
    suspend fun restorePlayState(episodeId: Long, state: PlayState, replayPending: Boolean)

    /** At most [MAX_SQL_LIST] IDs. Call [batchUpdatePlayState] instead. */
    @Query("UPDATE episodes SET playState = :state, replayPending = 0 WHERE id IN (:episodeIds)")
    suspend fun updatePlayStates(episodeIds: List<Long>, state: PlayState)
}

data class EpisodeTitle(val id: Long, val title: String)

/** @param guid the address under which the file was found first */
data class FolderFileOwner(val guid: String, val feedId: Long)

/** The size of one downloaded file, see [EpisodeDao.getDownloadSizes]. */
data class DownloadSize(val id: Long, val bytes: Long)

/** A number for one podcast, see [EpisodeDao.getUnplayedOnPhoneCounts]. */
data class FeedCount(val feedId: Long, val count: Int)
