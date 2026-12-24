package com.wittrplayer.app.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wittrplayer.app.data.network.FeedHttpException
import com.wittrplayer.app.data.network.NotAFeedException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Every feed that loads with another client must load in the app, also when many are fetched at once. */
@RunWith(AndroidJUnit4::class)
class FeedFetchTest {

    private val bed = DownloadTestBed()
    private val fetcher = bed.feeds.fetcher.apply { patienceMs = listOf(1_000, 1_000, 1_000) }

    private fun feed(title: String) = """<?xml version="1.0"?><rss version="2.0"><channel><title>$title</title>
        <item><title>One</title><guid>1</guid><enclosure url="http://example.com/1.mp3" type="audio/mpeg"/></item></channel></rss>"""

    @Before
    fun serve() = listOf("/picky", "/a", "/elsewhere").forEach { bed.server.pages[it] = feed(it) }

    @After
    fun close() = bed.close()

    private suspend fun titleAt(path: String) = fetcher.fetch(bed.server.url(path)).parsed.title

    @Test
    fun aServerThatRefusesANameAndAVersion_acceptsTheApp() = runBlocking { assertEquals("/picky", titleAt("/picky")) }

    @Test
    fun fortyFeedsAtOnce_loadAlthoughTheServerLeavesRequestsUnanswered() = runBlocking {
        val paths = (1..40).map { if (it % 3 == 0) "/flaky$it" else "/feed$it" }
        paths.forEach { bed.server.pages[it] = feed(it) }
        assertEquals(paths, paths.map { async(Dispatchers.IO) { titleAt(it) } }.awaitAll())
    }

    @Test
    fun redirects_ofEveryKind_areFollowed() = runBlocking {
        listOf(301, 302, 303, 307, 308).forEach { status ->
            bed.server.redirects["/r$status"] = status to bed.server.url("/elsewhere")
            assertEquals("/elsewhere", titleAt("/r$status"))
        }
    }

    @Test
    fun whatIsNoFeed_saysSo_andIsNotAskedForAgain() = runBlocking {
        bed.server.pages["/other.xml"] = "<?xml version=\"1.0\"?><catalogue><book/></catalogue>"
        bed.server.pages["/broken"] = "no feed"
        suspend fun problem(path: String) = runCatching { titleAt(path) }.exceptionOrNull()
        assertTrue((problem("/webpage") as NotAFeedException).isWebPage)
        assertTrue(problem("/other.xml") is NotAFeedException)
        assertTrue(problem("/broken") is NotAFeedException)
        assertEquals(404, (problem("/missing") as FeedHttpException).code)
        assertEquals(4, bed.server.requests.size)
        assertEquals(503, (problem("/busy") as FeedHttpException).code)
        assertEquals(7, bed.server.requests.size)
    }

    @Test
    fun whiteSpaceBeforeTheFeed_andAnEncodingThatAndroidDoesNotKnow_areRead() = runBlocking {
        bed.server.pages["/space"] = "\n\r\n  \t" + feed("Leading space")
        assertEquals("Leading space", titleAt("/space"))
        bed.server.pages["/mark"] = "\uFEFF\n" + feed("Marked")
        assertEquals("Marked", titleAt("/mark"))
        val text = feed("Café Zürich – naïve").replace("<?xml version=\"1.0\"?>", "<?xml version=\"1.0\" encoding=\"windows-1252\"?>")
        bed.server.rawPages["/windows"] = text.toByteArray(java.nio.charset.Charset.forName("windows-1252"))
        assertEquals("Café Zürich – naïve", titleAt("/windows"))
        bed.server.rawPages["/sixteen"] = feed("Sixteen – bits").toByteArray(Charsets.UTF_16)
        assertEquals("Sixteen – bits", titleAt("/sixteen"))
    }

    @Test
    fun theAddressOfAnEpisode_isNoFeed_andIsNotReadToTheEnd() = runBlocking {
        val problem = runCatching { titleAt("/crawl-episode.mp3") }.exceptionOrNull()
        assertTrue(problem.toString(), problem is NotAFeedException && !problem.isWebPage)
        assertTrue("stopped after ${bed.server.sent["/crawl-episode.mp3"]} bytes", bed.server.sent.getValue("/crawl-episode.mp3") < 16_384)
    }

    @Test
    fun aFetchThatNobodyWaitsForAnyMore_stops() = runBlocking {
        fetcher.patienceMs = listOf(30_000)
        val started = System.currentTimeMillis()
        assertEquals(null, withTimeoutOrNull(500) { titleAt("/hang-feed") })
        assertTrue("took ${System.currentTimeMillis() - started} ms", System.currentTimeMillis() - started < 5_000)
    }
}
