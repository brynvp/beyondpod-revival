package mobi.beyondpod.revival.data.repository

import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import mobi.beyondpod.revival.data.local.dao.EpisodeDao
import mobi.beyondpod.revival.data.local.dao.FeedDao
import mobi.beyondpod.revival.data.local.dao.SmartPlaylistDao
import mobi.beyondpod.revival.data.local.entity.EpisodeEntity
import mobi.beyondpod.revival.data.local.entity.EpisodeSortOrder
import mobi.beyondpod.revival.data.local.entity.PlaylistRuleMode
import mobi.beyondpod.revival.data.local.entity.RuleField
import mobi.beyondpod.revival.data.local.entity.RuleOperator
import mobi.beyondpod.revival.data.local.entity.SmartPlaylistEntity
import mobi.beyondpod.revival.data.local.entity.SmartPlaylistRule
import javax.inject.Inject
import kotlin.random.Random

class PlaylistRepositoryImpl @Inject constructor(
    private val smartPlaylistDao: SmartPlaylistDao,
    private val episodeDao: EpisodeDao,
    private val feedDao: FeedDao
) : PlaylistRepository {

    private val gson = Gson()

    override fun getAllPlaylists(): Flow<List<SmartPlaylistEntity>> =
        smartPlaylistDao.getAllPlaylists()

    override suspend fun getPlaylistById(id: Long): SmartPlaylistEntity? =
        smartPlaylistDao.getPlaylistById(id)

    override fun getPlaylistFlow(id: Long): Flow<SmartPlaylistEntity?> =
        smartPlaylistDao.getPlaylistFlow(id)

    override suspend fun getMyEpisodesPlaylist(): SmartPlaylistEntity? =
        smartPlaylistDao.getMyEpisodesPlaylist()

    override suspend fun createPlaylist(playlist: SmartPlaylistEntity): Long =
        smartPlaylistDao.upsertPlaylist(playlist.copy(isDefault = false))

    override suspend fun updatePlaylist(playlist: SmartPlaylistEntity) {
        val stored = smartPlaylistDao.getPlaylistById(playlist.id) ?: return
        smartPlaylistDao.upsertPlaylist(playlist.copy(isDefault = stored.isDefault))
    }

    override suspend fun setPlaybackSpeed(playlistId: Long, speed: Float?) =
        smartPlaylistDao.setPlaybackSpeed(playlistId, speed)

    /**
     * Delete a playlist. My Episodes (isDefault = true) is indestructible — §7.5 rule #3.
     */
    override suspend fun deletePlaylist(playlist: SmartPlaylistEntity) {
        check(!playlist.isDefault && smartPlaylistDao.getPlaylistById(playlist.id)?.isDefault != true) {
            "My Episodes (isDefault = true) cannot be deleted — it is indestructible (§7.5)"
        }
        smartPlaylistDao.deletePlaylist(playlist)
    }

    /**
     * Evaluate the playlist rules against the live episode database and return a Flow
     * that re-emits whenever episode data changes.
     *
     * SEQUENTIAL_BLOCKS mode: each block contributes N episodes from a source in a given order.
     * FILTER_RULES mode: all rules are applied as predicates against the full episode pool.
     * My Episodes is the user's own list, in its own order, and is never evaluated from rules (§7.5).
     */
    override fun evaluateSmartPlaylist(playlist: SmartPlaylistEntity): Flow<List<EpisodeEntity>> {
        if (playlist.isDefault) return episodeDao.getMyEpisodesOrdered()
        val seed = Random.nextLong()   // a random block keeps its order when the episodes change
        return combine(
            episodeDao.getAllEpisodes(), feedDao.getAllFeeds(), feedDao.getCategoryRefs()
        ) { episodes, feeds, categoryRefs ->
            PlaylistEvaluator(
                feedTitles      = feeds.associate { it.id to it.title },
                categoryFeedIds = categoryRefs.groupBy({ it.categoryId }, { it.feedId }).mapValues { it.value.toSet() },
                randomSeed      = seed
            ).evaluate(playlist, episodes)
        }.flowOn(Dispatchers.Default)
    }

    /**
     * Seed the five default SmartPlaylists on first run. No-op if My Episodes already exists.
     *
     * Only My Episodes has isDefault=true (§7.5). The others are ordinary playlists that the user can edit and delete:
     *   1. My Episodes   — IS_IN_MY_EPISODES IS true
     *   2. New Episodes  — PLAY_STATE IS NEW
     *   3. In Progress   — PLAY_STATE IS IN_PROGRESS
     *   4. Downloaded    — IS_DOWNLOADED IS true
     *   5. Starred       — IS_STARRED IS true
     */
    override suspend fun seedDefaultPlaylistsIfNeeded() {
        if (smartPlaylistDao.getMyEpisodesPlaylist() != null) return

        fun rules(vararg rules: SmartPlaylistRule): String = gson.toJson(rules)

        smartPlaylistDao.upsertPlaylist(
            SmartPlaylistEntity(
                name = "My Episodes",
                sortOrder = 0,
                isDefault = true,
                ruleMode = PlaylistRuleMode.FILTER_RULES,
                rulesJson = rules(SmartPlaylistRule(RuleField.IS_IN_MY_EPISODES, RuleOperator.IS, "true")),
                episodeSortOrder = EpisodeSortOrder.PUB_DATE_ASC
            )
        )
        smartPlaylistDao.upsertPlaylist(
            SmartPlaylistEntity(
                name = "New Episodes",
                sortOrder = 1,
                ruleMode = PlaylistRuleMode.FILTER_RULES,
                rulesJson = rules(SmartPlaylistRule(RuleField.PLAY_STATE, RuleOperator.IS, "NEW")),
                episodeSortOrder = EpisodeSortOrder.PUB_DATE_DESC
            )
        )
        smartPlaylistDao.upsertPlaylist(
            SmartPlaylistEntity(
                name = "In Progress",
                sortOrder = 2,
                ruleMode = PlaylistRuleMode.FILTER_RULES,
                rulesJson = rules(SmartPlaylistRule(RuleField.PLAY_STATE, RuleOperator.IS, "IN_PROGRESS")),
                episodeSortOrder = EpisodeSortOrder.PUB_DATE_DESC
            )
        )
        smartPlaylistDao.upsertPlaylist(
            SmartPlaylistEntity(
                name = "Downloaded",
                sortOrder = 3,
                ruleMode = PlaylistRuleMode.FILTER_RULES,
                rulesJson = rules(SmartPlaylistRule(RuleField.IS_DOWNLOADED, RuleOperator.IS, "true")),
                episodeSortOrder = EpisodeSortOrder.DOWNLOAD_DATE_DESC
            )
        )
        smartPlaylistDao.upsertPlaylist(
            SmartPlaylistEntity(
                name = "Starred",
                sortOrder = 4,
                ruleMode = PlaylistRuleMode.FILTER_RULES,
                rulesJson = rules(SmartPlaylistRule(RuleField.IS_STARRED, RuleOperator.IS, "true")),
                episodeSortOrder = EpisodeSortOrder.PUB_DATE_DESC
            )
        )
    }
}
