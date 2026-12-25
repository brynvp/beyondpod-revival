package com.wittrplayer.app.service

import android.content.Intent
import android.os.ParcelFileDescriptor
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.repository.silence
import kotlinx.coroutines.runBlocking
import androidx.datastore.preferences.core.edit
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.di.settingsStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Media3 keeps the service in the foreground for ten minutes after playback stops, and starts it again with every update of
 * the notification. The service once answered each start with another update: an endless loop that drained the battery.
 *
 * Uses the real service and the database of the app, so it replaces the queue on the device.
 */
@RunWith(AndroidJUnit4::class)
class PlaybackServiceStartsTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val audio = File(context.cacheDir, "starts-test.wav")
    private lateinit var db: WittrPlayerDatabase
    private lateinit var feed: FeedEntity
    private var episodeId = 0L

    @Before
    fun addAnEpisode(): Unit = runBlocking {
        db = WittrPlayerDatabase.build(context)
        val new = FeedEntity(url = "https://example.com/starts-test", title = "Starts test")
        feed = new.copy(id = db.feedDao().insertFeed(new))
    }

    @After
    fun cleanUp(): Unit = runBlocking {
        context.startService(PlaybackService.intent(context, PlaybackService.ACTION_STOP_PLAYBACK))
        waitUntil("stopped") { !isLoaded() }
        db.feedDao().deleteFeed(feed)
        db.queueSnapshotDao().deactivateAllSnapshots()
        db.close()
        audio.delete()
    }

    @Test
    fun aPausedService_isNotStartedOverAndOver() {
        play(seconds = 60)
        context.startService(PlaybackService.intent(context, PlaybackService.ACTION_TOGGLE_PLAYBACK))
        waitUntil("paused") { !PlaybackStateHolder.isPlaying }
        assertNoMoreStarts()
        assertTrue("the paused episode stays loaded", isLoaded())
    }

    @Test
    fun theEndOfTheQueue_doesNotStartTheServiceOverAndOver() {
        play(seconds = 3)
        waitUntil("finished") { !PlaybackStateHolder.isPlaying }
        Thread.sleep(4_000)   // "Tinkety tonk"
        assertNoMoreStarts()
    }

    @Test
    fun aCommandOfAnotherApp_isIgnored_andDoesNotStartALoop() {
        play(seconds = 60)
        context.startService(PlaybackService.intent(context, PlaybackService.ACTION_TOGGLE_PLAYBACK))
        waitUntil("paused") { !PlaybackStateHolder.isPlaying }

        val forged = Intent(context, PlaybackService::class.java).setAction(PlaybackService.ACTION_TOGGLE_PLAYBACK)
        ContextCompat.startForegroundService(context, forged)   // Android ends the app if the service shows no notification

        assertNoMoreStarts()
        assertFalse(PlaybackStateHolder.isPlaying)
        assertTrue(isLoaded())
    }

    private fun press(key: Int) {
        val event = android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, key)
        context.sendBroadcast(Intent(Intent.ACTION_MEDIA_BUTTON).setClass(context, MediaButtonStart::class.java).putExtra(Intent.EXTRA_KEY_EVENT, event))
    }

    private fun playThenStop() {
        play(seconds = 60)
        context.startService(PlaybackService.intent(context, PlaybackService.ACTION_STOP_PLAYBACK))
        waitUntil("stopped") { !isLoaded() && !PlaybackStateHolder.isPlaying }
        Thread.sleep(1_500)   // the service ends itself
    }

    /** Android sends the button here when the player is not running, because this app played last. */
    @Test
    fun aPlayButtonWhileThePlayerIsNotRunning_continuesTheLastEpisode() {
        playThenStop()
        press(android.view.KeyEvent.KEYCODE_MEDIA_NEXT)   // only "play" may start anything
        Thread.sleep(2_000)
        assertFalse(isLoaded())
        press(android.view.KeyEvent.KEYCODE_MEDIA_PLAY)
        waitUntil("playing again") { PlaybackStateHolder.isPlaying && isLoaded() }
        assertNoMoreStarts()
    }

    @Test
    fun withTheSettingOff_aPlayButtonStartsNothing_andTheAppLives() {
        playThenStop()
        runBlocking { context.settingsStore.edit { it[AppSettings.BUTTON_STARTS_PLAYBACK] = false } }
        try {
            press(android.view.KeyEvent.KEYCODE_MEDIA_PLAY)
            Thread.sleep(12_000)   // Android ends an app whose service was started this way and shows no notification in time
            assertFalse(PlaybackStateHolder.isPlaying)
            assertFalse(isLoaded())
        } finally {
            runBlocking { context.settingsStore.edit { it.remove(AppSettings.BUTTON_STARTS_PLAYBACK) } }
        }
    }

    private fun play(seconds: Int) {
        audio.writeBytes(silence(seconds))
        episodeId = runBlocking {
            db.episodeDao().insertEpisodes(
                listOf(
                    EpisodeEntity(
                        feedId = feed.id, guid = "starts-$seconds", title = "Starts test", url = "https://example.com/starts.wav",
                        downloadState = DownloadStateEnum.DOWNLOADED, localFilePath = audio.path
                    )
                )
            ).single()
        }
        context.startService(PlaybackService.playListIntent(context, NewQueue(listOf(episodeId))))
        waitUntil("playing") { PlaybackStateHolder.isPlaying && isLoaded() }
    }

    private fun isLoaded() = PlaybackStateHolder.currentlyPlayingEpisodeId == episodeId

    private fun assertNoMoreStarts() {
        Thread.sleep(2_000)   // the change itself may start the service a few times
        val before = starts()
        Thread.sleep(3_000)
        assertEquals("starts of the service", before, starts())
    }

    /** How often Android has started the service that runs now. */
    private fun starts(): Int {
        val output = instrumentation.uiAutomation
            .executeShellCommand("dumpsys activity services ${context.packageName}/${PlaybackService::class.java.name}")
        val dump = ParcelFileDescriptor.AutoCloseInputStream(output).bufferedReader().use { it.readText() }
        return Regex("lastStartId=(\\d+)").find(dump)!!.groupValues[1].toInt()
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        repeat(100) { if (condition()) return else Thread.sleep(100) }
        throw AssertionError("Not $what after 10 seconds")
    }
}
