package mobi.beyondpod.revival.data.repository

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import mobi.beyondpod.revival.data.local.BeyondPodDatabase
import mobi.beyondpod.revival.data.local.dao.EpisodeDao
import mobi.beyondpod.revival.data.local.dao.MAX_SQL_LIST
import mobi.beyondpod.revival.data.local.dao.FeedDao
import mobi.beyondpod.revival.data.local.dao.QueueSnapshotDao
import mobi.beyondpod.revival.data.local.dao.SmartPlaylistDao
import mobi.beyondpod.revival.data.local.entity.EpisodeEntity
import mobi.beyondpod.revival.data.local.entity.EpisodeRssUpdate
import mobi.beyondpod.revival.data.local.entity.PlayState
import mobi.beyondpod.revival.data.local.entity.QueueSnapshotEntity
import mobi.beyondpod.revival.data.local.entity.QueueSnapshotItemEntity
import java.io.File
import javax.inject.Inject

class EpisodeRepositoryImpl @Inject constructor(
    private val db: BeyondPodDatabase,
    private val episodeDao: EpisodeDao,
    private val feedDao: FeedDao,
    private val smartPlaylistDao: SmartPlaylistDao,
    private val queueSnapshotDao: QueueSnapshotDao
) : EpisodeRepository {

    // ── Queries ───────────────────────────────────────────────────────────────

    override fun getEpisodesForFeed(feedId: Long): Flow<List<EpisodeEntity>> =
        episodeDao.getEpisodesForFeed(feedId)

    override suspend fun getEpisodeById(id: Long): EpisodeEntity? =
        episodeDao.getEpisodeById(id)

    override fun getEpisodeFlow(id: Long): Flow<EpisodeEntity?> = episodeDao.getEpisodeFlow(id)

    override suspend fun getNextNewerEpisode(feedId: Long, currentPubDate: Long): EpisodeEntity? =
        episodeDao.getNextNewerEpisode(feedId, currentPubDate)

    override suspend fun getNextOlderEpisode(feedId: Long, currentPubDate: Long): EpisodeEntity? =
        episodeDao.getNextOlderEpisode(feedId, currentPubDate)

    override fun getQueuedEpisodes(): Flow<List<EpisodeEntity>> =
        episodeDao.getQueuedEpisodes()

    override fun getActiveQueueSnapshot(): Flow<QueueSnapshotEntity?> =
        queueSnapshotDao.getActiveSnapshot()

    override fun searchEpisodes(query: String): Flow<List<EpisodeEntity>> =
        episodeDao.searchEpisodes(query)

    // ── What to Play sections ─────────────────────────────────────────────────

    override fun getLatestEpisodes(limit: Int): Flow<List<EpisodeEntity>> =
        episodeDao.getLatestEpisodes(limit)

    override fun getLatestDownloads(limit: Int): Flow<List<EpisodeEntity>> =
        episodeDao.getDownloadedByPubDate(limit)

    override fun getRecentDownloads(limit: Int): Flow<List<EpisodeEntity>> =
        episodeDao.getDownloadedEpisodes().map { it.take(limit) }

    override fun getRecentlyPlayed(limit: Int): Flow<List<EpisodeEntity>> =
        episodeDao.getRecentlyPlayed(limit)

    override fun getStarredEpisodes(limit: Int): Flow<List<EpisodeEntity>> =
        episodeDao.getStarredEpisodes().map { it.take(limit) }

    // ── My Episodes ───────────────────────────────────────────────────────────

    override fun getMyEpisodes(): Flow<List<EpisodeEntity>> =
        episodeDao.getMyEpisodesOrdered()

    override suspend fun addToMyEpisodes(episodeId: Long) =
        episodeDao.addToMyEpisodes(episodeId, System.currentTimeMillis())

    override suspend fun toggleMyEpisodes(episodeId: Long) {
        val episode = episodeDao.getEpisodeById(episodeId) ?: return
        if (episode.isInMyEpisodes) removeFromMyEpisodes(episodeId) else addToMyEpisodes(episodeId)
    }

    override suspend fun removeFromMyEpisodes(episodeId: Long) = db.withTransaction {
        episodeDao.removeFromMyEpisodes(listOf(episodeId))
        myEpisodesPlaylistId()?.let { queueSnapshotDao.removeFromQueueFrom(it, episodeId) }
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

    override suspend fun markPlayed(episodeId: Long) = db.withTransaction {
        episodeDao.updatePlayState(episodeId, PlayState.PLAYED)
        episodeDao.removeFromMyEpisodes(listOf(episodeId))
    }

    override suspend fun finishPlaying(episodeId: Long) = db.withTransaction {
        if (episodeDao.recordFinishedPlay(episodeId, System.currentTimeMillis()) > 0) {
            episodeDao.removeFromMyEpisodes(listOf(episodeId))
        }
    }

    override suspend fun markUnplayed(episodeId: Long) {
        episodeDao.updatePlayState(episodeId, PlayState.NEW)
    }

    /**
     * Persist playback position and compute playedFraction. Called every 5 seconds during
     * playback and on every pause event (§0.4 — position fidelity is critical).
     */
    override suspend fun savePlayPosition(episodeId: Long, positionMs: Long) {
        val episode = episodeDao.getEpisodeById(episodeId) ?: return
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

    override suspend fun toggleStar(episodeId: Long) {
        val episode = episodeDao.getEpisodeById(episodeId) ?: return
        episodeDao.updateIsStarred(episodeId, !episode.isStarred)
    }

    override suspend fun toggleProtected(episodeId: Long) {
        val episode = episodeDao.getEpisodeById(episodeId) ?: return
        episodeDao.updateIsProtected(episodeId, !episode.isProtected)
    }

    // ── Batch ─────────────────────────────────────────────────────────────────

    override suspend fun batchMarkPlayed(episodeIds: List<Long>) = db.withTransaction {
        episodeDao.batchUpdatePlayState(episodeIds, PlayState.PLAYED)
        episodeDao.removeFromMyEpisodes(episodeIds)
    }

    override suspend fun batchMarkUnplayed(episodeIds: List<Long>) {
        episodeDao.batchUpdatePlayState(episodeIds, PlayState.NEW)
    }

    override suspend fun batchAddToMyEpisodes(episodeIds: List<Long>) {
        episodeIds.forEach { addToMyEpisodes(it) }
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

    override suspend fun deleteEpisodeFile(episodeId: Long): Result<Unit> = runCatching {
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

    // ── Feed refresh ──────────────────────────────────────────────────────────

    override suspend fun upsertFromRss(feedId: Long, episodes: List<EpisodeEntity>): List<Long> {
        val incoming = EpisodeMatcher.distinct(episodes)
        val matches = EpisodeMatcher.match(incoming, episodeDao.getEpisodeIdentities(feedId))
        val (known, new) = incoming.zip(matches).partition { (_, id) -> id != null }

        episodeDao.updateFromRss(known.map { (episode, id) -> EpisodeRssUpdate.from(id!!, episode) })
        episodeDao.updateFileSizesFromRss(known.associate { (episode, id) -> id!! to episode.fileSizeBytes })
        return known.map { (_, id) -> id!! } + episodeDao.insertEpisodes(new.map { (episode, _) -> episode })
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private suspend fun myEpisodesPlaylistId(): Long? =
        smartPlaylistDao.getMyEpisodesPlaylist()?.id
}
