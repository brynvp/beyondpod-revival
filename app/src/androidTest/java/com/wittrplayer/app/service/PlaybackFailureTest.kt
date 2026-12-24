package com.wittrplayer.app.service

import org.junit.Assert.assertEquals
import com.wittrplayer.app.data.network.USER_AGENT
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
    /** A stream goes the way a download goes: with the app's name, and through redirects. */
    @Test fun aStream_namesTheApp_andFollowsARedirect() {
        server.redirects["/moved.mp3"] = 301 to server.url("/missing-there.mp3")
        assertFails(server.url("/moved.mp3"), "error 404", 30)
        assertEquals(USER_AGENT, server.userAgents["/moved.mp3"])
        assertEquals(USER_AGENT, server.userAgents["/missing-there.mp3"])
    }

    /** Half a minute of silence as a WAV file, which every phone plays. */
    private fun silence(): ByteArray {
        val seconds = 30; val rate = 8_000
        val header = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + seconds * rate).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(rate).putInt(rate).putShort(1).putShort(8)
            .put("data".toByteArray()).putInt(seconds * rate)
        return header.array() + ByteArray(seconds * rate) { 128.toByte() }
    }

    @Test fun aStreamBehindRedirects_plays() {
        server.rawPages["/sound.wav"] = silence()
        server.redirects["/first.wav"] = 302 to server.url("/second.wav")
        server.redirects["/second.wav"] = 301 to server.url("/sound.wav")
        val url = server.url("/first.wav")
        val id = runBlocking {
            db.episodeDao().insertEpisodes(listOf(EpisodeEntity(feedId = feed.id, guid = url, title = "Stream test", url = url))).single()
        }
        context.startService(PlaybackService.playListIntent(context, NewQueue(listOf(id))))
        runBlocking { withTimeout(30_000) { while (!PlaybackStateHolder.isPlaying) delay(100) } }
        assertEquals(id, PlaybackStateHolder.currentlyPlayingEpisodeId)
        assertEquals(null, runBlocking { db.episodeDao().getEpisodeById(id)!!.playbackError })
        assertEquals(USER_AGENT, server.userAgents["/sound.wav"])
    }

    @Test fun notFound() = assertFails(server.url("/missing.mp3"), "error 404", 30)
    @Test fun busy() = assertFails(server.url("/busy.mp3"), "error 503", 30)
    @Test fun hangs() = assertFails(server.url("/hang.mp3"), "does not answer", 60)
}
