package com.wittrplayer.app.service

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.repository.silence
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * A timecode in the notes of an episode plays that episode from there. What was playing keeps the place where it was.
 *
 * Uses the real service and the database of the app, so it replaces the queue on the device.
 */
@RunWith(AndroidJUnit4::class)
class PlayFromTimecodeTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val audio = File(context.cacheDir, "timecode-test.wav")
    private lateinit var db: WittrPlayerDatabase
    private lateinit var feed: FeedEntity
    private var first = 0L
    private var second = 0L

    @Before
    fun addTwoEpisodes(): Unit = runBlocking {
        db = WittrPlayerDatabase.build(context)
        val new = FeedEntity(url = "https://example.com/timecode-test", title = "Timecode test")
        feed = new.copy(id = db.feedDao().insertFeed(new))
        audio.writeBytes(silence(120))
        val ids = db.episodeDao().insertEpisodes((1..2).map {
            EpisodeEntity(
                feedId = feed.id, guid = "timecode-$it", title = "Timecode test $it", url = "https://example.com/timecode-$it.wav",
                downloadState = DownloadStateEnum.DOWNLOADED, localFilePath = audio.path, duration = 120_000
            )
        })
        first = ids[0]
        second = ids[1]
    }

    @After
    fun cleanUp(): Unit = runBlocking {
        context.startService(PlaybackService.intent(context, PlaybackService.ACTION_STOP_PLAYBACK))
        waitUntil("stopped") { PlaybackStateHolder.currentlyPlayingEpisodeId !in setOf(first, second) }
        db.feedDao().deleteFeed(feed)
        db.queueSnapshotDao().deactivateAllSnapshots()
        db.close()
        audio.delete()
    }

    private fun play(episodeId: Long, fromMs: Long? = null) {
        val intent = PlaybackService.playListIntent(context, NewQueue(listOf(episodeId)))
        context.startService(if (fromMs == null) intent else PlaybackService.playFromIntent(intent, fromMs))
        waitUntil("playing $episodeId") { PlaybackStateHolder.isPlaying && PlaybackStateHolder.currentlyPlayingEpisodeId == episodeId }
    }

    private fun position(episodeId: Long) = runBlocking { db.episodeDao().getEpisodeById(episodeId)!!.playPosition }

    private fun assertPosition(what: String, episodeId: Long, from: Long, until: Long) {
        waitUntil("$what: ${position(episodeId)} ms is not between $from and $until") { position(episodeId) in from..until }
    }

    @Test
    fun aTimecode_playsFromThere_andTheOtherEpisodeKeepsItsPlace() {
        play(first)
        Thread.sleep(2_500)

        play(second, fromMs = 60_000)
        assertPosition("the episode that made room", first, 1_500, 15_000)
        Thread.sleep(1_500)

        play(first)   // makes room in turn, which stores where the second one was
        assertPosition("the episode that started at the timecode", second, 60_500, 75_000)
    }

    @Test
    fun aTimecodeOfTheEpisodeInThePlayer_goesThere_alsoWhenItIsPaused() {
        play(first)
        context.startService(PlaybackService.intent(context, PlaybackService.ACTION_TOGGLE_PLAYBACK))
        waitUntil("paused") { !PlaybackStateHolder.isPlaying }

        play(first, fromMs = 90_000)
        Thread.sleep(1_500)
        play(second)
        assertPosition("the episode in the player", first, 90_500, 105_000)
    }

    /** "Stream on Wi-Fi only" asked first. The answer "Stream anyway" starts at the time that was tapped, not where the episode was. */
    @Test
    fun streamAnyway_afterATimecode_startsAtThatTime() {
        val blocked = BlockedStream(second, "Timecode test 2", queueIndex = null, newQueue = NewQueue(listOf(second)), startAtMs = 60_000)
        context.startService(PlaybackService.streamAnywayIntent(context, blocked))
        waitUntil("playing after the answer") { PlaybackStateHolder.isPlaying && PlaybackStateHolder.currentlyPlayingEpisodeId == second }
        Thread.sleep(1_500)
        play(first)
        assertPosition("the episode that was asked about", second, 60_500, 75_000)

        // Without a tapped time the answer asks for none, so the episode goes on where it was
        val plain = PlaybackService.streamAnywayIntent(context, blocked.copy(startAtMs = null))
        assertTrue(plain.extras!!.keySet().none { it.contains("start_at") })
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        repeat(150) { if (condition()) return else Thread.sleep(100) }
        throw AssertionError("Not $what after 15 seconds")
    }
}
