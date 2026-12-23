package com.wittrplayer.app.service

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.network.hasWorkingInternet
import com.wittrplayer.app.data.repository.TestServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Streaming from a server that is down gives up, and the episode keeps the reason. Uses the real service and database. */
@RunWith(AndroidJUnit4::class)
class PlaybackFailureTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val server = TestServer()
    private lateinit var db: WittrPlayerDatabase
    private lateinit var feed: FeedEntity

    @Before
    fun addAFeed(): Unit = runBlocking {
        db = WittrPlayerDatabase.build(context)
        val new = FeedEntity(url = "https://example.com/failure-test", title = "Failure test")
        feed = new.copy(id = db.feedDao().insertFeed(new))
    }

    @After
    fun cleanUp(): Unit = runBlocking {
        context.startService(PlaybackService.intent(context, PlaybackService.ACTION_STOP_PLAYBACK))
        withTimeout(10_000) { while (PlaybackStateHolder.currentlyPlayingEpisodeId != -1L) delay(100) }
        delay(500)   // the service ends itself, and must not take the next test with it
        db.feedDao().deleteFeed(feed)
        db.queueSnapshotDao().deactivateAllSnapshots()
        db.close()
        server.close()
    }

    private fun assertFails(url: String, reason: String, withinSeconds: Int) {
        val id = runBlocking {
            db.episodeDao().insertEpisodes(listOf(EpisodeEntity(feedId = feed.id, guid = url, title = "Failure test", url = url))).single()
        }
        val start = SystemClock.elapsedRealtime()
        context.startService(PlaybackService.playListIntent(context, NewQueue(listOf(id))))
        var error: String? = null
        while (error == null && SystemClock.elapsedRealtime() - start < withinSeconds * 1_000L) {
            Thread.sleep(200)
            error = runBlocking { db.episodeDao().getEpisodeById(id)!!.playbackError }
        }
        Log.i("PlaybackFailureTest", "$reason after ${SystemClock.elapsedRealtime() - start} ms")
        assertTrue("$reason in $error", reason in error.orEmpty())
        assertFalse(PlaybackStateHolder.isPlaying)
    }

    @Test fun nothingListens() = assertFails(TestServer.deadUrl("/a.mp3"), "cannot be reached", 30)
    /** The link leads to a server that does not exist. The real DNS of the phone says so. */
    @Test fun aServerBehindARedirect_isNamed() {
        assumeTrue(context.hasWorkingInternet())
        server.redirects["/away.mp3"] = 302 to "http://nowhere.invalid/SECRET.mp3"
        assertFails(server.url("/away.mp3"), "Can't find nowhere.invalid. An ad blocker may be blocking it", 40)
    }
    @Test fun notFound() = assertFails(server.url("/missing.mp3"), "error 404", 30)
    @Test fun busy() = assertFails(server.url("/busy.mp3"), "error 503", 30)
    @Test fun hangs() = assertFails(server.url("/hang.mp3"), "does not answer", 60)
}
