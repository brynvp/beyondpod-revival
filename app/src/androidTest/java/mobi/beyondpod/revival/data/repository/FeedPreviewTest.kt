package mobi.beyondpod.revival.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import mobi.beyondpod.revival.data.local.entity.PlayState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** A preview stores nothing. Only confirming subscribes (P2-16). */
@RunWith(AndroidJUnit4::class)
class FeedPreviewTest {

    private val bed = DownloadTestBed()
    private val url get() = bed.server.url("/feed.rss")

    @Before
    fun serveFeed() {
        bed.server.pages["/feed.rss"] = """<?xml version="1.0"?><rss version="2.0"><channel><title>Preview me</title>
            <item><title>One</title><guid>1</guid><enclosure url="http://example.com/1.mp3" type="audio/mpeg"/></item>
            <item><title>Two</title><guid>2</guid><enclosure url="http://example.com/2.mp3" type="audio/mpeg"/></item>
            </channel></rss>"""
    }

    @After
    fun close() = bed.close()

    private fun rows(table: String): Long =
        bed.db.openHelper.writableDatabase.compileStatement("SELECT COUNT(*) FROM $table").simpleQueryForLong()

    @Test
    fun aPreview_leavesNothingInTheDatabase() = runBlocking {
        val preview = bed.feeds.previewFeed(url).getOrThrow()
        assertEquals("Preview me", preview.feed.title)
        assertEquals(listOf("One", "Two"), preview.episodes.map { it.title })
        assertEquals(0L, rows("feeds"))
        assertEquals(0L, rows("episodes"))
    }

    @Test
    fun confirming_storesTheFeedOnce() = runBlocking {
        val preview = bed.feeds.previewFeed(url).getOrThrow()
        val ids = (1..5).map { async(Dispatchers.IO) { bed.feeds.subscribe(preview).getOrThrow().id } }.awaitAll()
        assertEquals(1, ids.distinct().size)
        assertEquals(1L, rows("feeds"))
        assertEquals(listOf(PlayState.NEW, PlayState.NEW), bed.episodes.getEpisodesForFeedList(ids.first()).map { it.playState })
        assertNotNull(bed.db.feedDao().getFeedById(ids.first()))

        // Previewing it again shows the stored feed, and cancelling that must not unsubscribe
        assertEquals(ids.first(), bed.feeds.previewFeed(url).getOrThrow().feed.id)
        assertEquals(1L, rows("feeds"))
        assertEquals(2L, rows("episodes"))
    }

    @Test
    fun aSubscriptionThatFails_leavesNothingBehind() = runBlocking {
        val preview = bed.feeds.previewFeed(url).getOrThrow()
        bed.db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail BEFORE INSERT ON episodes WHEN NEW.guid = '2' BEGIN SELECT RAISE(ABORT, 'full'); END"
        )
        assertTrue(bed.feeds.subscribe(preview).isFailure)
        assertEquals(0L, rows("feeds"))
        assertEquals(0L, rows("episodes"))
    }

    @Test
    fun searchResults_subscribeDirectly() = runBlocking {
        val feed = bed.feeds.subscribeToFeed(url).getOrThrow()
        assertEquals(2, bed.episodes.getEpisodesForFeedList(feed.id).size)
    }
}
