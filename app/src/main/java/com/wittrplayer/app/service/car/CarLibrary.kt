package com.wittrplayer.app.service.car

import android.os.Bundle
import androidx.annotation.OptIn
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaConstants
import com.wittrplayer.app.data.local.dao.QueueSnapshotDao
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.EpisodeFilter
import com.wittrplayer.app.data.local.entity.EpisodeSummary
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.repository.BookFolder
import com.wittrplayer.app.data.repository.CategoryRepository
import com.wittrplayer.app.data.repository.DownloadRepository
import com.wittrplayer.app.data.repository.EpisodeRepository
import com.wittrplayer.app.data.repository.FeedPlayOrder
import com.wittrplayer.app.data.repository.FeedRepository
import com.wittrplayer.app.data.repository.FeedSort
import com.wittrplayer.app.data.repository.PlaylistRepository
import com.wittrplayer.app.data.settings.FeedSettings
import com.wittrplayer.app.service.NewQueue
import com.wittrplayer.app.ui.screens.downloads.DownloadGroups
import com.wittrplayer.app.ui.screens.downloads.GroupSort
import com.wittrplayer.app.ui.screens.feeddetail.FeedEpisodeList
import com.wittrplayer.app.ui.screens.feedlist.UNCATEGORIZED
import com.wittrplayer.app.ui.screens.feedlist.podcastGroups
import com.wittrplayer.app.ui.screens.player.playingTime
import kotlinx.coroutines.flow.first
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What to play, as the car asked for it.
 *
 * @param queueIndex the place of the episode in Up next as it is, which then only moves on to it
 * @param newQueue the list that becomes Up next, as on the phone when an episode is played from a list
 */
data class CarPlay(val episodeId: Long, val queueIndex: Int? = null, val newQueue: NewQueue? = null)

/** What a request by voice led to: something to play, or the words to say why not. */
data class CarAnswer(val play: CarPlay? = null, val message: String? = null)

/**
 * The library as a car shows it (§7.12): what plays and Up next, My Episodes, the downloads by podcast, the podcasts by category
 * and the folders with audiobooks. Every list is the one that the app shows, in the app's order, cut off at [MAX_ITEMS]. What an
 * entry plays is worked out when it is tapped, from the library as it is then, and it becomes Up next the way it does on the phone.
 */
@OptIn(UnstableApi::class)
@Singleton
class CarLibrary @Inject constructor(
    private val episodes: EpisodeRepository,
    private val feeds: FeedRepository,
    private val categories: CategoryRepository,
    private val downloads: DownloadRepository,
    private val playlists: PlaylistRepository,
    private val queue: QueueSnapshotDao,
    private val bookFolder: BookFolder,
    private val settings: DataStore<Preferences>
) {

    /** The top of the tree. Cars show its children as tabs. */
    fun root(): MediaItem = folder(ROOT, "WittrPlayer", playable = false)

    /**
     * The entries below [parentId], or null when there is no such place.
     *
     * @param rootLimit how many tabs the car shows. With fewer than five, the audiobooks stand at the top of the podcasts
     */
    suspend fun children(parentId: String, rootLimit: Int = DEFAULT_ROOT_LIMIT): List<MediaItem>? {
        val parts = parentId.split('/', limit = 3)
        return when (parts[0]) {
            ROOT      -> tabs(rootLimit)
            CONTINUE  -> upNext()
            MY        -> myEpisodes()
            DOWNLOADS -> if (parts.size == 1) downloadedPodcasts() else downloadsOf(parts[1].toLongOrNull() ?: return null)
            PODCASTS  -> categoriesWithPodcasts(withBooks = rootLimit < ALL_TABS)
            CATEGORY  -> podcastsIn(parts.getOrNull(1)?.toLongOrNull() ?: return null)
            BOOKS     -> bookEntries()
            FEED      -> episodesOf(parts.getOrNull(1)?.toLongOrNull() ?: return null)
            FOLDER    -> folderLevel(parts.getOrNull(1)?.toLongOrNull() ?: return null, parts.getOrNull(2).orEmpty())
            else      -> null
        }?.take(MAX_ITEMS)
    }

    /** One entry by its ID, for a car that asks about it again. Null when it is gone. */
    suspend fun item(mediaId: String): MediaItem? {
        if (mediaId == ROOT) return root()
        val play = PlayId.parse(mediaId)
        if (play != null) {
            val episode = episodes.getEpisodeById(play.episodeId) ?: return null
            return episodeItem(mediaId, episode.title, feeds.getFeedById(episode.feedId)?.title, episode.duration, episode.playPosition, episode.playState, episode.isFinishedNow(), episode.downloadState)
        }
        return TABS.firstOrNull { it.first == mediaId }?.let { folder(it.first, it.second) }
            ?: mediaId.split('/', limit = 3).takeIf { it[0] == FEED }?.getOrNull(1)?.toLongOrNull()?.let { feeds.getFeedById(it) }?.let { folder(mediaId, it.title) }
    }

    private suspend fun tabs(limit: Int): List<MediaItem> {
        val hasBooks = feeds.getAllFeeds().first().any { it.isVirtualFeed }
        return TABS.filter { it.first != BOOKS || (hasBooks && limit >= ALL_TABS) }.map { folder(it.first, it.second) }
    }

    // ── Continue ──────────────────────────────────────────────────────────────

    /** What plays now, then what waits behind it. */
    private suspend fun upNext(): List<MediaItem> {
        val snapshot = queue.getActiveSnapshotOnce() ?: return emptyList()
        val items = queue.getSnapshotItemsList(snapshot.id).drop(snapshot.currentItemIndex.coerceAtLeast(0)).take(MAX_ITEMS)
        val rows = episodes.getEpisodesByIds(items.map { it.episodeId }.distinct()).associateBy { it.id }
        return items.map { item ->
            val episode = rows[item.episodeId]
            episodeItem(
                PlayId(PlayId.QUEUE, item.episodeId, item.position.toLong()).toString(), episode?.title ?: item.episodeTitleSnapshot,
                item.feedTitleSnapshot.ifBlank { null }, episode?.duration ?: 0, episode?.playPosition ?: 0, episode?.playState ?: PlayState.NEW,
                episode?.isFinishedNow() ?: false, episode?.downloadState
            )
        }
    }

    // ── My Episodes ───────────────────────────────────────────────────────────

    private suspend fun myEpisodes(): List<MediaItem> {
        val titles = feedTitles()
        return episodes.getMyEpisodes().first().take(MAX_ITEMS).map {
            episodeItem(PlayId(PlayId.MY, it.id).toString(), it.title, titles[it.feedId], it.duration, it.playPosition, it.playState, it.isFinishedNow(), it.downloadState)
        }
    }

    // ── Downloads ─────────────────────────────────────────────────────────────

    private suspend fun downloadGroups() = DownloadGroups.of(
        downloads.getDownloadedSummaries().first(), downloads.getDownloadSizes().first(), feeds.getAllFeeds().first().associateBy { it.id }, GroupSort.SIZE
    )

    private suspend fun downloadedPodcasts(): List<MediaItem> =
        downloadGroups().map { folder("$DOWNLOADS/${it.feedId}", it.title, com.wittrplayer.app.ui.frame.episodes(it.episodes.size)) }

    private suspend fun downloadsOf(feedId: Long): List<MediaItem>? {
        val group = downloadGroups().firstOrNull { it.feedId == feedId } ?: return null
        return group.episodes.take(MAX_ITEMS).map { summaryItem(PlayId(PlayId.DOWNLOADS, it.id, feedId).toString(), it, group.title, withDate = true) }
    }

    // ── Podcasts and audiobooks ───────────────────────────────────────────────

    private suspend fun groups() = podcastGroups(categories.getAllCategories().first(), feeds.getAllFeeds().first())

    /** The categories that have podcasts, in the user's order. Folders on the phone are under the audiobooks. */
    private suspend fun categoriesWithPodcasts(withBooks: Boolean): List<MediaItem> {
        val books = if (withBooks && feeds.getAllFeeds().first().any { it.isVirtualFeed }) listOf(folder(BOOKS, BOOKS_TITLE)) else emptyList()
        return books + groups().filter { group -> group.feeds.any { !it.isVirtualFeed } }
            .map { folder("$CATEGORY/${it.category?.id ?: UNCATEGORIZED}", it.category?.name ?: "Uncategorized") }
    }

    private suspend fun podcastsIn(categoryId: Long): List<MediaItem>? {
        val group = groups().firstOrNull { (it.category?.id ?: UNCATEGORIZED) == categoryId } ?: return null
        return group.feeds.filter { !it.isVirtualFeed }.map { folder("$FEED/${it.id}", it.title) }
    }

    /** The folders with audio that the user added, in the order of the list of podcasts. */
    private suspend fun bookEntries(): List<MediaItem> =
        groups().flatMap { it.feeds }.filter { it.isVirtualFeed }.map { folder(if (it.isBookFolder) "$FOLDER/${it.id}" else "$FEED/${it.id}", it.title) }

    /** One level of a folder that holds books: the folders and books in it, then its own files. */
    private suspend fun folderLevel(entryId: Long, path: String): List<MediaItem>? {
        val level = bookFolder.level(entryId, path).first() ?: return null
        val rows = level.rows.map { row ->
            if (row.booksBelow > 0 || row.book == null) folder("$FOLDER/$entryId/${row.path}", row.name) else folder("$FEED/${row.book.id}", row.name)
        }
        val own = if (path.isEmpty()) level.entry else feeds.getAllFeeds().first().firstOrNull { it.inFolder == entryId && it.pathInFolder == path }
        return rows + own?.let { episodesOf(it.id) }.orEmpty()
    }

    /** The list of a podcast or folder as its screen shows it: in its order, with its filter, without the older episodes that are folded away. */
    private suspend fun shownOf(feed: FeedEntity): List<EpisodeSummary> {
        val all = EpisodeFilter.apply(FeedSort.sort(episodes.getSummariesForFeed(feed.id).first(), FeedSort.of(feed)), feed.episodeFilter)
        return FeedEpisodeList.of(all).shown(isExpanded = feed.isVirtualFeed)
    }

    private suspend fun episodesOf(feedId: Long): List<MediaItem>? {
        val feed = feeds.getFeedById(feedId) ?: return null
        return shownOf(feed).take(MAX_ITEMS).map { summaryItem(PlayId(PlayId.FEED, it.id, feedId).toString(), it, feed.title, withDate = !feed.isVirtualFeed) }
    }

    // ── Playing ───────────────────────────────────────────────────────────────

    /** What the entry with [mediaId] plays now, or null when it is gone. */
    suspend fun play(mediaId: String): CarPlay? {
        val id = PlayId.parse(mediaId) ?: return null
        return when (id.context) {
            PlayId.QUEUE -> CarPlay(id.episodeId, queueIndex = id.extra.toInt())
            PlayId.MY -> {
                val list = episodes.getMyEpisodes().first().map { it.id }
                if (id.episodeId !in list) null else CarPlay(id.episodeId, newQueue = NewQueue(list, playlists.getMyEpisodesPlaylist()?.id))
            }
            PlayId.DOWNLOADS -> {
                val list = downloadGroups().firstOrNull { it.feedId == id.extra }?.episodes?.map { it.id }.orEmpty()
                if (id.episodeId !in list) null else CarPlay(id.episodeId, newQueue = NewQueue(list))
            }
            else -> fromFeed(id.episodeId, id.extra)
        }
    }

    /** As a tap on the episode in the list of its podcast: it and what follows in the play order of the podcast. A folder plays to its end. */
    private suspend fun fromFeed(episodeId: Long, feedId: Long): CarPlay? {
        val feed = feeds.getFeedById(feedId) ?: return null
        val shown = shownOf(feed)
        val list = if (feed.isVirtualFeed) FeedPlayOrder.folderFrom(episodeId, shown)
        else FeedPlayOrder.queueFrom(episodeId, shown, FeedSettings(feed, settings.data.first()).nextEpisode)
        return CarPlay(episodeId, newQueue = NewQueue(list.ifEmpty { listOf(episodeId) }))
    }

    /** As "Play" or "Play All" on the screen of [feed]. Null when everything in it is played. */
    private suspend fun playPodcast(feed: FeedEntity): CarPlay? {
        val shown = shownOf(feed)
        val list = if (feed.isVirtualFeed) FeedPlayOrder.continueFolder(shown, feed.lastPlayedEpisodeId)
        else FeedSettings(feed, settings.data.first()).let { FeedPlayOrder.playAll(shown, it.nextEpisode, isSerial = it.downloadStrategy == DownloadStrategy.DOWNLOAD_IN_ORDER) }
        return list.firstOrNull()?.let { CarPlay(it, newQueue = NewQueue(list)) }
    }

    // ── Voice ─────────────────────────────────────────────────────────────────

    /**
     * "Play <podcast or episode>": the podcast or folder whose name fits best, or else the episode whose title does. Never anything
     * from outside the library. With no match the answer says so, in words for the car to show or speak.
     */
    suspend fun find(query: String): CarAnswer {
        val all = feeds.getAllFeeds().first()
        CarSearch.best(all, query) { it.title }?.let { feed ->
            return playPodcast(feed)?.let { CarAnswer(it) } ?: CarAnswer(message = "Every episode of ${feed.title} is played.")
        }
        val episode = matchingEpisodes(query).firstOrNull()
            ?: return CarAnswer(message = "Nothing in your podcasts matches “${query.trim()}”.")
        return CarAnswer(fromFeed(episode.id, episode.feedId))
    }

    private suspend fun matchingEpisodes(query: String): List<EpisodeSummary> {
        val word = CarSearch.keyWord(query) ?: return emptyList()
        val found = episodes.findByTitleWord(word, SEARCH_LIMIT).map { it to CarSearch.score(it.title, query) }.filter { it.second > 0 }
        return found.sortedByDescending { it.second }.map { it.first }   // stable: on the phone first, then the newest
    }

    /** What a search on the car screen shows: the podcasts that fit, then the episodes. */
    suspend fun search(query: String): List<MediaItem> {
        val all = feeds.getAllFeeds().first()
        val titles = all.associate { it.id to it.title }
        val podcasts = all.map { it to CarSearch.score(it.title, query) }.filter { it.second > 0 }.sortedByDescending { it.second }
            .map { (feed, _) -> folder(if (feed.isBookFolder) "$FOLDER/${feed.id}" else "$FEED/${feed.id}", feed.title) }
        return (podcasts + matchingEpisodes(query).map { summaryItem(PlayId(PlayId.FEED, it.id, it.feedId).toString(), it, titles[it.feedId], withDate = true) })
            .take(MAX_ITEMS)
    }

    // ── Entries ───────────────────────────────────────────────────────────────

    private suspend fun feedTitles(): Map<Long, String> = feeds.getAllFeeds().first().associate { it.id to it.title }

    private fun folder(id: String, title: String, subtitle: String? = null, playable: Boolean = false): MediaItem = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder().setTitle(title).setSubtitle(subtitle).setIsBrowsable(true).setIsPlayable(playable)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).build()
        )
        .build()

    private fun summaryItem(id: String, episode: EpisodeSummary, podcast: String?, withDate: Boolean): MediaItem = episodeItem(
        id, episode.title, if (withDate) date(episode.pubDate) ?: podcast else podcast, episode.duration, (episode.playedFraction * episode.duration).toLong(),
        episode.playState, episode.isFinished, episode.downloadState
    )

    /**
     * @param line the podcast, or the date in the list of one podcast. What is left to play follows it
     * @param downloadState null when it is not known, as for an episode whose podcast was removed
     */
    private fun episodeItem(
        id: String, title: String, line: String?, duration: Long, position: Long, playState: PlayState, isFinished: Boolean, downloadState: DownloadStateEnum?
    ): MediaItem {
        val isBegun = playState == PlayState.IN_PROGRESS && position > 0 && !isFinished
        val time = when {
            duration <= 0 -> null
            isBegun       -> "${playingTime((duration - position).coerceAtLeast(0))} left"
            else          -> playingTime(duration)
        }
        val extras = Bundle().apply {
            putInt(
                MediaConstants.EXTRAS_KEY_COMPLETION_STATUS, when {
                    isFinished -> MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_FULLY_PLAYED
                    isBegun    -> MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_PARTIALLY_PLAYED
                    else       -> MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_NOT_PLAYED
                }
            )
            if (isBegun && duration > 0) putDouble(MediaConstants.EXTRAS_KEY_COMPLETION_PERCENTAGE, (position.toDouble() / duration).coerceIn(0.0, 1.0))
            if (downloadState != null) putLong(
                MediaConstants.EXTRAS_KEY_DOWNLOAD_STATUS, when (downloadState) {
                    DownloadStateEnum.DOWNLOADED                            -> MediaConstants.EXTRAS_VALUE_STATUS_DOWNLOADED
                    DownloadStateEnum.DOWNLOADING, DownloadStateEnum.QUEUED -> MediaConstants.EXTRAS_VALUE_STATUS_DOWNLOADING
                    else                                                    -> MediaConstants.EXTRAS_VALUE_STATUS_NOT_DOWNLOADED
                }
            )
        }
        val subtitle = listOfNotNull(line?.takeIf { it.isNotBlank() }, time).joinToString(" · ").ifEmpty { null }
        return MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder().setTitle(title).setSubtitle(subtitle).setArtist(subtitle).setIsBrowsable(false).setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE).setExtras(extras).build()
            )
            .build()
    }

    private fun com.wittrplayer.app.data.local.entity.EpisodeEntity.isFinishedNow(): Boolean = playState == PlayState.PLAYED && !replayPending

    private fun date(epochMs: Long): String? = if (epochMs <= 0) null else SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(epochMs))

    /**
     * The ID of an entry that plays: the list it stands in, the episode, and what else that list needs (the place in Up next, or the
     * podcast).
     */
    data class PlayId(val context: String, val episodeId: Long, val extra: Long = 0) {
        override fun toString() = "$PREFIX/$context/$episodeId/$extra"

        companion object {
            const val PREFIX = "play"
            const val QUEUE = "queue"
            const val MY = "my"
            const val DOWNLOADS = "downloads"
            const val FEED = "feed"

            fun parse(mediaId: String): PlayId? {
                val parts = mediaId.split('/')
                if (parts.size != 4 || parts[0] != PREFIX || parts[1] !in setOf(QUEUE, MY, DOWNLOADS, FEED)) return null
                return PlayId(parts[1], parts[2].toLongOrNull() ?: return null, parts[3].toLongOrNull() ?: return null)
            }
        }
    }

    companion object {
        const val ROOT = "root"
        const val CONTINUE = "continue"
        const val MY = "my_episodes"
        const val DOWNLOADS = "downloads"
        const val PODCASTS = "podcasts"
        const val BOOKS = "audiobooks"
        const val CATEGORY = "category"
        const val FEED = "feed"
        const val FOLDER = "folder"
        const val BOOKS_TITLE = "Audiobooks"

        /** The tabs, in this order. The last one only for a user with folders, and only in a car that shows five. */
        val TABS = listOf(CONTINUE to "Continue", MY to "My Episodes", DOWNLOADS to "Downloads", PODCASTS to "Podcasts", BOOKS to BOOKS_TITLE)

        /** What a car shows when it does not say: four tabs. */
        const val DEFAULT_ROOT_LIMIT = 4
        const val ALL_TABS = 5

        /** A car shows a part of a long list at most, and none of it while it loads. The newest or first ones are what a driver picks from. */
        const val MAX_ITEMS = 100
        private const val SEARCH_LIMIT = 200
    }
}
