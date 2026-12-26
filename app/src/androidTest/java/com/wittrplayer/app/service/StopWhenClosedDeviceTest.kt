package com.wittrplayer.app.service

import android.app.ActivityManager
import android.content.Intent
import androidx.datastore.preferences.core.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wittrplayer.app.MainActivity
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.repository.silence
import com.wittrplayer.app.data.settings.AppSettings
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * "Stop playing when I close the app": swiping the app away from the recent apps stops the player, saves the position and keeps Up next.
 * Without the setting, playback goes on as before.
 *
 * Uses the real service, the settings and the database of the app, so it replaces the queue on the device.
 */
@RunWith(AndroidJUnit4::class)
class StopWhenClosedDeviceTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val settings = EntryPointAccessors.fromApplication(context.applicationContext, StopWhenClosed.Settings::class.java).dataStore
    private val audio = File(context.cacheDir, "close-test.wav")
    private lateinit var db: WittrPlayerDatabase
    private lateinit var feed: FeedEntity
    private var episodeId = 0L

    @Before
    fun addAnEpisode(): Unit = runBlocking {
        db = WittrPlayerDatabase.build(context)
        val new = FeedEntity(url = "https://example.com/close-test", title = "Close test")
        feed = new.copy(id = db.feedDao().insertFeed(new))
        audio.writeBytes(silence(120))
        episodeId = db.episodeDao().insertEpisodes(listOf(EpisodeEntity(
            feedId = feed.id, guid = "close", title = "Close test", url = "https://example.com/close.wav",
            downloadState = DownloadStateEnum.DOWNLOADED, localFilePath = audio.path, duration = 120_000
        ))).single()
    }

    @After
    fun cleanUp(): Unit = runBlocking {
        settings.edit { it.remove(AppSettings.STOP_WHEN_CLOSED); it.remove(AppSettings.FLOATING_MINI_PLAYER) }
        context.startService(PlaybackService.intent(context, PlaybackService.ACTION_STOP_PLAYBACK))
        waitUntil("stopped") { !isLoaded() }
        db.feedDao().deleteFeed(feed)
        db.queueSnapshotDao().deactivateAllSnapshots()
        db.close()
        audio.delete()
    }

    private fun isLoaded() = PlaybackStateHolder.currentlyPlayingEpisodeId == episodeId

    /** Opens the app, plays, and swipes the app away as the recent apps screen does. */
    private fun playAndCloseTheApp() {
        instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        context.startService(PlaybackService.playListIntent(context, NewQueue(listOf(episodeId))))
        waitUntil("playing") { PlaybackStateHolder.isPlaying && isLoaded() }
        Thread.sleep(2_500)
        val tasks = context.getSystemService(ActivityManager::class.java).appTasks
        assertTrue("the app has a task to close", tasks.isNotEmpty())
        tasks.forEach { it.finishAndRemoveTask() }
    }

    @Test
    fun withTheSetting_closingTheApp_stopsThePlayer_savesThePosition_andKeepsUpNext() {
        runBlocking { settings.edit { it[AppSettings.STOP_WHEN_CLOSED] = true } }
        Thread.sleep(500)   // the service reads the setting as it changes
        playAndCloseTheApp()

        waitUntil("stopped") { !PlaybackStateHolder.isPlaying && !isLoaded() }
        runBlocking {
            // The service says "stopped" at once and stores the position behind that, see PlaybackStateHolder.savingPosition. Reading
            // before that write is through found the old position: on a busy machine, once in a while
            PlaybackStateHolder.savingPosition?.join()
            val saved = db.episodeDao().getEpisodeById(episodeId)!!.playPosition
            assertTrue("the position is saved, not $saved", saved >= 1_500)
            val snapshot = db.queueSnapshotDao().getActiveSnapshotOnce()!!
            assertEquals("Up next stays", listOf(episodeId), db.queueSnapshotDao().getSnapshotItemsList(snapshot.id).map { it.episodeId })
        }
    }

    /** The look of the mini player changes nothing about it. */
    @Test
    fun withTheSetting_andTheFloatingMiniPlayer_closingTheApp_stopsThePlayerToo() {
        runBlocking { settings.edit { it[AppSettings.STOP_WHEN_CLOSED] = true; it[AppSettings.FLOATING_MINI_PLAYER] = true } }
        Thread.sleep(500)
        playAndCloseTheApp()

        waitUntil("stopped") { !PlaybackStateHolder.isPlaying && !isLoaded() }
        runBlocking {
            PlaybackStateHolder.savingPosition?.join()
            val saved = db.episodeDao().getEpisodeById(episodeId)!!.playPosition
            assertTrue("the position is saved, not $saved", saved >= 1_500)
            val snapshot = db.queueSnapshotDao().getActiveSnapshotOnce()!!
            assertEquals("Up next stays", listOf(episodeId), db.queueSnapshotDao().getSnapshotItemsList(snapshot.id).map { it.episodeId })
        }
    }

    @Test
    fun withoutTheSetting_andTheFloatingMiniPlayer_closingTheApp_leavesThePlayerPlaying() {
        runBlocking { settings.edit { it[AppSettings.FLOATING_MINI_PLAYER] = true } }
        playAndCloseTheApp()
        Thread.sleep(3_000)
        assertTrue("still playing", PlaybackStateHolder.isPlaying && isLoaded())
    }

    @Test
    fun withoutTheSetting_closingTheApp_leavesThePlayerPlaying() {
        playAndCloseTheApp()
        Thread.sleep(3_000)
        assertTrue("still playing", PlaybackStateHolder.isPlaying && isLoaded())
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        repeat(150) { if (condition()) return else Thread.sleep(100) }
        throw AssertionError("Not $what after 15 seconds")
    }
}
