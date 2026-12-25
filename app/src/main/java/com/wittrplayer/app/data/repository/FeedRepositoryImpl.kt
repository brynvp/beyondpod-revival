package com.wittrplayer.app.data.repository

import kotlinx.coroutines.flow.first
import com.wittrplayer.app.service.logErrors
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.di.settingsStore
import com.wittrplayer.app.data.parser.HtmlText
import com.wittrplayer.app.data.parser.LinkedText
import com.wittrplayer.app.data.network.FeedUrl
import com.wittrplayer.app.data.network.NetworkPolicy
import com.wittrplayer.app.data.network.SubscribeLink
import com.wittrplayer.app.data.local.entity.ImportItemEntity
import com.wittrplayer.app.data.local.entity.ImportOutcome
import com.wittrplayer.app.data.network.FeedFetcher
import com.wittrplayer.app.data.network.FeedMark
import com.wittrplayer.app.data.network.FeedMovedElsewhereException
import com.wittrplayer.app.data.network.PrivateFeed
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.room.withTransaction
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import com.wittrplayer.app.data.local.DuplicateMerger
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.dao.CategoryDao
import com.wittrplayer.app.data.local.dao.EpisodeDao
import com.wittrplayer.app.data.local.dao.FeedDao
import com.wittrplayer.app.data.local.dao.ManualPlaylistDao
import com.wittrplayer.app.data.local.dao.SmartPlaylistDao
import com.wittrplayer.app.service.NewEpisodes
import com.wittrplayer.app.service.PlaybackService
import com.wittrplayer.app.service.AppLog
import com.wittrplayer.app.service.PlaybackStateHolder
import com.wittrplayer.app.data.local.entity.BlockSource
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedCategoryCrossRef
import com.wittrplayer.app.data.local.entity.CategoryEntity
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.FeedRssUpdate
import com.wittrplayer.app.data.local.entity.EpisodeSortOrder
import com.wittrplayer.app.data.local.entity.FormerAddressEntity
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.local.entity.PlaylistRuleMode
import com.wittrplayer.app.data.local.entity.RuleField
import com.wittrplayer.app.data.local.entity.SmartPlaylistBlock
import com.wittrplayer.app.data.local.entity.SmartPlaylistRule
import com.wittrplayer.app.data.parser.FeedParser
import com.wittrplayer.app.data.parser.Opml
import com.wittrplayer.app.data.parser.OpmlEntry
import com.wittrplayer.app.data.parser.OpmlFile
import java.time.ZoneOffset
import java.time.ZonedDateTime
import com.wittrplayer.app.data.parser.ParsedEpisode
import com.wittrplayer.app.data.parser.ParsedFeed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

private const val TAG = "WP.Feed"

/**
 * Per-feed mutex map. Keyed by feed ID — ensures only one refresh (WorkManager worker,
 * ViewModel, or any other caller) processes a given feed at a time. Using ConcurrentHashMap
 * so concurrent getOrPut calls from different coroutines are safe.
 *
 * Stored at class level (not companion) because FeedRepositoryImpl is a @Singleton — one
 * instance for the process lifetime, so the map is effectively process-scoped.
 */
private val feedRefreshLocks = ConcurrentHashMap<Long, Mutex>()

class FeedRepositoryImpl @Inject constructor(
    private val database: WittrPlayerDatabase,
    private val feedDao: FeedDao,
    private val episodeDao: EpisodeDao,
    private val episodeRepository: EpisodeRepository,
    private val categoryDao: CategoryDao,
    private val okHttpClient: OkHttpClient,
    private val feedParser: FeedParser,
    private val smartPlaylistDao: SmartPlaylistDao,
    private val manualPlaylistDao: ManualPlaylistDao,
    private val gson: Gson,
    private val runner: DownloadRunner,
    private val folders: FolderFeeds,
    @ApplicationContext private val context: Context
) : FeedRepository {

    internal val fetcher = FeedFetcher(okHttpClient, feedParser)

    override fun getAllFeeds(): Flow<List<FeedEntity>> = feedDao.getAllFeeds()

    override suspend fun getFeedById(id: Long): FeedEntity? = feedDao.getFeedById(id)
    override fun getFeedByIdFlow(id: Long): Flow<FeedEntity?> = feedDao.getFeedByIdFlow(id)

    override suspend fun previewFeed(url: String): Result<FeedPreview> = runCatching {
        // Check the original URL first (fast path — no network required).
        feedDao.getFeedByUrl(url)?.let { return@runCatching FeedPreview(it, emptyList()) }

        val (parsed, address, foundAt) = fetcher.fetch(url)

        // The user may follow this feed under the address it has moved to
        setOf(address, foundAt).forEach { known ->
            feedDao.getFeedByUrl(known)?.let { return@runCatching FeedPreview(it, emptyList()) }
        }

        val feed = FeedEntity(
            url          = address,
            title        = parsed.title.ifEmpty { FeedUrl.host(url) },
            description  = parsed.description,
            imageUrl     = parsed.imageUrl,
            author       = parsed.author,
            website      = parsed.website,
            language     = parsed.language,
            lastUpdated  = System.currentTimeMillis(),
            problem      = FeedHealth.afterSuccess(parsed.episodes)
        )
        FeedPreview(feed, parsed.episodes)
    }.onFailure { if (it is CancellationException) throw it }

    override suspend fun subscribe(preview: FeedPreview): Result<FeedEntity> = runCatching {
        // The user has confirmed, so leaving the screen no longer stops this.
        withContext(Dispatchers.IO + NonCancellable) {
            val episodes = preview.episodes.map { it.toEntity(feedId = 0) }
            database.withTransaction {
                feedDao.getFeedByUrl(preview.feed.url) ?: run {
                    val id = feedDao.upsertFeed(preview.feed.copy(id = 0))
                    episodeRepository.upsertFromRss(id, episodes.map { it.copy(feedId = id) })
                    preview.feed.copy(id = id)
                }
            }
        }
    }.onFailure { if (it is CancellationException) throw it }

    override suspend fun subscribeToFeed(url: String): Result<FeedEntity> =
        previewFeed(url).fold(onSuccess = { subscribe(it) }, onFailure = { Result.failure(it) })

    override suspend fun updateFeedProperties(feed: FeedEntity): Result<Unit> = runCatching {
        database.withTransaction {
            feedDao.getFeedByUrl(feed.url)?.takeIf { it.id != feed.id }?.let { throw DuplicateFeedException(it.title) }
            val stored = feedDao.getFeedById(feed.id)
            val before = stored?.takeIf { FeedUrl.key(it.url) != FeedUrl.key(feed.url) }
            val isElsewhere = before != null
            // Only what the user can change here, on the row as it is now. The copy of the screen can be a moment old, and
            // would undo what an update of the feed stored meanwhile: its result, a problem, a cover, the last played part.
            val changed = stored?.copy(
                url = feed.url,
                downloadStrategy = feed.downloadStrategy, downloadCount = feed.downloadCount, maxEpisodesToKeep = feed.maxEpisodesToKeep,
                maxTrackAgeDays = feed.maxTrackAgeDays, autoDeletePlayed = feed.autoDeletePlayed, downloadOnlyOnWifi = feed.downloadOnlyOnWifi,
                allowCleanupForManual = feed.allowCleanupForManual, autoAddToMyEpisodes = feed.autoAddToMyEpisodes, nextEpisode = feed.nextEpisode,
                playbackSpeed = feed.playbackSpeed, playbackVolumeBoost = feed.playbackVolumeBoost,
                skipIntroSeconds = feed.skipIntroSeconds, skipOutroSeconds = feed.skipOutroSeconds
            ) ?: feed
            // What was wrong with the old address says nothing about the new one
            feedDao.upsertFeed(
                if (!isElsewhere) changed
                else changed.copy(problem = null, failingSince = null, problemCheckedAt = null, lastUpdateError = null, lastUpdateFailed = false)
            )
            // An old podcast list still has the address that did not work. Any other change can be the correction of a mistake.
            if (before?.problem != null) feedDao.addFormerAddress(FormerAddressEntity(FeedUrl.key(before.url), feed.id))
        }
    }.onFailure { if (it is CancellationException) throw it }

    override suspend fun countProtectedEpisodes(id: Long): Int = episodeDao.countProtected(id)

    override suspend fun setUpdatesStopped(id: Long, isStopped: Boolean) = feedDao.setAutoUpdate(id, if (isStopped) false else null)

    override suspend fun setEpisodeSortOrder(feedId: Long, order: EpisodeSortOrder) = feedDao.setEpisodeSortOrder(feedId, order)

    override suspend fun countBooks(id: Long): Int = feedDao.getBooksIn(id).size

    override suspend fun recordStarted(feedId: Long, episodeId: Long) = feedDao.recordStarted(feedId, episodeId, System.currentTimeMillis())

    override suspend fun setPlaybackSpeed(feedId: Long, speed: Float?) = feedDao.setPlaybackSpeed(feedId, speed)

    override suspend fun deleteFeed(id: Long, deleteDownloads: Boolean, includingProtected: Boolean) = withContext(Dispatchers.IO) {
        val feed = feedDao.getFeedById(id) ?: return@withContext
        val protected = episodeDao.countProtected(id)
        if (protected > 0 && !includingProtected) throw ProtectedEpisodesException(protected)
        // The books of a folder entry go with it. All of them are the user's own files, so there are no downloads and nothing to delete.
        val books = if (feed.isBookFolder) feedDao.getBooksIn(id) else emptyList()

        // The user keeps the downloads: mark them first, so that folder cleanup never deletes them. When that fails, the
        // feed stays.
        if (!deleteDownloads && !feed.isVirtualFeed) {
            PodcastFolders.keep(episodeDao.getEpisodesForFeedList(id).mapNotNull { ep -> ep.localFilePath?.let { java.io.File(it) } })
        }

        // G12: stop playback if the currently-playing episode belongs to this feed.
        // Must run BEFORE feedDao.deleteFeed() so the episode row still exists for the feedId check.
        val playingId = PlaybackStateHolder.currentlyPlayingEpisodeId
        if (playingId > 0) {
            val playingEp = episodeDao.getEpisodeById(playingId)
            if (playingEp?.feedId == id || books.any { it.id == playingEp?.feedId }) {
                context.startService(PlaybackService.intent(context, PlaybackService.ACTION_STOP_PLAYBACK))
            }
        }

        // Pre-fetch all episodes for this feed before the CASCADE wipes the rows.
        // Used for both My Episodes cleanup and local file deletion below.
        val feedEpisodes = episodeDao.getEpisodesForFeedList(id)

        // Clean up manual playlist (My Episodes) cross-refs for this feed's episodes.
        // ManualPlaylistEpisodeCrossRef has no FK on episodeId (intentional — other tables
        // like QueueSnapshotItemEntity also omit the FK for resilience). Without this call,
        // unsubscribing leaves orphaned rows in manual_playlist_episodes pointing at
        // episode IDs that no longer exist, corrupting My Episodes order and item count.
        val episodeIds = feedEpisodes.map { it.id } + books.flatMap { episodeDao.getEpisodeIds(it.id) }
        if (episodeIds.isNotEmpty()) {
            manualPlaylistDao.removeEpisodes(episodeIds)
        }

        // Delete local files on-disk. A folder feed only lists the user's own files.
        if (deleteDownloads && !feed.isVirtualFeed) {
            feedEpisodes.forEach { ep ->
                ep.localFilePath?.let { java.io.File(it).delete() }
            }
        }

        database.withTransaction {
            books.forEach { feedDao.deleteFeed(it) }
            folders.rememberRemoval(feed)
            feedDao.deleteFeed(feed)
        }
        runner.forget(feedEpisodes.map { it.id })   // stops what is under way, now that nobody waits for it
        (books + feed).forEach { prunePlaylistBlocksForFeed(it.id) }
        if (feed.isVirtualFeed) logErrors(TAG, "Giving back the access to a folder") { giveBackFolderAccess(books + feed) }
    }

    /**
     * The app keeps the right to read a folder for as long as something in the list comes from it. Android allows only so
     * many of these, and drops the oldest without a word when there are too many.
     */
    private suspend fun giveBackFolderAccess(removed: List<FeedEntity>) {
        fun trees(feeds: List<FeedEntity>) = feeds.filter { it.isVirtualFeed }
            .flatMap { listOfNotNull(it.folderRoot, it.virtualFeedFolderPath) }.map(FolderReader::treeOf).toSet()
        val inUse = trees(feedDao.getAllFeedsList()) + listOfNotNull(context.settingsStore.data.first()[AppSettings.AUTO_BACKUP_FOLDER])
        (trees(removed) - inUse).forEach { tree ->
            runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(tree), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }

    /**
     * Remove any playlist rules or blocks that reference [feedId] after feed deletion.
     *
     * - SEQUENTIAL_BLOCKS: removes [SmartPlaylistBlock] entries where source=FEED and sourceId=feedId.
     * - FILTER_RULES (G14): removes [SmartPlaylistRule] conditions where field=FEED_ID and
     *   value=feedId.toString(). If removing the condition leaves a playlist with zero rules,
     *   the playlist is cleared to an empty rule set (playlist itself is preserved so the user
     *   can see it and reconfigure — deleting silently would be surprising).
     *
     * Called after deleting a feed so playlists don't reference a ghost feed.
     */
    private suspend fun prunePlaylistBlocksForFeed(feedId: Long) {
        smartPlaylistDao.getAllPlaylistsList().forEach { playlist ->
            when (playlist.ruleMode) {
                PlaylistRuleMode.SEQUENTIAL_BLOCKS -> {
                    val blocks = runCatching {
                        gson.fromJson(playlist.rulesJson, Array<SmartPlaylistBlock?>::class.java).filterNotNull()
                    }.getOrElse { return@forEach }
                    val pruned = blocks.filter { it.source != BlockSource.FEED || it.sourceId != feedId }
                    if (pruned.size != blocks.size) {
                        smartPlaylistDao.upsertPlaylist(playlist.copy(rulesJson = gson.toJson(pruned)))
                    }
                }
                PlaylistRuleMode.FILTER_RULES -> {
                    // G14: Remove FEED_ID filter conditions referencing the deleted feed.
                    val rules = runCatching {
                        gson.fromJson(playlist.rulesJson, Array<SmartPlaylistRule?>::class.java).filterNotNull()
                    }.getOrElse { return@forEach }
                    val pruned = rules.filter { rule ->
                        !(rule.field == RuleField.FEED_ID && rule.value == feedId.toString())
                    }
                    if (pruned.size != rules.size) {
                        // Write pruned rules back. An empty rule set means "match everything" —
                        // better than silently deleting the playlist the user may have customised.
                        smartPlaylistDao.upsertPlaylist(playlist.copy(rulesJson = gson.toJson(pruned)))
                    }
                }
            }
        }
    }

    /**
     * Re-fetch the RSS, update feed metadata, upsert episodes (multi-key dedup), archive removed.
     * Steps 1–4 of FeedUpdateWorker pipeline (CLAUDE.md rule #8).
     *
     * When the feed has moved for good, the new address is stored ([FeedFetcher]).
     */
    override suspend fun refreshFeed(id: Long, isByHand: Boolean): Result<NewEpisodes?> {
        // Per-feed mutex: only one refresh runs at a time for a given feed.
        // Guards against concurrent execution from WorkManager periodic job + manual pull-to-refresh.
        // Without this, two concurrent refreshes of the same feed cause archiveRemovedEpisodes
        // to mark valid episodes as archived and upsertFromRss to create duplicate rows.
        val lock = feedRefreshLocks.getOrPut(id) { Mutex() }
        return lock.withLock { refreshFeedLocked(id, isByHand) }
    }

    private suspend fun refreshFeedLocked(id: Long, isByHand: Boolean): Result<NewEpisodes?> {
        val feed = feedDao.getFeedById(id) ?: return Result.success(null)
        return runCatching {
            val now = System.currentTimeMillis()
            val fetched = fetcher.fetchIfChanged(feed.url, FeedFetchPolicy.markToSend(feed, isByHand, now))
            if (fetched == null) {   // the server says that nothing has changed
                feedDao.markUnchanged(feed.id, feed.url, now)
                return@runCatching null
            }
            // A host can send every dead show on to one feed with advertisements. That must not replace the podcast.
            if (fetched.isRedirected && feed.lastUpdated != 0L && !isSameAsStored(feed, fetched.parsed)) throw FeedMovedElsewhereException()
            store(feed, fetched.parsed, fetched.address, mark = fetched.mark)
        }.onFailure { if (it is CancellationException) throw it }
    }

    /** The check that `itunes:new-feed-url` gets, against what is stored: the title or one episode in common. */
    private suspend fun isSameAsStored(feed: FeedEntity, parsed: ParsedFeed): Boolean {
        val ids = episodeDao.getEpisodeIdentities(feed.id).flatMapTo(mutableSetOf()) { listOf(it.guid, it.url) }
        return FeedFetcher.isSamePodcast(feed.title, ids, parsed)
    }

    override suspend fun replaceAddress(id: Long, newUrl: String): Result<Long> = withContext(Dispatchers.IO) {
        feedRefreshLocks.getOrPut(id) { Mutex() }.withLock {
            runCatching {
                val feed = checkNotNull(feedDao.getFeedById(id)) { "Feed $id is gone" }
                check(!feed.isVirtualFeed && !PrivateFeed.isPrivate(feed.url)) { "Feed $id is private" }
                val (parsed, address) = fetcher.fetch(newUrl)
                store(feed, parsed, address, isUsersChoice = true)
                checkNotNull(feedDao.getFeedByUrl(address)) { "Feed $id was changed in the meantime" }.id
            }.onFailure { if (it is CancellationException) throw it }
        }
    }

    /** @param isUsersChoice the user picked [address]. Otherwise it is where the publisher has moved the podcast to. */
    private suspend fun store(
        feed: FeedEntity, parsed: ParsedFeed, address: String, isUsersChoice: Boolean = false, mark: FeedMark? = null
    ): NewEpisodes? {
        val episodes = parsed.episodes.map { it.toEntity(feed.id) }
        val other = feedDao.getFeedByUrl(address)?.takeIf { it.id != feed.id }
            ?: return database.withTransaction { storeRefresh(feed, parsed, episodes, address, mark) }
        if (!isUsersChoice && feed.lastUpdated == 0L && database.withTransaction { dropImported(feed, other.id) }) return null

        // The two become one. A download that both have goes on once.
        val ids = listOf(feed.id, other.id)
        suspend fun downloading() = ids.flatMap { episodeDao.getDownloadingEpisodesForFeed(it) }.map { it.id }.toSet()
        return withContext(NonCancellable) {
            val before = downloading()
            val news = database.withTransaction { storeRefresh(feed, parsed, episodes, address) }
            runner.forget(before - downloading())
            news
        }
    }

    /**
     * An imported podcast that has not loaded yet leads to podcast [knownId], which was in the list before the import. So it was
     * never new: it goes, and nothing changes about the other one. Only when that one has no category, it gets the one of the file.
     *
     * @return false when this is not the case, and the two have to be merged
     */
    private suspend fun dropImported(feed: FeedEntity, knownId: Long): Boolean {
        val imported = feedDao.getFeedById(feed.id)?.takeIf { it.url == feed.url } ?: return false
        if (!database.importDao().wasThereBefore(feed.id, knownId)) return false
        val links = feedDao.getCategoriesForFeed(feed.id)
        val isPlaced = links.isNotEmpty() && feedDao.getCategoriesForFeed(knownId).isEmpty()
        if (isPlaced) {
            links.forEach { feedDao.insertFeedCategoryRef(it.copy(feedId = knownId)) }
            feedDao.updatePrimaryCategory(knownId, imported.primaryCategoryId)
            feedDao.updateSecondaryCategory(knownId, imported.secondaryCategoryId)
            feedDao.setPlace(knownId, imported.sortOrder)
        }
        database.importDao().markKnown(from = feed.id, to = knownId)
        if (isPlaced) database.importDao().markPlaced(knownId)
        feedDao.deleteFeed(imported)
        feedDao.addFormerAddress(FormerAddressEntity(FeedUrl.key(feed.url), knownId))
        AppLog.i(TAG, "Imported podcast '${feed.title}' is feed $knownId, which was in the list already")
        return true
    }

    /** Stores the new address of a feed. When another feed has it already, the two are merged ([DuplicateMerger]). */
    private suspend fun move(feed: FeedEntity, parsed: ParsedFeed, address: String) {
        val hasMoved = FeedUrl.key(feed.url) != FeedUrl.key(address)
        suspend fun remember(id: Long) { if (hasMoved) feedDao.addFormerAddress(FormerAddressEntity(FeedUrl.key(feed.url), id)) }
        val other = feedDao.getFeedByUrl(address)?.takeIf { it.id != feed.id }
        if (other == null) {
            feedDao.replaceFeedUrl(feed.id, oldUrl = feed.url, newUrl = address)
            if (hasMoved) database.importDao().markMoved(feed.id)
            remember(feed.id)
            return
        }
        val kept = DuplicateMerger(database.openHelper.writableDatabase)
            .mergeTwo(feed.id, other.id, PlaybackStateHolder.currentlyPlayingEpisodeId)
        if (kept == feed.id) feedDao.replaceFeedUrl(kept, oldUrl = feed.url, newUrl = address)
        database.importDao().markMerged(from = if (kept == feed.id) other.id else feed.id, to = kept)
        remember(kept)
        // The address works, so trouble that the feed that stays had with it is over
        feedDao.getFeedById(kept)?.let { feedDao.updateFromRss(FeedRssUpdate.from(it, parsed, System.currentTimeMillis())) }
        AppLog.i(TAG, "Feed ${feed.id} has moved to the address of feed ${other.id}, now both are feed $kept")
    }

    /** Stores what was fetched for [feed]. Returns the new episodes, or null when there are none to report. */
    private suspend fun storeRefresh(
        feed: FeedEntity, parsed: ParsedFeed, episodes: List<EpisodeEntity>, address: String, mark: FeedMark? = null
    ): NewEpisodes? {
        val id = feed.id
        // Fetching takes a while. The user can have unsubscribed or entered another address by now, or restored a
        // backup in which this ID is another feed. Then this is the wrong feed to store it in.
        if (feedDao.getFeedById(id)?.url != feed.url) return null

        // The rest of [feed] can be out of date too. Only write RSS columns: the user may have chosen a category or
        // changed a setting in the meantime.
        val now = System.currentTimeMillis()
        feedDao.updateFromRss(FeedRssUpdate.from(feed, parsed, now))
        // Stored with the episodes, or not at all: a mark without its episodes would hide them until the feed changes again
        feedDao.setFetchMark(id, feed.url, mark?.etag, mark?.lastModified, now)

        val knownIds = episodeDao.getEpisodeIds(id).toSet()
        val upsertedIds = episodeRepository.upsertFromRss(id, episodes)
        if (upsertedIds.isNotEmpty()) {
            episodeDao.archiveRemovedEpisodes(id, upsertedIds)
        }

        // G3: limit database growth by dropping the show notes of played episodes that left the RSS more
        // than 180 days after publication. The rows stay, because they hold the play history.
        val cutoff = System.currentTimeMillis() - (180L * 86_400_000L)
        episodeDao.purgeOldEpisodeDetails(id, cutoff)

        val newIds = upsertedIds.toSet() - knownIds
        val news = if (newIds.isEmpty() || feed.lastUpdated == 0L) null
        else NewEpisodes(feed.title, newIds.size, newIds.singleOrNull()?.let { episodeDao.getEpisodeById(it) }?.title)
        // Last: until here this feed and its episodes keep their numbers
        if (address != feed.url) move(feed, parsed, address)
        return news
    }

    override suspend fun moveFeedToCategory(feedId: Long, categoryId: Long?, isPrimary: Boolean) = database.withTransaction {
        feedDao.deleteFeedCategoryRefByType(feedId, isPrimary)
        if (categoryId != null) {
            feedDao.insertFeedCategoryRef(FeedCategoryCrossRef(feedId, categoryId, isPrimary))
        }
        if (isPrimary) feedDao.updatePrimaryCategory(feedId, categoryId)
        else           feedDao.updateSecondaryCategory(feedId, categoryId)
    }

    /** Adds the podcasts and categories of a list, see [Opml]. */
    override suspend fun importFromOpml(opmlContent: String): Result<OpmlResult> = withContext(Dispatchers.IO) {
        runCatching {
            val file = Opml.read(opmlContent)
            database.withTransaction { storeList(file) }
        }.onFailure { if (it is CancellationException) throw it }
    }

    /**
     * New categories and podcasts go after the ones that are there already, in the order of the file. Nothing is fetched here, so
     * it does not matter which podcast loads first. Nothing changes about a podcast that is in the list already, except that one
     * without a category gets the one of the file. An address that nobody knows yet can still lead to such a podcast: [dropImported].
     */
    private suspend fun storeList(file: OpmlFile): OpmlResult {
        if (file.podcasts.isEmpty()) return OpmlResult(0, 0)
        val addresses = file.podcasts.map { entry -> runCatching { SubscribeLink.toWebAddress(entry.address) }.getOrDefault("").takeIf(NetworkPolicy::isHttpUrl) }
        val keys = addresses.map { address -> address?.let(FeedUrl::key) }
        val known = keys.filterNotNull().distinct().associateWith { feedDao.getFeedByUrlKey(it) ?: feedDao.getFeedByFormerKey(it) }

        // A podcast can be in more than one group. The first one is where the lists show it, unless this app wrote it otherwise.
        val podcasts = keys.indices.filter { keys[it] != null }.groupBy { known[keys[it]]?.id?.toString() ?: keys[it]!! }.values.map { entries ->
            val main = entries.filterNot { file.podcasts[it].isSecondary }
            Imported(
                entries, known[keys[entries.first()]],
                shownAt = main.firstOrNull { file.podcasts[it].category != null } ?: main.firstOrNull() ?: entries.first()
            )
        }.sortedBy { it.shownAt }
        val toPlace = podcasts.filter { podcast ->
            podcast.entries.any { file.podcasts[it].category != null } && (podcast.known == null || feedDao.getCategoriesForFeed(podcast.known.id).isEmpty())
        }

        // Only what is used. A category that the user has renamed or removed must not come back empty with the same file.
        val categoryIds = mutableMapOf<String, Long>()
        categoryDao.getAllCategoriesList().forEach { categoryIds.putIfAbsent(Opml.nameKey(it.name), it.id) }
        val used = toPlace.flatMap { it.entries }.mapNotNull { file.podcasts[it].category }.mapTo(mutableSetOf(), Opml::nameKey)
        val filled = file.podcasts.mapNotNull { it.category }.mapTo(mutableSetOf(), Opml::nameKey)
        val hasNew = podcasts.any { it.known == null }
        for (name in file.categories) {
            val key = Opml.nameKey(name)
            if (key !in categoryIds && (key in used || hasNew && key !in filled)) categoryIds[key] = categoryDao.addAtEnd(CategoryEntity(name = name))
        }

        val feedIds = mutableMapOf<Int, Long>()
        for (podcast in podcasts) {
            val entries = podcast.entries
            val address = addresses[entries.first()]!!
            val id = podcast.known?.id ?: feedDao.upsertFeed(
                FeedEntity(url = address, title = entries.map { file.podcasts[it].name }.firstOrNull { it.isNotEmpty() } ?: FeedUrl.host(address))
            )
            entries.forEach { feedIds[it] = id }
            if (podcast !in toPlace) continue
            fun category(entry: Int) = file.podcasts[entry].category?.let { categoryIds.getValue(Opml.nameKey(it)) }
            val primary = category(podcast.shownAt)
            val others = entries.mapNotNull(::category).distinct() - listOfNotNull(primary).toSet()
            if (podcast.known != null) feedDao.setPlace(id, feedDao.nextPlace())   // new in this category, so it takes its place there
            feedDao.updatePrimaryCategory(id, primary)
            feedDao.updateSecondaryCategory(id, others.firstOrNull())
            if (primary != null) feedDao.insertFeedCategoryRef(FeedCategoryCrossRef(id, primary, isPrimary = true))
            // A podcast has two categories. The links to more than that stay, so playlists of those include it.
            others.forEach { feedDao.insertFeedCategoryRef(FeedCategoryCrossRef(id, it, isPrimary = false)) }
        }

        val outcomes = podcasts.flatMap { podcast ->
            podcast.entries.mapIndexed { n, entry ->
                entry to when {
                    podcast.known == null            -> if (n == 0) ImportOutcome.NEW else ImportOutcome.MERGED
                    n == 0 && podcast in toPlace     -> ImportOutcome.PLACED
                    else                             -> ImportOutcome.KNOWN
                }
            }
        }.toMap()
        val items = file.podcasts.mapIndexed { index, entry ->
            ImportItemEntity(
                title = entry.name.ifEmpty { FeedUrl.host(addresses[index].orEmpty()) },
                feedId = feedIds[index] ?: 0,
                outcome = outcomes[index] ?: ImportOutcome.NO_ADDRESS   // nothing, or a folder on another phone
            )
        }
        database.importDao().clear()
        database.importDao().insert(items)
        return OpmlResult(items.size, items.count { it.outcome == ImportOutcome.NEW })
    }

    /**
     * One podcast in a list.
     *
     * @param entries where it is in the file
     * @param known the podcast, when it was in the list already
     * @param shownAt the entry that says where the lists show it
     */
    private class Imported(val entries: List<Int>, val known: FeedEntity?, val shownAt: Int)

    /** Everything in the order of the lists. A folder on this phone means nothing to another app or phone, so it is left out. */
    override suspend fun exportToOpml(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val (categories, feeds, links) = database.withTransaction {
                Triple(categoryDao.getAllCategoriesList(), feedDao.getAllFeedsList().filterNot { it.isVirtualFeed }, feedDao.getCategoryRefsList())
            }
            val categoryIds = categories.map { it.id }.toSet()
            val others = links.groupBy({ it.categoryId }, { it.feedId }).mapValues { it.value.toSet() }
            fun primary(feed: FeedEntity) = feed.primaryCategoryId?.takeIf { it in categoryIds }
            fun entry(feed: FeedEntity, isSecondary: Boolean) = OpmlEntry(feed.title, feed.url, feed.website, isSecondary)
            val groups = categories.map { category ->
                category.name to feeds.mapNotNull { feed ->
                    when {
                        primary(feed) == category.id             -> entry(feed, isSecondary = false)
                        feed.id in others[category.id].orEmpty() -> entry(feed, isSecondary = true)
                        else                                     -> null
                    }
                }
            }
            val rest = feeds.filter { primary(it) == null }.map { entry(it, isSecondary = false) }
            Opml.write(groups + (null to rest), ZonedDateTime.now(ZoneOffset.UTC))
        }.onFailure { if (it is CancellationException) throw it }
    }

    // ── Virtual folder feeds ──────────────────────────────────────────────────

    override suspend fun scanFolderFeed(feedId: Long, readTagsAgain: Boolean): Result<FolderScan> =
        runCatching { folders.scan(feedId, readTagsAgain).also { feedDao.markScanned(feedId, System.currentTimeMillis()) } }
            .onFailure { if (it is CancellationException) throw it }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun ParsedEpisode.toEntity(feedId: Long) = toEntity(feedId, HtmlText.linked(description))

    private fun ParsedEpisode.toEntity(feedId: Long, notes: LinkedText) = EpisodeEntity(
        feedId        = feedId,
        guid          = guid.ifBlank { url },
        title         = title,
        description   = notes.text,   // once here, so that every list and search has clean text
        descriptionLinks = notes.encodedLinks,
        pubDate       = pubDate,
        url           = url,
        mimeType      = mimeType,
        fileSizeBytes = fileSizeBytes,
        duration      = duration,
        imageUrl      = imageUrl,
        author        = author,
        chapterUrl    = chapterUrl,
        transcriptUrl = transcriptUrl,
        link          = link.ifEmpty { null },
        playState     = PlayState.NEW
    )
}
