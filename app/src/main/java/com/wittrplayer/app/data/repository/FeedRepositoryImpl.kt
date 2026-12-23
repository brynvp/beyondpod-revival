package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.network.USER_AGENT
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.Html
import androidx.room.withTransaction
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.dao.CategoryDao
import com.wittrplayer.app.data.local.dao.EpisodeDao
import com.wittrplayer.app.data.local.dao.FeedDao
import com.wittrplayer.app.data.local.dao.ManualPlaylistDao
import com.wittrplayer.app.data.local.dao.SmartPlaylistDao
import com.wittrplayer.app.service.NewEpisodes
import com.wittrplayer.app.service.PlaybackService
import com.wittrplayer.app.service.PlaybackStateHolder
import com.wittrplayer.app.data.local.entity.BlockSource
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedCategoryCrossRef
import com.wittrplayer.app.data.local.entity.CategoryEntity
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.FeedRssUpdate
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.local.entity.PlaylistRuleMode
import com.wittrplayer.app.data.local.entity.RuleField
import com.wittrplayer.app.data.local.entity.SmartPlaylistBlock
import com.wittrplayer.app.data.local.entity.SmartPlaylistRule
import com.wittrplayer.app.data.parser.FeedParser
import com.wittrplayer.app.data.parser.ParsedEpisode
import com.wittrplayer.app.data.parser.ParsedFeed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap
import okhttp3.Request
import javax.inject.Inject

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
    private val downloadManager: DownloadManager,
    private val finishedDownloads: FinishedDownloads,
    private val folderReader: FolderReader,
    @ApplicationContext private val context: Context
) : FeedRepository {

    override fun getAllFeeds(): Flow<List<FeedEntity>> = feedDao.getAllFeeds()

    override suspend fun getFeedById(id: Long): FeedEntity? = feedDao.getFeedById(id)
    override fun getFeedByIdFlow(id: Long): Flow<FeedEntity?> = feedDao.getFeedByIdFlow(id)

    override suspend fun previewFeed(url: String): Result<FeedPreview> = runCatching {
        // Check the original URL first (fast path — no network required).
        feedDao.getFeedByUrl(url)?.let { return@runCatching FeedPreview(it, emptyList()) }

        // G4: Reject HTML pages before doing a full RSS parse.
        // HEAD is cheap — no body download. If the server doesn't support HEAD (returns 4xx/5xx),
        // we skip the content-type check and let fetchAndParse fail naturally with a parse error.
        validateFeedContentType(url).getOrElse { e -> throw e }

        val (parsed, finalUrl) = fetchAndParse(url).getOrThrow()

        // Check the redirect-resolved URL. Podcast feeds commonly redirect from a tracking
        // domain (podtrac, feedburner, etc.) to the canonical host. After the first refresh,
        // the stored URL is updated to finalUrl. Re-subscribing with the original URL would
        // not match the stored finalUrl → duplicate feed row. Checking here prevents that.
        if (finalUrl != url) {
            feedDao.getFeedByUrl(finalUrl)?.let { return@runCatching FeedPreview(it, emptyList()) }
        }

        // Use finalUrl (not the original) so future re-subscribes via the original URL
        // are caught by the finalUrl check above — no duplicate feed created.
        val feed = FeedEntity(
            url          = finalUrl,
            title        = parsed.title.ifEmpty { url },
            description  = parsed.description,
            imageUrl     = parsed.imageUrl,
            author       = parsed.author,
            website      = parsed.website,
            language     = parsed.language,
            lastUpdated  = System.currentTimeMillis()
        )
        FeedPreview(feed, parsed.episodes)
    }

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
    }

    override suspend fun subscribeToFeed(url: String): Result<FeedEntity> =
        previewFeed(url).fold(onSuccess = { subscribe(it) }, onFailure = { Result.failure(it) })

    override suspend fun updateFeedProperties(feed: FeedEntity): Result<Unit> = runCatching {
        database.withTransaction {
            feedDao.getFeedByUrl(feed.url)?.takeIf { it.id != feed.id }?.let { throw DuplicateFeedException(it.title) }
            feedDao.upsertFeed(feed)
        }
    }

    override suspend fun setPlaybackSpeed(feedId: Long, speed: Float?) = feedDao.setPlaybackSpeed(feedId, speed)

    override suspend fun clearStaleUpdateFailedFlags() {
        feedDao.clearAllUpdateFailedFlags()
    }

    override suspend fun deleteFeed(id: Long, deleteDownloads: Boolean) = withContext(Dispatchers.IO) {
        val feed = feedDao.getFeedById(id) ?: return@withContext

        // The user keeps the downloads: mark them first, so that folder cleanup never deletes them. When that fails, the
        // feed stays. Finished downloads are recorded before, so only [deleteDownloads] decides about their files.
        finishedDownloads.recordAll(id)
        if (!deleteDownloads && !feed.isVirtualFeed) {
            PodcastFolders.keep(episodeDao.getEpisodesForFeedList(id).mapNotNull { ep -> ep.localFilePath?.let { java.io.File(it) } })
        }

        // G12: stop playback if the currently-playing episode belongs to this feed.
        // Must run BEFORE feedDao.deleteFeed() so the episode row still exists for the feedId check.
        val playingId = PlaybackStateHolder.currentlyPlayingEpisodeId
        if (playingId > 0) {
            val playingEp = episodeDao.getEpisodeById(playingId)
            if (playingEp?.feedId == id) {
                context.startService(PlaybackService.intent(context, PlaybackService.ACTION_STOP_PLAYBACK))
            }
        }

        // G11: cancel any in-flight DownloadManager jobs for this feed's episodes.
        // Must run BEFORE feedDao.deleteFeed() — the CASCADE delete will wipe episode rows,
        // losing their downloadId values and making cancellation impossible afterward.
        val inFlight = episodeDao.getDownloadingEpisodesForFeed(id)
        if (inFlight.isNotEmpty()) {
            val dmIds = inFlight.mapNotNull { it.downloadId }.toLongArray()
            if (dmIds.isNotEmpty()) downloadManager.remove(*dmIds)
        }

        // Pre-fetch all episodes for this feed before the CASCADE wipes the rows.
        // Used for both My Episodes cleanup and local file deletion below.
        val feedEpisodes = episodeDao.getEpisodesForFeedList(id)

        // Clean up manual playlist (My Episodes) cross-refs for this feed's episodes.
        // ManualPlaylistEpisodeCrossRef has no FK on episodeId (intentional — other tables
        // like QueueSnapshotItemEntity also omit the FK for resilience). Without this call,
        // unsubscribing leaves orphaned rows in manual_playlist_episodes pointing at
        // episode IDs that no longer exist, corrupting My Episodes order and item count.
        val episodeIds = feedEpisodes.map { it.id }
        if (episodeIds.isNotEmpty()) {
            manualPlaylistDao.removeEpisodes(episodeIds)
        }

        // Delete local files on-disk. A folder feed only lists the user's own files.
        if (deleteDownloads && !feed.isVirtualFeed) {
            feedEpisodes.forEach { ep ->
                ep.localFilePath?.let { java.io.File(it).delete() }
            }
        }

        feedDao.deleteFeed(feed)
        prunePlaylistBlocksForFeed(id)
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
                        gson.fromJson(playlist.rulesJson, Array<SmartPlaylistBlock>::class.java).toList()
                    }.getOrElse { return@forEach }
                    val pruned = blocks.filter { it.source != BlockSource.FEED || it.sourceId != feedId }
                    if (pruned.size != blocks.size) {
                        smartPlaylistDao.upsertPlaylist(playlist.copy(rulesJson = gson.toJson(pruned)))
                    }
                }
                PlaylistRuleMode.FILTER_RULES -> {
                    // G14: Remove FEED_ID filter conditions referencing the deleted feed.
                    val rules = runCatching {
                        gson.fromJson(playlist.rulesJson, Array<SmartPlaylistRule>::class.java).toList()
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
     * [markFailure] = true (default): persists lastUpdateFailed=true on error so the Feeds
     * screen shows the red ⚠ indicator. Use true for manual pull-to-refresh only.
     * [markFailure] = false: background worker calls — transient failures are silent so the
     * warning icon isn't stamped on every feed if the device is temporarily offline.
     *
     * On redirect (301/302), persists the final URL so subsequent refreshes don't re-chase it.
     */
    override suspend fun refreshFeed(id: Long, markFailure: Boolean): Result<NewEpisodes?> {
        // Per-feed mutex: only one refresh runs at a time for a given feed.
        // Guards against concurrent execution from WorkManager periodic job + manual pull-to-refresh.
        // Without this, two concurrent refreshes of the same feed cause archiveRemovedEpisodes
        // to mark valid episodes as archived and upsertFromRss to create duplicate rows.
        val lock = feedRefreshLocks.getOrPut(id) { Mutex() }
        return lock.withLock { refreshFeedLocked(id, markFailure) }
    }

    private suspend fun refreshFeedLocked(id: Long, markFailure: Boolean): Result<NewEpisodes?> {
        val feed = feedDao.getFeedById(id) ?: return Result.success(null)
        val fetchResult = fetchAndParse(feed.url)

        if (fetchResult.isFailure) {
            val errorMsg = fetchResult.exceptionOrNull()?.message ?: "Update failed"
            if (markFailure) {
                runCatching { feedDao.markFeedUpdateFailed(id, errorMsg) }
            }
            return Result.failure(fetchResult.exceptionOrNull() ?: Exception(errorMsg))
        }

        return runCatching {
            val (parsed, finalUrl) = fetchResult.getOrThrow()

            val episodes = parsed.episodes.map { it.toEntity(id) }
            database.withTransaction { storeRefresh(feed, parsed, episodes, finalUrl) }
        }
    }

    /** Stores what was fetched for [feed]. Returns the new episodes, or null when there are none to report. */
    private suspend fun storeRefresh(
        feed: FeedEntity, parsed: ParsedFeed, episodes: List<EpisodeEntity>, finalUrl: String
    ): NewEpisodes? {
        val id = feed.id
        // Fetching takes a while. The user can have unsubscribed or entered another address by now, or restored a
        // backup in which this ID is another feed. Then this is the wrong feed to store it in.
        if (feedDao.getFeedById(id)?.url != feed.url) return null

        // The rest of [feed] can be out of date too. Only write RSS columns: the user may have chosen a category or
        // changed a setting in the meantime.
        feedDao.updateFromRss(FeedRssUpdate.from(feed, parsed, System.currentTimeMillis()))
        if (finalUrl != feed.url) feedDao.replaceFeedUrl(id, oldUrl = feed.url, newUrl = finalUrl)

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
        if (newIds.isEmpty() || feed.lastUpdated == 0L) return null
        return NewEpisodes(feed.title, newIds.size, newIds.singleOrNull()?.let { episodeDao.getEpisodeById(it) }?.title)
    }

    override suspend fun moveFeedToCategory(feedId: Long, categoryId: Long?, isPrimary: Boolean) {
        feedDao.deleteFeedCategoryRefByType(feedId, isPrimary)
        if (categoryId != null) {
            feedDao.insertFeedCategoryRef(FeedCategoryCrossRef(feedId, categoryId, isPrimary))
        }
        if (isPrimary) feedDao.updatePrimaryCategory(feedId, categoryId)
        else           feedDao.updateSecondaryCategory(feedId, categoryId)
    }

    /**
     * Parse OPML and upsert feed stubs for every `<outline type="rss">` found.
     * SAX-based via [FeedParser.parseOpml] — no third-party library (CLAUDE.md rule).
     */
    override suspend fun importFromOpml(opmlContent: String): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val outlines = feedParser.parseOpml(opmlContent)
            database.withTransaction { storeOutlines(outlines) }
        }
    }

    private suspend fun storeOutlines(outlines: List<Triple<String, String, String?>>): Int {
        var count = 0

        // Cache category name → id so we only hit the DB once per unique category name.
        // Seed with any categories that already exist.
        val categoryCache = mutableMapOf<String, Long>()
        categoryDao.getAllCategoriesList().forEach { categoryCache[it.name] = it.id }

        outlines.forEach { (xmlUrl, title, categoryName) ->
            // Skip duplicates
            val existing = feedDao.getFeedByUrl(xmlUrl)
            val feedId: Long = if (existing != null) {
                existing.id
            } else {
                val id = feedDao.upsertFeed(FeedEntity(url = xmlUrl, title = title.ifEmpty { xmlUrl }))
                count++
                id
            }

            // Wire up category if the OPML outline was nested under a category folder
            if (categoryName != null) {
                val categoryId = categoryCache.getOrPut(categoryName) {
                    categoryDao.upsertCategory(CategoryEntity(name = categoryName))
                }
                // Only insert the cross-ref if this feed isn't already in this category
                val existingRefs = feedDao.getCategoriesForFeed(feedId)
                if (existingRefs.none { it.categoryId == categoryId }) {
                    feedDao.insertFeedCategoryRef(
                        FeedCategoryCrossRef(feedId = feedId, categoryId = categoryId, isPrimary = true)
                    )
                    feedDao.updatePrimaryCategory(feedId, categoryId)
                }
            }
        }
        return count
    }

    override suspend fun exportToOpml(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val feeds     = feedDao.getAllFeedsList()
            val categories = categoryDao.getAllCategoriesList()

            // Map categoryId → category name for quick lookup
            val categoryById = categories.associateBy { it.id }

            // Group feeds: category name → list of feeds; null key = Uncategorized
            val grouped = LinkedHashMap<String?, MutableList<FeedEntity>>()
            grouped[null] = mutableListOf()                     // Uncategorized goes last
            categories.forEach { grouped[it.name] = mutableListOf() }

            feeds.forEach { feed ->
                val catName = feed.primaryCategoryId?.let { categoryById[it]?.name }
                grouped.getOrPut(catName) { mutableListOf() }.add(feed)
            }

            buildString {
                appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
                appendLine("""<opml version="2.0">""")
                appendLine("""  <head><title>WittrPlayer — Podcast Subscriptions</title></head>""")
                appendLine("""  <body>""")
                grouped.forEach { (catName, catFeeds) ->
                    if (catFeeds.isEmpty()) return@forEach
                    if (catName != null) {
                        appendLine("""    <outline text="${catName.escapeXml()}" title="${catName.escapeXml()}">""")
                        catFeeds.forEach { feed ->
                            val t = feed.title.escapeXml()
                            val x = feed.url.escapeXml()
                            val h = feed.website.escapeXml()
                            appendLine("""      <outline text="$t" title="$t" type="rss" xmlUrl="$x" htmlUrl="$h"/>""")
                        }
                        appendLine("""    </outline>""")
                    } else {
                        // Uncategorized feeds — flat outlines at body level
                        catFeeds.forEach { feed ->
                            val t = feed.title.escapeXml()
                            val x = feed.url.escapeXml()
                            val h = feed.website.escapeXml()
                            appendLine("""    <outline text="$t" title="$t" type="rss" xmlUrl="$x" htmlUrl="$h"/>""")
                        }
                    }
                }
                appendLine("""  </body>""")
                appendLine("""</opml>""")
            }
        }
    }

    // ── Virtual folder feeds ──────────────────────────────────────────────────

    override suspend fun addFolderFeed(folderUri: String, displayName: String): Result<FeedEntity> = withContext(Dispatchers.IO) {
        runCatching {
            // Return existing feed if this folder is already subscribed
            feedDao.getFeedByUrl(folderUri)?.let { return@runCatching it }

            val id = feedDao.upsertFeed(FeedEntity(
                url              = folderUri,
                title            = displayName.ifEmpty { "Local Folder" },
                isVirtualFeed    = true,
                virtualFeedFolderPath = folderUri,
                fingerprintType  = -1,
                downloadStrategy = DownloadStrategy.MANUAL   // local files — nothing to auto-download
            ))
            feedDao.getFeedById(id)!!
        }
    }

    override suspend fun scanFolderFeed(feedId: Long, readTagsAgain: Boolean): Result<FolderScan> = withContext(Dispatchers.IO) {
        feedRefreshLocks.getOrPut(feedId) { Mutex() }.withLock {
            runCatching { scanFolder(feedId, readTagsAgain) }.onFailure { if (it is CancellationException) throw it }
        }
    }

    private suspend fun scanFolder(feedId: Long, readTagsAgain: Boolean): FolderScan {
        val folderUri = feedDao.getFeedById(feedId)?.virtualFeedFolderPath ?: return FolderScan()
        val files = folderReader.list(folderUri)
        val known = episodeDao.getEpisodesForFeedList(feedId).associateBy { it.guid }   // the address of the file
        var added = 0
        var updated = 0
        for (file in files.filter { it.isAudio }) {
            val episode = known[file.uri]
            if (episode == null) {
                val tags = AudioTags.read(context, Uri.parse(file.uri))
                episodeDao.upsertEpisode(EpisodeEntity(
                    feedId        = feedId,
                    guid          = file.uri,
                    url           = file.uri,
                    title         = tags.title.ifEmpty { file.name },
                    mimeType      = file.mimeType,
                    fileSizeBytes = file.size,
                    duration      = tags.durationMs,
                    pubDate       = file.modifiedAt,
                    author        = tags.artist,
                    downloadState = DownloadStateEnum.DOWNLOADED,
                    localFilePath = file.uri,
                    downloadedAt  = file.modifiedAt
                ))
                added++
                continue
            }
            if (episode.downloadState != DownloadStateEnum.DOWNLOADED) {   // the file is back
                episodeDao.updateDownloadState(episode.id, DownloadStateEnum.DOWNLOADED, file.uri)
                added++
            }
            if (!readTagsAgain) continue
            // A tag that is missing keeps what is known
            val tags = AudioTags.read(context, Uri.parse(file.uri))
            val title = tags.title.ifEmpty { episode.title }
            val artist = tags.artist.ifEmpty { episode.author }
            val durationMs = if (tags.durationMs > 0) tags.durationMs else episode.duration
            if (title != episode.title || artist != episode.author || durationMs != episode.duration) {
                episodeDao.updateTags(episode.id, title, artist, durationMs)
                updated++
            }
        }
        val present = files.map { it.uri }.toSet()
        val gone = known.values.filter { it.guid !in present && it.downloadState != DownloadStateEnum.DELETED }
        gone.forEach { episodeDao.markDownloadDeleted(it.id) }
        return FolderScan(added, gone.size, updated)
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /**
     * G4: Validate that the URL is likely a podcast feed, not a regular webpage.
     *
     * Uses a HEAD request (no body download) to check the Content-Type header.
     * Rejects `text/html` outright — that's a browser page, not a feed.
     * Ambiguous types (text/plain, application/octet-stream, missing header) are allowed
     * through so that [fetchAndParse] can attempt to parse and fail with a clearer SAX error.
     *
     * If the server doesn't support HEAD (returns 4xx/5xx), the check is skipped gracefully
     * — [fetchAndParse] will handle the error on the subsequent GET.
     */
    /**
     * Must be called from a coroutine — dispatches to Dispatchers.IO so the blocking
     * OkHttp execute() call never runs on the main thread.
     */
    private suspend fun validateFeedContentType(url: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val headReq = Request.Builder().url(url)
                .head()
                .header("User-Agent", USER_AGENT)
                .build()
            okHttpClient.newCall(headReq).execute().use { resp ->
                // Only act on definitive 2xx responses — let non-2xx fall through to fetchAndParse
                if (!resp.isSuccessful) return@runCatching
                val contentType = resp.header("Content-Type") ?: return@runCatching
                check(!contentType.contains("text/html", ignoreCase = true)) {
                    "URL appears to be a website, not a podcast feed. Please check the RSS/Atom feed URL."
                }
            }
        }
    }

    /**
     * Fetch and parse the RSS at [url]. Returns (ParsedFeed, finalUrl) where finalUrl is the
     * URL OkHttp actually landed on after any 301/302 redirects — may differ from [url].
     * Dispatches to Dispatchers.IO — safe to call from any coroutine context.
     */
    private suspend fun fetchAndParse(url: String): Result<Pair<ParsedFeed, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw FeedHttpException(resp.code)
                val parsed = feedParser.parse(resp.body?.byteStream() ?: error("Empty response body"))
                Pair(parsed, resp.request.url.toString())
            }
        }
    }

    /**
     * Strip HTML tags and decode entities from RSS description fields.
     * content:encoded in particular is always full HTML. Applied once at storage time
     * so every consumer (UI, search, notifications) always sees clean plain text.
     */
    private fun String.stripHtml(): String {
        if (isBlank()) return this
        @Suppress("DEPRECATION")
        return Html.fromHtml(this, Html.FROM_HTML_MODE_COMPACT).toString().trim()
    }

    private fun ParsedEpisode.toEntity(feedId: Long) = EpisodeEntity(
        feedId        = feedId,
        guid          = guid.ifBlank { url },
        title         = title,
        description   = description.stripHtml(),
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

    private fun String.escapeXml() = replace("&", "&amp;").replace("<", "&lt;")
        .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")
}
