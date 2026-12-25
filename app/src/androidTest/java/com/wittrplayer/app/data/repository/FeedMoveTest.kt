package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.network.FeedMovedElsewhereException
import com.wittrplayer.app.data.local.entity.FeedProblem
import kotlinx.coroutines.delay
import com.wittrplayer.app.service.PlaybackStateHolder
import org.junit.Assert.assertFalse
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.cancelAndJoin
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wittrplayer.app.data.local.entity.CategoryEntity
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.PlayState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A podcast that has moved keeps everything the user did, and never shows twice. */
@RunWith(AndroidJUnit4::class)
class FeedMoveTest {

    private val bed = DownloadTestBed().apply { feeds.fetcher.patienceMs = listOf(2_000) }
    private val feedDao = bed.db.feedDao()

    @After
    fun close() = bed.close()

    private fun url(path: String) = bed.server.url(path)

    private fun serve(path: String, title: String = "Show", guids: List<String> = listOf("1", "2"), newAddress: String? = null) {
        bed.server.pages[path] = guids.joinToString(
            "", """<?xml version="1.0"?><rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel><title>$title</title>""" +
                newAddress?.let { "<itunes:new-feed-url>$it</itunes:new-feed-url>" }.orEmpty(), "</channel></rss>"
        ) { "<item><title>Test episode $it</title><guid>$it</guid><enclosure url=\"${url("/$it.mp3")}\" type=\"audio/mpeg\"/></item>" }
    }

    private suspend fun addressAfterRefresh(path: String): String {
        val id = feedDao.upsertFeed(FeedEntity(url = url(path), title = "Imported"))
        bed.feeds.refreshFeed(id).getOrThrow()
        return feedDao.getFeedById(id)!!.also { feedDao.deleteFeed(it) }.url
    }

    @Test
    fun onlyPermanentRedirects_changeTheAddress() = runBlocking {
        serve("/new")
        listOf(301 to "/new", 308 to "/new", 302 to "/old302", 307 to "/old307").forEach { (status, expected) ->
            bed.server.redirects["/old$status"] = status to url("/new")
            assertEquals(url(expected), addressAfterRefresh("/old$status"))
        }
        // Permanent, then temporary: the first step counts
        bed.server.redirects["/start"] = 301 to url("/old302")
        assertEquals(url("/old302"), addressAfterRefresh("/start"))
    }

    /**
     * A host that gives up a show can send its address on, for good, to a feed with advertisements. That is checked like a new
     * address that a feed names itself: the title or one episode in common.
     */
    @Test
    fun aPermanentRedirectToAnotherPodcast_changesNothing_andSaysThatItMayHaveMoved() = runBlocking {
        serve("/show")
        val id = feedDao.upsertFeed(FeedEntity(url = url("/show"), title = "Imported"))
        bed.feeds.refreshFeed(id).getOrThrow()
        val before = feedDao.getFeedById(id)!!
        val episodes = bed.episodes.getEpisodesForFeedList(id)

        serve("/ads", title = "Buy this", guids = listOf("8", "9"))
        bed.server.pages.remove("/show")
        bed.server.redirects["/show"] = 301 to url("/ads")
        val error = bed.feeds.refreshFeed(id, isByHand = true).exceptionOrNull()
        assertTrue("$error", error is FeedMovedElsewhereException)
        assertEquals(before, feedDao.getFeedById(id))
        assertEquals(episodes, bed.episodes.getEpisodesForFeedList(id))
        assertEquals(FeedProblem.MOVED, FeedHealth.problemOf(error!!, hasInternet = true))
        assertTrue(FeedRetryPolicy.canSearchForIt(before.copy(problem = FeedProblem.MOVED)))

        // To the same podcast, by its title or by an episode, the address follows as before
        serve("/renamed", title = "Show: the next years", guids = listOf("2", "3"))
        bed.server.redirects["/show"] = 301 to url("/renamed")
        bed.feeds.refreshFeed(id).getOrThrow()
        assertEquals(url("/renamed"), feedDao.getFeedById(id)!!.url)
        assertEquals(listOf("1", "2", "3"), bed.episodes.getEpisodesForFeedList(id).map { it.guid }.sorted())
    }

    /**
     * An update asks the server whether the feed has changed. A server can answer wrongly, so the whole feed is fetched when the
     * user refreshes this one podcast, and once a day.
     */
    @Test
    fun anUpdate_asksWhetherTheFeedChanged_andFetchesItInFullByHandAndOnceADay() = runBlocking {
        suspend fun guids(id: Long) = bed.episodes.getEpisodesForFeedList(id).map { it.guid }.sorted()
        fun asked() = bed.server.lastHeaders["/pod"].orEmpty().filter { it.startsWith("If-", ignoreCase = true) }
        serve("/pod", guids = listOf("1"))
        bed.server.marks["/pod"] = "\"a\""
        val id = feedDao.upsertFeed(FeedEntity(url = url("/pod"), title = "Imported"))
        bed.feeds.refreshFeed(id).getOrThrow()
        assertEquals("the first time there is nothing to ask", emptyList<String>(), asked())
        assertEquals("\"a\"", feedDao.getFeedById(id)!!.etag)
        val sent = bed.server.sent["/pod"]
        val updatedAt = feedDao.getFeedById(id)!!.lastUpdated

        delay(20)
        assertEquals(null, bed.feeds.refreshFeed(id).getOrThrow())
        assertEquals(listOf("If-None-Match: \"a\""), asked())
        assertEquals("nothing was sent again", sent, bed.server.sent["/pod"])
        assertTrue("the update counts as one that worked", feedDao.getFeedById(id)!!.lastUpdated > updatedAt)
        assertEquals(listOf("1"), guids(id))

        // A server that says "nothing has changed" although there is a new episode
        serve("/pod", guids = listOf("1", "2"))
        bed.feeds.refreshFeed(id).getOrThrow()
        assertEquals(listOf("1"), guids(id))
        bed.feeds.refreshFeed(id, isByHand = true).getOrThrow()
        assertEquals("by hand it is fetched in full", listOf("1", "2"), guids(id))

        serve("/pod", guids = listOf("1", "2", "3"))
        feedDao.writeFeed(feedDao.getFeedById(id)!!.let { it.copy(lastFullFetchAt = it.lastFullFetchAt!! - 25 * 3_600_000L) })
        bed.feeds.refreshFeed(id).getOrThrow()
        assertEquals("and once a day", listOf("1", "2", "3"), guids(id))

        // A server that does it right gives the new feed with a new mark
        serve("/pod", guids = listOf("1", "2", "3", "4"))
        bed.server.marks["/pod"] = "\"b\""
        bed.feeds.refreshFeed(id).getOrThrow()
        assertEquals(listOf("1", "2", "3", "4"), guids(id))
        assertEquals("\"b\"", feedDao.getFeedById(id)!!.etag)

        // After trouble the whole feed is asked for
        feedDao.writeFeed(feedDao.getFeedById(id)!!.copy(lastUpdateError = "its server answered with error 503"))
        bed.feeds.refreshFeed(id).getOrThrow()
        assertEquals(emptyList<String>(), asked())
        assertEquals(null, feedDao.getFeedById(id)!!.lastUpdateError)
    }

    @Test
    fun aNewAddressInTheFeed_isStored_whenItIsTheSamePodcast() = runBlocking {
        serve("/new")
        serve("/old", newAddress = url("/new"))
        assertEquals(url("/new"), addressAfterRefresh("/old"))

        serve("/other", title = "Something else", guids = listOf("9"))
        serve("/hijacked", newAddress = url("/other"))
        assertEquals(url("/hijacked"), addressAfterRefresh("/hijacked"))
        serve("/toNowhere", newAddress = url("/missing"))
        assertEquals(url("/toNowhere"), addressAfterRefresh("/toNowhere"))
        serve("/circle1", newAddress = url("/circle2"))
        serve("/circle2", newAddress = url("/circle1"))
        assertEquals(url("/circle2"), addressAfterRefresh("/circle1"))
    }

    @Test
    fun aPrivateFeed_neverMovesToAPublicAddress() = runBlocking {
        serve("/public")
        serve("/private/feed", newAddress = url("/public"))
        assertEquals(url("/private/feed"), addressAfterRefresh("/private/feed"))
        bed.server.redirects["/private/moved"] = 301 to url("/public")
        assertEquals(url("/private/moved"), addressAfterRefresh("/private/moved"))
    }

    @Test
    fun twoFeedsThatBecomeOne_keepCategorySettingsAndHistory() = runBlocking {
        serve("/new", title = "New name", guids = listOf("1", "2", "3"))
        bed.server.redirects["/old"] = 301 to url("/new")
        val category = bed.db.categoryDao().upsertCategory(CategoryEntity(name = "News"))
        val old = feedDao.upsertFeed(FeedEntity(url = url("/old"), title = "Old name", playbackSpeed = 1.5f, downloadStrategy = DownloadStrategy.MANUAL))
        bed.feeds.moveFeedToCategory(old, category)
        val new = feedDao.upsertFeed(FeedEntity(url = url("/new"), title = "New name", maxEpisodesToKeep = 7))
        suspend fun add(feedId: Long, guid: String, state: EpisodeEntity.() -> EpisodeEntity) =
            bed.episodes.insertEpisodes(listOf(EpisodeEntity(feedId = feedId, guid = guid, title = "Test episode $guid", url = url("/$guid.mp3"), pubDate = 1).state())).single()
        add(old, "1") { copy(playState = PlayState.PLAYED, playCount = 2) }
        add(old, "gone") { copy(isStarred = true) }
        add(new, "1") { copy(isProtected = true) }
        add(new, "2") { copy(playState = PlayState.IN_PROGRESS, playPosition = 5_000) }

        bed.feeds.refreshFeed(old).getOrThrow()

        val feed = feedDao.getAllFeedsList().single()
        assertEquals(listOf(url("/new"), "New name", 1.5f, 7, DownloadStrategy.MANUAL, category),
            listOf(feed.url, feed.title, feed.playbackSpeed, feed.maxEpisodesToKeep, feed.downloadStrategy, feed.primaryCategoryId))
        assertEquals(listOf(category), feedDao.getCategoriesForFeed(feed.id).map { it.categoryId })
        val episodes = bed.episodes.getEpisodesForFeedList(feed.id).associateBy { it.guid }
        assertEquals(setOf("1", "2", "3", "gone"), episodes.keys)
        assertEquals(listOf(PlayState.PLAYED, 2, true), episodes.getValue("1").run { listOf(playState, playCount, isProtected) })
        assertEquals(5_000L, episodes.getValue("2").playPosition)
        assertEquals(true, episodes.getValue("gone").isStarred)
        // The next refresh finds one feed that works
        bed.feeds.refreshFeed(feed.id).getOrThrow()
        assertEquals(4, bed.episodes.getEpisodesForFeedList(feed.id).size)
    }

    /** The copy that stays is the one that plays. It takes over the file of the other copy, which would be lost otherwise. */
    @Test
    fun theCopyThatPlays_getsTheDownloadOfTheOther() = runBlocking {
        serve("/new", guids = listOf("1"))
        bed.server.redirects["/old"] = 301 to url("/new")
        val (old, new) = listOf("/old", "/new").map { feedDao.upsertFeed(FeedEntity(url = url(it), title = "Show")) }
        suspend fun add(feedId: Long) = bed.episodes.insertEpisodes(listOf(EpisodeEntity(feedId = feedId, guid = "1", title = "Test episode 1", url = url("/1.mp3"), pubDate = 1))).single()
        val streamed = add(old)
        val downloaded = add(new)
        val file = java.io.File(bed.folder(new).apply { mkdirs() }, "Test episode 1_$downloaded.mp3").apply { writeText("audio") }
        bed.db.openHelper.writableDatabase.execSQL(
            "UPDATE episodes SET downloadState = 'DOWNLOADED', localFilePath = '${file.path}', fileSizeBytes = 5, downloadedAt = 77, isProtected = 1 WHERE id = $downloaded"
        )
        try {
            PlaybackStateHolder.currentlyPlayingEpisodeId = streamed
            bed.feeds.refreshFeed(old).getOrThrow()
        } finally {
            PlaybackStateHolder.currentlyPlayingEpisodeId = -1L
        }
        val left = bed.episodes.getEpisodesForFeedList(feedDao.getAllFeedsList().single().id).single()
        assertEquals("the one that plays keeps its number", streamed, left.id)
        assertEquals(listOf(DownloadStateEnum.DOWNLOADED, file.path, 5L, 77L, true), left.run { listOf(downloadState, localFilePath, fileSizeBytes, downloadedAt, isProtected) })
        assertTrue(file.exists())
        bed.folder(new).deleteRecursively()
        Unit
    }

    @Test
    fun theSameEpisodeOfTwoFeeds_isDownloadedOnce() = runBlocking {
        serve("/new", guids = listOf("1"))
        bed.server.redirects["/old"] = 301 to url("/new")
        val feeds = listOf("/old", "/new").map { feedDao.upsertFeed(FeedEntity(url = url(it), title = "Show")) }
        val episodes = feeds.map { bed.addEpisode(it, 1, path = "/stall.mp3").also { id -> bed.db.openHelper.writableDatabase.execSQL("UPDATE episodes SET guid = '1' WHERE id = $id") } }
        episodes.forEach { bed.downloads.enqueueDownload(it) }
        val running = launch(Dispatchers.IO) { bed.runner.run() }
        withTimeout(20_000) { while (episodes.any { !bed.part(it).exists() }) delay(50) }

        bed.feeds.refreshFeed(feeds.first()).getOrThrow()

        val left = bed.episodes.getEpisodesForFeedList(feedDao.getAllFeedsList().single().id).single()
        assertEquals(DownloadStateEnum.DOWNLOADING, left.downloadState)
        episodes.filter { it != left.id }.forEach {
            assertNull(bed.episodes.getEpisodeById(it))
            assertFalse("its part is gone", bed.part(it).exists())
        }
        assertTrue("the other one goes on", bed.part(left.id).exists())
        running.cancelAndJoin()
    }

    /** "Find this podcast": the user picked another address for a podcast that is gone. */
    @Test
    fun aPodcastThatWasFoundAgain_keepsItsCategorySettingsAndHistory() = runBlocking {
        serve("/old")
        val category = bed.db.categoryDao().upsertCategory(CategoryEntity(name = "News"))
        val id = feedDao.upsertFeed(FeedEntity(url = url("/old"), title = "Show", primaryCategoryId = category, downloadCount = 7))
        bed.feeds.refreshFeed(id).getOrThrow()
        val played = bed.episodes.getEpisodeIds(id).first()
        bed.episodes.updatePlayState(played, PlayState.PLAYED)
        bed.server.pages.remove("/old")

        assertTrue(bed.feeds.replaceAddress(id, url("/missing")).isFailure)
        assertEquals("nothing changes without a podcast", url("/old"), feedDao.getFeedById(id)!!.url)

        serve("/found", guids = listOf("1", "2", "3"))
        assertEquals(id, bed.feeds.replaceAddress(id, url("/found")).getOrThrow())
        val feed = feedDao.getFeedById(id)!!
        assertEquals(listOf(url("/found"), category, 7, null), listOf(feed.url, feed.primaryCategoryId, feed.downloadCount, feed.lastUpdateError))
        assertEquals(3, bed.episodes.getEpisodeIds(id).size)
        assertEquals(PlayState.PLAYED, bed.episode(played).playState)
    }

    @Test
    fun aPrivatePodcast_isNeverReplaced() = runBlocking {
        serve("/found")
        val id = feedDao.upsertFeed(FeedEntity(url = url("/private/feed"), title = "Show"))
        assertTrue(bed.feeds.replaceAddress(id, url("/found")).isFailure)
        assertEquals(url("/private/feed"), feedDao.getFeedById(id)!!.url)
    }
}
