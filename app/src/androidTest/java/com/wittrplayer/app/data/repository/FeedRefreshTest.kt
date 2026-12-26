package com.wittrplayer.app.data.repository

import org.junit.Assert.assertTrue
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.entity.FeedProblem
import com.wittrplayer.app.data.local.entity.CategoryEntity
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedCategoryCrossRef
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.FeedRssUpdate
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.parser.ParsedFeed
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Runs the database side of a feed refresh against a real (in-memory) database. */
@RunWith(AndroidJUnit4::class)
class FeedRefreshTest {

    private lateinit var db: WittrPlayerDatabase
    private lateinit var repository: EpisodeRepositoryImpl
    private val day = 86_400_000L
    private val now = System.currentTimeMillis()
    private val cutoff = now - 180 * day

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext, WittrPlayerDatabase::class.java
        ).build()
        repository = EpisodeRepositoryImpl(
            db, db.episodeDao(), db.feedDao(), db.smartPlaylistDao(), db.queueSnapshotDao()
        )
    }

    @After
    fun close() = db.close()

    private suspend fun addFeed() = db.feedDao().upsertFeed(FeedEntity(url = "https://example.com/feed", title = "Feed"))

    private fun rssItem(feedId: Long, n: Long, ageDays: Long = n) = EpisodeEntity(
        feedId = feedId, guid = "g$n", title = "Episode $n", description = "Notes $n",
        url = "https://example.com/$n.mp3", duration = 60_000 * n, pubDate = now - ageDays * day
    )

    @Test
    fun refresh_keepsSettingsChangedWhileTheFeedWasDownloading() = runBlocking {
        val id = addFeed()
        val staleCopy = db.feedDao().getFeedById(id)!!

        val categoryId = db.categoryDao().upsertCategory(CategoryEntity(name = "News"))
        db.feedDao().insertFeedCategoryRef(FeedCategoryCrossRef(id, categoryId))
        db.feedDao().updatePrimaryCategory(id, categoryId)
        val changed = db.feedDao().getFeedById(id)!!.copy(
            url = "https://example.org/edited", downloadStrategy = DownloadStrategy.MANUAL,
            maxEpisodesToKeep = 20, downloadOnlyOnWifi = false, playbackVolumeBoost = 4,
            episodeFilter = com.wittrplayer.app.data.local.entity.EpisodeFilter.DOWNLOADED
        )
        db.feedDao().upsertFeed(changed)

        db.feedDao().updateFromRss(FeedRssUpdate.from(staleCopy, ParsedFeed(title = "New title"), now))
        db.feedDao().replaceFeedUrl(id, oldUrl = staleCopy.url, newUrl = "https://redirect.example.com")

        assertEquals(changed.copy(urlKey = "//example.org/edited", title = "New title", lastUpdated = now, problem = FeedProblem.NO_EPISODES), db.feedDao().getFeedById(id))
        assertEquals(listOf(categoryId), db.feedDao().getCategoriesForFeed(id).map { it.categoryId })
    }

    @Test
    fun refresh_followsARedirectWhenTheUrlWasNotEdited() = runBlocking {
        val id = addFeed()
        db.feedDao().replaceFeedUrl(id, oldUrl = "https://example.com/feed", newUrl = "https://redirect.example.com")
        assertEquals("https://redirect.example.com", db.feedDao().getFeedById(id)!!.url)
    }

    @Test
    fun refresh_doesNotBringBackADeletedFeed() = runBlocking {
        val id = addFeed()
        val staleCopy = db.feedDao().getFeedById(id)!!
        db.feedDao().deleteFeed(staleCopy)
        db.feedDao().updateFromRss(FeedRssUpdate.from(staleCopy, ParsedFeed(), now))
        assertNull(db.feedDao().getFeedById(id))
    }

    @Test
    fun refresh_keepsPlayAndDownloadStateOfKnownEpisodes() = runBlocking {
        val feedId = addFeed()
        val id = repository.upsertFromRss(feedId, listOf(rssItem(feedId, 1))).single()
        val used = db.episodeDao().getEpisodeById(id)!!.copy(
            playState = PlayState.IN_PROGRESS, playPosition = 1234, playedFraction = 0.4f, playCount = 2,
            lastPlayed = now, isStarred = true, isProtected = true, isArchived = true, isInMyEpisodes = true,
            addedToMyEpisodes = now, downloadState = DownloadStateEnum.DOWNLOADED, localFilePath = "/x.mp3",
            downloadedAt = now, downloadId = 9, isManualDownload = true
        )
        db.episodeDao().upsertEpisode(used)

        val renamed = rssItem(feedId, 1).copy(title = "Renamed", url = "https://cdn.example.com/1.mp3")
        assertEquals(listOf(id), repository.upsertFromRss(feedId, listOf(renamed)))

        val expected = used.copy(title = renamed.title, url = renamed.url, isArchived = false)
        assertEquals(expected, db.episodeDao().getEpisodeById(id))
    }

    /**
     * A feed that gives every item the same GUID showed one episode: the newest. With the audio address as the ID all of them
     * show, and the one that was stored keeps what the user did with it.
     */
    @Test
    fun refresh_ofAFeedWithOneGuidForAllItems_showsThemAll_andKeepsTheStateOfTheStoredOne() = runBlocking {
        val feedId = addFeed()
        val dao = db.episodeDao()
        fun items() = (1L..3L).map { rssItem(feedId, it).copy(guid = "https://example.com/the-website") }
        // As earlier versions stored it: one row, with the data of the first item
        val stored = dao.insertEpisodes(listOf(items().first())).single()
        dao.upsertEpisode(dao.getEpisodeById(stored)!!.copy(
            playState = PlayState.IN_PROGRESS, playPosition = 12_345, isProtected = true, isStarred = true,
            downloadState = DownloadStateEnum.DOWNLOADED, localFilePath = "/podcasts/1.mp3", isManualDownload = true
        ))

        repeat(2) { repository.upsertFromRss(feedId, items()) }   // the second update finds the same again

        val all = dao.getEpisodesForFeedList(feedId).sortedBy { it.url }
        assertEquals(listOf("https://example.com/1.mp3", "https://example.com/2.mp3", "https://example.com/3.mp3"), all.map { it.url })
        assertEquals("each has its own ID now", all.map { it.url }, all.map { it.guid })
        val kept = all.first()
        assertEquals(stored, kept.id)
        assertEquals(
            listOf<Any?>(PlayState.IN_PROGRESS, 12_345L, true, true, DownloadStateEnum.DOWNLOADED, "/podcasts/1.mp3", true),
            kept.run { listOf<Any?>(playState, playPosition, isProtected, isStarred, downloadState, localFilePath, isManualDownload) }
        )
        assertTrue(all.drop(1).all { it.playState == PlayState.NEW && it.downloadState == DownloadStateEnum.NOT_DOWNLOADED })
    }

    @Test
    fun refresh_takesTheFileSizeFromTheRssOnlyWithoutALocalFile() = runBlocking {
        val feedId = addFeed()
        val items = (1L..3L).map { rssItem(feedId, it).copy(fileSizeBytes = 100) }
        val (downloaded, waiting, noSizeInRss) = repository.upsertFromRss(feedId, items)
        val dao = db.episodeDao()
        dao.claimDownload(downloaded, isManual = true)
        dao.markDownloadComplete(downloaded, path = "/x.mp3", fileSizeBytes = 777, now = now, addsAutomatic = true)
        suspend fun sizes() = listOf(downloaded, waiting, noSizeInRss).map { dao.getEpisodeById(it)!!.fileSizeBytes }

        val changed = listOf(200L, 200L, 0L).mapIndexed { i, size -> items[i].copy(fileSizeBytes = size) }
        repository.upsertFromRss(feedId, changed)
        assertEquals(listOf(777L, 200L, 100L), sizes())

        // Without the file, the size in the RSS is the best there is
        dao.updateDownloadState(downloaded, DownloadStateEnum.DELETED, null)
        repository.upsertFromRss(feedId, changed)
        assertEquals(listOf(200L, 200L, 100L), sizes())
    }

    @Test
    fun playHistory_survivesThePurgeAndAReturnToTheRss() = runBlocking {
        val feedId = addFeed()
        val old = rssItem(feedId, 1, ageDays = 400)
        val alsoOld = rssItem(feedId, 2, ageDays = 400)
        val (oldId, alsoOldId) = repository.upsertFromRss(feedId, listOf(old, alsoOld))
        db.episodeDao().updatePlayState(oldId, PlayState.PLAYED)
        db.episodeDao().updatePlayState(alsoOldId, PlayState.PLAYED)

        // Still in the RSS: nothing is purged
        assertEquals(0, db.episodeDao().purgeOldEpisodeDetails(feedId, cutoff))

        // Episode 1 leaves the RSS: only its details go
        db.episodeDao().archiveRemovedEpisodes(feedId, listOf(alsoOldId))
        assertEquals(1, db.episodeDao().purgeOldEpisodeDetails(feedId, cutoff))
        assertEquals(0, db.episodeDao().purgeOldEpisodeDetails(feedId, cutoff))
        val purged = db.episodeDao().getEpisodeById(oldId)!!
        assertEquals("", purged.description)
        assertEquals(listOf(old.guid, old.url, old.title), listOf(purged.guid, purged.url, purged.title))
        assertEquals(old.duration, purged.duration)
        assertEquals(PlayState.PLAYED, purged.playState)

        // It comes back with another GUID and URL: still the same, played episode
        val moved = old.copy(guid = "new-guid", url = "https://new.example.com/1.mp3")
        assertEquals(setOf(oldId, alsoOldId), repository.upsertFromRss(feedId, listOf(moved, alsoOld)).toSet())
        val restored = db.episodeDao().getEpisodeById(oldId)!!
        assertEquals(PlayState.PLAYED, restored.playState)
        assertEquals("Notes 1", restored.description)
        assertEquals(2, db.episodeDao().getEpisodesForFeedList(feedId).size)
    }

    @Test
    fun purge_sparesUnplayedStarredProtectedAndDownloadedEpisodes() = runBlocking {
        val feedId = addFeed()
        val played = rssItem(feedId, 1, ageDays = 400).copy(playState = PlayState.PLAYED, isArchived = true)
        db.episodeDao().insertEpisodes(listOf(
            played.copy(guid = "a", playState = PlayState.NEW),
            played.copy(guid = "b", isStarred = true),
            played.copy(guid = "c", isProtected = true),
            played.copy(guid = "d", downloadState = DownloadStateEnum.DOWNLOADED),
            played.copy(guid = "e", pubDate = now - 10 * day)
        ))
        assertEquals(0, db.episodeDao().purgeOldEpisodeDetails(feedId, cutoff))
    }

    @Test
    fun replayPending_lastsFromTheSecondDownloadUntilTheSecondPlay() = runBlocking {
        val feedId = addFeed()
        val id = repository.upsertFromRss(feedId, listOf(rssItem(feedId, 1))).single()
        val dao = db.episodeDao()
        suspend fun pending() = dao.getEpisodeById(id)!!.replayPending

        dao.claimDownload(id, isManual = true)
        assertEquals(false, pending())
        dao.releaseDownload(id)
        repository.batchMarkPlayed(listOf(id))
        assertEquals(false, pending())

        dao.claimDownload(id, isManual = false)
        assertEquals(false, pending())
        dao.markManualDownload(id)
        assertEquals(true, pending())
        dao.releaseDownload(id)
        dao.claimDownload(id, isManual = true)
        repository.savePlayPosition(id, 10_000)
        assertEquals(true, pending())
        repository.savePlayPosition(id, 58_000)   // of 60 seconds, so past 90%
        assertEquals(false, pending())
        assertEquals(PlayState.PLAYED, dao.getEpisodeById(id)!!.playState)
    }

    /** Rule 4: only the user sets or clears isProtected. The automatic protection of a replay has its own flag. */
    @Test
    fun isProtected_isNeverChangedByDownloadsOrPlayback() = runBlocking {
        val feedId = addFeed()
        val (open, locked) = repository.upsertFromRss(feedId, listOf(rssItem(feedId, 1), rssItem(feedId, 2)))
        repository.setProtected(locked, true)
        val dao = db.episodeDao()

        for (id in listOf(open, locked)) {
            repository.batchMarkPlayed(listOf(id))
            dao.claimDownload(id, isManual = true)
            assertEquals(true, dao.getEpisodeById(id)!!.replayPending)
            assertEquals(id == locked, dao.getEpisodeById(id)!!.isProtected)
            repository.savePlayPosition(id, 120_000)
            assertEquals(false, dao.getEpisodeById(id)!!.replayPending)
            assertEquals(id == locked, dao.getEpisodeById(id)!!.isProtected)
        }
    }
}
