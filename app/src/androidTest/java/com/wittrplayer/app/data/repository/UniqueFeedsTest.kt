package com.wittrplayer.app.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.ImportOutcome
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The database allows every feed address and every GUID in a feed only once. The app must never run into that. */
@RunWith(AndroidJUnit4::class)
class UniqueFeedsTest {

    private val bed = DownloadTestBed()
    private val feedDao = bed.db.feedDao()

    @After
    fun close() = bed.close()

    private fun serve(path: String, vararg items: Pair<String, String>) {
        bed.server.pages[path] = items.joinToString("", "<?xml version=\"1.0\"?><rss version=\"2.0\"><channel><title>Served</title>", "</channel></rss>") { (guid, url) ->
            "<item><title>$url</title><guid>$guid</guid><enclosure url=\"http://example.com/$url.mp3\" type=\"audio/mpeg\"/></item>"
        }
    }

    @Test
    fun subscribing_findsAFeedThatWasWrittenDifferently() = runBlocking {
        serve("/feed", "1" to "a")
        serve("/feed/", "1" to "a")
        val first = bed.feeds.subscribeToFeed(bed.server.url("/feed")).getOrThrow()
        assertEquals(first.id, bed.feeds.subscribeToFeed(bed.server.url("/feed/")).getOrThrow().id)
        assertEquals(1, feedDao.getAllFeedsList().size)
    }

    @Test
    fun editingAnAddress_toThatOfAnotherFeed_isRefusedAndChangesNothing() = runBlocking {
        feedDao.upsertFeed(FeedEntity(url = "https://example.com/one", title = "One"))
        val two = feedDao.getFeedById(feedDao.upsertFeed(FeedEntity(url = "https://example.com/two", title = "Two")))!!
        val problem = bed.feeds.updateFeedProperties(two.copy(url = "http://EXAMPLE.com/one/")).exceptionOrNull()
        assertEquals("One", (problem as DuplicateFeedException).feedTitle)
        assertEquals(two, feedDao.getFeedById(two.id))

        // Its own address, written differently, is fine, and so is a new one
        bed.feeds.updateFeedProperties(two.copy(url = "http://example.com/two/")).getOrThrow()
        bed.feeds.updateFeedProperties(two.copy(url = "https://example.com/three")).getOrThrow()
        assertEquals("//example.com/three", feedDao.getFeedById(two.id)!!.urlKey)
    }

    @Test
    fun anAddress_isNeverStoredForTwoFeeds() = runBlocking {
        feedDao.upsertFeed(FeedEntity(url = "https://example.com/one", title = "One"))
        val two = feedDao.upsertFeed(FeedEntity(url = "https://example.com/two", title = "Two"))
        feedDao.replaceFeedUrl(two, "https://example.com/two", "http://example.com/one")
        assertEquals("https://example.com/two", feedDao.getFeedById(two)!!.url)
        feedDao.replaceFeedUrl(two, "https://example.com/two", "http://example.com/two")
        assertEquals("http://example.com/two", feedDao.getFeedById(two)!!.url)
    }

    @Test
    fun opml_withAFeedTwice_addsItOnce() = runBlocking {
        val opml = """<?xml version="1.0"?><opml version="2.0"><body>
            <outline type="rss" text="A" xmlUrl="https://example.com/a"/>
            <outline text="News"><outline type="rss" text="A again" xmlUrl="http://example.com/a/"/></outline>
            </body></opml>"""
        assertEquals(OpmlResult(total = 2, added = 1), bed.feeds.importFromOpml(opml).getOrThrow())
        assertEquals("A", feedDao.getAllFeedsList().single().title)
        assertEquals(listOf(ImportOutcome.NEW, ImportOutcome.MERGED), bed.db.importDao().getItems().first().map { it.outcome })
    }

    @Test
    fun aRefresh_survivesGuidsThatMoveBetweenEpisodes() = runBlocking {
        serve("/feed", "1" to "a", "2" to "b", "3" to "c")
        val feed = bed.feeds.subscribeToFeed(bed.server.url("/feed")).getOrThrow()
        val before = bed.episodes.getEpisodesForFeedList(feed.id).associate { it.guid to it.id }

        serve("/feed", "2" to "a", "1" to "b", "new" to "c", "2" to "twice")
        bed.feeds.refreshFeed(feed.id).getOrThrow()
        val rows = bed.episodes.getEpisodesForFeedList(feed.id)
        val after = rows.associate { it.guid to it.id }
        assertEquals(before.getValue("3"), after.getValue("new"))
        assertEquals(before.getValue("1"), after.getValue("1"))
        // Two items share the GUID "2" and have different audio, so each is an episode of its own, with its audio address as ID
        // (the owner's choice of 2026-12-25). Until then the second one was dropped, and the feed showed three.
        val inFeed = rows.filterNot { it.isArchived }
        assertEquals(listOf("a", "b", "c", "twice"), inFeed.map { it.url.substringAfterLast('/').substringBefore('.') }.sorted())
        assertEquals("every episode of the feed is there once", inFeed.size, inFeed.map { it.url }.toSet().size)
        assertEquals("the row that had the shared GUID is no longer in the feed, and nothing was deleted", before.getValue("2"), rows.single { it.isArchived }.id)
    }

    @Test
    fun aRefresh_thatEndsAfterTheAddressWasChanged_storesNothing() = runBlocking {
        serve("/slow", "1" to "a")
        val id = feedDao.upsertFeed(FeedEntity(url = bed.server.url("/slow"), title = "Old"))
        val refresh = async(Dispatchers.IO) { bed.feeds.refreshFeed(id) }
        while (bed.server.requests.none { "slow" in it }) delay(20)
        feedDao.upsertFeed(feedDao.getFeedById(id)!!.copy(url = "https://example.com/edited"))
        refresh.await().getOrThrow()
        assertEquals("Old", feedDao.getFeedById(id)!!.title)
        assertEquals(0, bed.episodes.getEpisodesForFeedList(id).size)
    }
}
