package com.wittrplayer.app.data.repository

import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.gson.Gson
import com.wittrplayer.app.MainActivity
import com.wittrplayer.app.data.network.SubscribeLink
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Links reach the app, and lead to a preview that stores nothing. */
@RunWith(AndroidJUnit4::class)
class SubscribeLinkTest {

    private val bed = DownloadTestBed()
    private val directory = PodcastSearchRepository(OkHttpClient(), Gson()).apply { lookupUrl = bed.server.url("/lookup") }
    private val opener = SubscribeLinkOpener(bed.feeds, directory)
    private val url get() = bed.server.url("/feed.rss")

    @Before
    fun serveFeed() {
        bed.server.pages["/feed.rss"] = """<?xml version="1.0"?><rss version="2.0"><channel><title>Linked</title></channel></rss>"""
    }

    @After
    fun close() = bed.close()

    private fun opensTheApp(intent: Intent): Boolean =
        bed.context.packageManager.queryIntentActivities(intent.setPackage(bed.context.packageName), 0)
            .any { it.activityInfo.name == MainActivity::class.java.name }

    private fun view(link: String, type: String? = null) =
        Intent(Intent.ACTION_VIEW).addCategory(Intent.CATEGORY_BROWSABLE).setDataAndType(Uri.parse(link), type)

    private suspend fun assertPreviews(link: String) {
        assertEquals(link, "Linked", opener.preview(link).getOrThrow().feed.title)
        assertTrue(bed.db.feedDao().getAllFeedsList().isEmpty())
    }

    @Test
    fun everyKindOfLink_opensTheApp() {
        SubscribeLink.PODCAST_SCHEMES.forEach { assertTrue(it, opensTheApp(view("$it://example.com/feed"))) }
        for (link in listOf(
            "https://example.com/feed", "https://example.com/show/feed/", "https://example.com/a/b/rss", "https://example.com/a/v1.2.show.rss", "http://example.com/a.rss", "https://example.com/v1.2/show.xml",
            "https://podcasts.apple.com/gb/podcast/x/id1", "https://subscribeonandroid.com/example.com/f"
        )) assertTrue(link, opensTheApp(view(link)))
        assertTrue(opensTheApp(view("https://example.com/show?id=1", "application/rss+xml")))
        assertTrue(opensTheApp(Intent(Intent.ACTION_SEND).setType("text/plain")))
        assertTrue("other web pages stay with the browser", !opensTheApp(view("https://example.com/news")))
    }

    @Test
    fun podcastSchemes_fallBackToHttp() = runBlocking {
        for (scheme in SubscribeLink.PODCAST_SCHEMES) assertPreviews(url.replace("http://", "$scheme://"))
    }

    @Test
    fun sharedText_isPreviewed() = runBlocking { assertPreviews("Listen to this\n$url") }

    @Test
    fun anAppleLink_isLookedUp() = runBlocking {
        bed.server.pages["/lookup?id=42&entity=podcast"] = """{"resultCount":1,"results":[{"trackName":"x","feedUrl":"$url"}]}"""
        assertPreviews("https://podcasts.apple.com/gb/podcast/x/id42?i=7")
    }

    @Test
    fun aPodcastWithoutAFeed_saysSo() = runBlocking {
        bed.server.pages["/lookup?id=43&entity=podcast"] = """{"resultCount":0,"results":[]}"""
        val problem = opener.preview("https://podcasts.apple.com/podcast/id43").exceptionOrNull()?.message.orEmpty()
        assertTrue(problem, problem.startsWith("Apple Podcasts gives no feed"))
    }
}
