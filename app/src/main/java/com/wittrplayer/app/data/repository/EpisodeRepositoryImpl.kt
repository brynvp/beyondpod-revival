package com.wittrplayer.app.data.repository

import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.dao.EpisodeDao
import com.wittrplayer.app.data.local.dao.MAX_SQL_LIST
import com.wittrplayer.app.data.local.dao.FeedDao
import com.wittrplayer.app.data.local.dao.QueueSnapshotDao
import com.wittrplayer.app.data.local.dao.SmartPlaylistDao
import com.wittrplayer.app.data.local.entity.isFinished
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.EpisodeSummary
import com.wittrplayer.app.data.local.entity.EpisodeRssUpdate
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.local.entity.QueueSnapshotEntity
import com.wittrplayer.app.data.local.entity.QueueSnapshotItemEntity
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

class EpisodeRepositoryImpl @Inject constructor(
    private val db: WittrPlayerDatabase,
    private val episodeDao: EpisodeDao,
    private val feedDao: FeedDao,
    private val smartPlaylistDao: SmartPlaylistDao,
    private val queueSnapshotDao: QueueSnapshotDao
) : EpisodeRepository {

    // ── Queries ───────────────────────────────────────────────────────────────

    override fun getSummariesForFeed(feedId: Long): Flow<List<EpisodeSummary>> =
        episodeDao.getSummariesForFeed(feedId).distinctUntilChanged()   // Room asks again at every write to the table, also for other podcasts

    override suspend fun getEpisodesByIds(ids: List<Long>): List<EpisodeEntity> = episodeDao.getEpisodesByIds(ids)

    override suspend fun findByTitleWord(word: String, limit: Int): List<EpisodeSummary> =
        episodeDao.findByTitleWord(word.filterNot { it == '%' || it == '_' }, limit)

    override fun getUnplayedOnPhoneCounts(): Flow<Map<Long, Int>> =
        episodeDao.getUnplayedOnPhoneCounts().map { counts -> counts.associate { it.feedId to it.count } }.distinctUntilChanged()

    override suspend fun getEpisodeById(id: Long): EpisodeEntity? =
        episodeDao.getEpisodeById(id)

    override fun getEpisodeFlow(id: Long): Flow<EpisodeEntity?> = episodeDao.getEpisodeFlow(id)

    override suspend fun getNextNewerEpisode(feedId: Long, currentPubDate: Long): EpisodeEntity? =
        episodeDao.getNextNewerEpisode(feedId, currentPubDate)

    override suspend fun getNextOlderEpisode(feedId: Long, currentPubDate: Long): EpisodeEntity? =
        episodeDao.getNextOlderEpisode(feedId, currentPubDate)

    override fun getActiveQueueSnapshot(): Flow<QueueSnapshotEntity?> =
        queueSnapshotDao.getActiveSnapshot()

    // ── What to Play sections ─────────────────────────────────────────────────

    override fun getRecentlyPlayed(limit: Int): Flow<List<EpisodeEntity>> =
        episodeDao.getRecentlyPlayed(limit)

    override fun getStarredEpisodes(limit: Int): Flow<List<EpisodeEntity>> =
        episodeDao.getStarredEpisodes().map { it.take(limit) }

    // ── My Episodes ───────────────────────────────────────────────────────────

    override fun getMyEpisodes(): Flow<List<EpisodeEntity>> =
        episodeDao.getMyEpisodesOrdered()

    override suspend fun addToMyEpisodes(episodeId: Long) =
        episodeDao.addToMyEpisodes(episodeId, System.currentTimeMillis())

    override suspend fun removeFromMyEpisodes(episodeId: Long) = db.withTransaction {
        val episode = episodeDao.getEpisodeById(episodeId)?.takeIf { it.isInMyEpisodes } ?: return@withTransaction null
        val before = episodeDao.getMyEpisodesIds()
        val isAutoAdded = episodeDao.isAutoAddedToMyEpisodes(episodeId) > 0
        episodeDao.removeFromMyEpisodes(listOf(episodeId))
        val queue = myEpisodesPlaylistId()?.let { queueSnapshotDao.removeFromQueueFrom(it, episodeId) }
        RemovedFromMyEpisodes(episodeId, before, isAutoAdded, episode.addedToMyEpisodes ?: System.currentTimeMillis(), queue)
    }

    override suspend fun restoreToMyEpisodes(removed: RemovedFromMyEpisodes) = db.withTransaction {
        val now = episodeDao.getMyEpisodesIds()
        if (episodeDao.joinMyEpisodes(removed.episodeId, removed.addedAt) > 0) {
            episodeDao.appendToMyEpisodes(removed.episodeId, removed.isAutoAdded)
            val previous = removed.before.takeWhile { it != removed.episodeId }.lastOrNull { it in now }
            val index = now.indexOf(previous) + 1
            episodeDao.reorderMyEpisodes(now.take(index) + removed.episodeId + now.drop(index))
        }
        removed.queue?.let { queueSnapshotDao.restore(it) }
        Unit
    }

    override suspend fun reorderMyEpisodes(orderedEpisodeIds: List<Long>) = db.withTransaction {
        val before = episodeDao.getMyEpisodesIds()
        episodeDao.reorderMyEpisodes(orderedEpisodeIds)
        myEpisodesPlaylistId()?.let { queueSnapshotDao.reorderQueueFrom(it, before, episodeDao.getMyEpisodesIds()) }
        Unit
    }

    override suspend fun clearMyEpisodes() = db.withTransaction {
        episodeDao.clearMyEpisodes()
        myEpisodesPlaylistId()?.let { queueSnapshotDao.clearQueueFrom(it) }
        Unit
    }

    // ── Play state ────────────────────────────────────────────────────────────

    override suspend fun finishPlaying(episodeId: Long) = db.withTransaction {
        if (episodeDao.recordFinishedPlay(episodeId, System.currentTimeMillis()) > 0) {
            episodeDao.removeFromMyEpisodes(listOf(episodeId))
        }
    }

    /**
     * Persist playback position and compute playedFraction. Called every 5 seconds during
     * playback and on every pause event (§0.4 — position fidelity is critical).
     */
    override suspend fun savePlayPosition(episodeId: Long, positionMs: Long): Unit = db.withTransaction {
        // In one step, or a "mark as unplayed" in between is undone by what was read before it
        val episode = episodeDao.getEpisodeById(episodeId) ?: return@withTransaction
        val fraction = if (episode.duration > 0L) {
            (positionMs.toFloat() / episode.duration.toFloat()).coerceIn(0f, 1f)
        } else {
            episode.playedFraction
        }
        episodeDao.updatePlayPositionAndFraction(episodeId, positionMs, fraction)

        // Transition to IN_PROGRESS if the episode was NEW.
        if (episode.playState == PlayState.NEW && positionMs > 0L) {
            episodeDao.updatePlayState(episodeId, PlayState.IN_PROGRESS)
        }
        // Transition to PLAYED at ≥ 90% completion.
        if (fraction >= 0.90f && (episode.playState != PlayState.PLAYED || episode.replayPending)) {
            finishPlaying(episodeId)
        }
    }

    override suspend fun setPlaybackError(episodeId: Long, reason: String?) = episodeDao.setPlaybackError(episodeId, reason)

    override suspend fun setFavourite(episodeId: Long, isFavourite: Boolean) = db.withTransaction {
        episodeDao.updateIsStarred(episodeId, isFavourite)
        if (isFavourite) episodeDao.updateIsProtected(episodeId, true)
    }

    override suspend fun setProtected(episodeId: Long, isProtected: Boolean) =
        episodeDao.updateIsProtected(episodeId, isProtected)

    override suspend fun markUnplayed(episodeId: Long) = episodeDao.markUnplayed(episodeId)

    // ── Batch ─────────────────────────────────────────────────────────────────

    override suspend fun batchMarkPlayed(episodeIds: List<Long>) = db.withTransaction {
        episodeDao.batchUpdatePlayState(episodeIds, PlayState.PLAYED)
        episodeDao.removeFromMyEpisodes(episodeIds)
    }

    override suspend fun markAllPlayed(episodeIds: List<Long>): MarkedPlayed = db.withTransaction {
        val changed = episodeIds.chunked(MAX_SQL_LIST).flatMap { episodeDao.getEpisodesByIds(it) }.filterNot { it.isFinished }
        val list = episodeDao.getMyEpisodesIds()
        val left = changed.filter { it.isInMyEpisodes }.map {
            RemovedFromMyEpisodes(
                it.id, list, episodeDao.isAutoAddedToMyEpisodes(it.id) > 0, it.addedToMyEpisodes ?: System.currentTimeMillis(), queue = null
            )
        }
        batchMarkPlayed(episodeIds)
        MarkedPlayed(changed.associate { it.id to (it.playState to it.replayPending) }, left)
    }

    override suspend fun undoMarkPlayed(marked: MarkedPlayed) = db.withTransaction {
        marked.before.forEach { (id, was) -> episodeDao.restorePlayState(id, was.first, was.second) }
        // In the order they had, so each finds its neighbour again
        marked.leftMyEpisodes.sortedBy { it.before.indexOf(it.episodeId) }.forEach { restoreToMyEpisodes(it) }
    }

    override suspend fun markReplaying(episodeId: Long) {
        episodeDao.updatePlayState(episodeId, PlayState.IN_PROGRESS)
    }

    override suspend fun getFinishedIds(episodeIds: List<Long>): Set<Long> =
        episodeIds.distinct().chunked(MAX_SQL_LIST).flatMap { episodeDao.getFinishedIds(it) }.toSet()

    // ── Queue snapshot ────────────────────────────────────────────────────────

    override suspend fun buildQueueSnapshot(
        sourcePlaylistId: Long?,
        episodeIds: List<Long>,
        startEpisodeId: Long?
    ): Result<Unit> = runCatching {
        // A whole feed can be thousands of episodes, so this does not query them one by one.
        val episodes = episodeIds.distinct().chunked(MAX_SQL_LIST)
            .flatMap { episodeDao.getQueueFields(it) }
            .associateBy { it.id }
        val feedTitles = episodes.values.map { it.feedId }.distinct()
            .associateWith { feedDao.getFeedById(it)?.title ?: "" }

        val items = episodeIds.mapNotNull { episodes[it] }.mapIndexed { index, episode ->
            QueueSnapshotItemEntity(
                snapshotId = 0L,            // replaced by replaceActiveSnapshot
                episodeId = episode.id,
                position = index,
                episodeTitleSnapshot = episode.title,
                feedTitleSnapshot = feedTitles.getValue(episode.feedId),
                localFilePathSnapshot = episode.localFilePath,
                episodeUrlSnapshot = episode.url
            )
        }

        val snapshot = QueueSnapshotEntity(
            sourcePlaylistId = sourcePlaylistId,
            isActive = true,
            currentItemIndex = items.indexOfFirst { it.episodeId == startEpisodeId }.coerceAtLeast(0),
            currentItemPositionMs = 0L
        )
        queueSnapshotDao.replaceActiveSnapshot(snapshot, items)
    }

    // ── File operations ───────────────────────────────────────────────────────

    override suspend fun deleteEpisodeFile(episodeId: Long): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val episode = episodeDao.getEpisodeById(episodeId)
                ?: throw NoSuchElementException("Episode $episodeId not found")
            // isProtected is an absolute veto — no exceptions (CLAUDE.md rule #4).
            require(!episode.isProtected) {
                "Cannot delete file for protected episode $episodeId"
            }
            require(feedDao.getFeedById(episode.feedId)?.isVirtualFeed != true) {
                "Episode $episodeId is the user's own file in a folder feed"
            }
            episode.localFilePath?.let { path ->
                val file = File(path)
                if (file.exists()) file.delete()
            }
            episodeDao.markDownloadDeleted(episodeId)
        }
    }

    // ── Feed refresh ──────────────────────────────────────────────────────────

    override suspend fun upsertFromRss(feedId: Long, episodes: List<EpisodeEntity>): List<Long> = db.withTransaction {
        val incoming = EpisodeMatcher.distinct(episodes)
        val matches = EpisodeMatcher.match(incoming, episodeDao.getEpisodeIdentities(feedId))
        val (known, new) = incoming.zip(matches).partition { (_, id) -> id != null }

        // Most episodes of a feed are the same at every update. Writing them anyway rewrote every row with its show notes
        val updates = known.map { (episode, id) -> EpisodeRssUpdate.from(id!!, episode) }
        val stored = updates.map { it.id }.chunked(MAX_SQL_LIST).flatMapTo(HashSet()) { episodeDao.getRssColumns(it) }
        episodeDao.updateFromRss(updates.filterNot { it in stored })
        episodeDao.updateFileSizesFromRss(known.associate { (episode, id) -> id!! to episode.fileSizeBytes })
        known.map { (_, id) -> id!! } + episodeDao.insertEpisodes(new.map { (episode, _) -> episode })
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private suspend fun myEpisodesPlaylistId(): Long? =
        smartPlaylistDao.getMyEpisodesPlaylist()?.id
}
