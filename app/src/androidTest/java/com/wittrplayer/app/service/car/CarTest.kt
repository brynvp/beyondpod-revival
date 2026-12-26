package com.wittrplayer.app.service.car

import android.content.ComponentName
import com.wittrplayer.app.data.network.Connection
import com.wittrplayer.app.data.network.currentConnection
import android.os.Bundle
import android.os.ParcelFileDescriptor
import androidx.datastore.preferences.core.edit
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaBrowser
import androidx.media3.session.MediaController
import androidx.media3.session.SessionError
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.util.concurrent.ListenableFuture
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.entity.CategoryEntity
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.repository.silence
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.di.settingsStore
import com.wittrplayer.app.service.MobileDataPrompts
import com.wittrplayer.app.service.PlaybackMessages
import com.wittrplayer.app.service.PlaybackService
import com.wittrplayer.app.service.PlaybackStateHolder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * The app as a car sees it, through the media browser that Android Auto uses: the tabs and their lists, playing an entry, "play ..." by
 * voice, the skip buttons, and an episode that may not stream. Uses the real service and the database of the app, so it replaces the
 * queue on the device.
 */
@RunWith(AndroidJUnit4::class)
class CarTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val settings = context.applicationContext.settingsStore
    private val audio = File(context.cacheDir, "car-test.wav")
    private lateinit var db: WittrPlayerDatabase
    private var categoryId = 0L
    private var feedId = 0L
    private var ids = emptyList<Long>()
    private var browser: MediaBrowser? = null
    private val errors = CopyOnWriteArrayList<String>()
    /** The Wi-Fi of the emulator and what it said about being metered, when the test changed that. */
    private var wifiBefore: Pair<String, String>? = null

    @Before
    fun fill(): Unit = runBlocking {
        db = WittrPlayerDatabase.build(context)
        db.queueSnapshotDao().deactivateAllSnapshots()
        audio.writeBytes(silence(120))
        categoryId = db.categoryDao().addAtEnd(CategoryEntity(name = "Car category"))
        feedId = db.feedDao().upsertFeed(FeedEntity(url = "http://127.0.0.1:1/car", title = "Motorway Stories", primaryCategoryId = categoryId, autoUpdate = false))
        // The first one is not on the phone, the other three are. Dates rise, so the list of the podcast shows the last one first
        ids = db.episodeDao().insertEpisodes((1..4).map { n ->
            EpisodeEntity(
                feedId = feedId, guid = "car-$n", title = if (n == 3) "The Pogmanay special" else "Car episode $n", url = "http://127.0.0.1:1/car-$n.wav",
                pubDate = 1_700_000_000_000L + n * 86_400_000L, duration = 120_000,
                downloadState = if (n == 1) DownloadStateEnum.NOT_DOWNLOADED else DownloadStateEnum.DOWNLOADED, localFilePath = audio.path.takeIf { n > 1 }
            )
        })
        for (id in ids) {
            db.episodeDao().joinMyEpisodes(id, 1)
            db.episodeDao().appendToMyEpisodes(id, false)
        }
        db.episodeDao().reorderMyEpisodes(ids)
        errors.clear()
        PlaybackMessages.message.value = null
    }

    @After
    fun cleanUp(): Unit = runBlocking {
        CarAccess.testCarPackages = emptySet()
        instrumentation.runOnMainSync { browser?.release() }
        wifiBefore?.let { (name, value) -> shell("cmd netpolicy set metered-network $name $value") }
        settings.edit { it.remove(AppSettings.STREAM_ON_WIFI_ONLY) }
        context.startService(PlaybackService.intent(context, PlaybackService.ACTION_STOP_PLAYBACK))
        waitUntil("stopped") { PlaybackStateHolder.currentlyPlayingEpisodeId !in ids }
        db.queueSnapshotDao().deactivateAllSnapshots()
        db.feedDao().getFeedById(feedId)?.let { db.feedDao().deleteFeed(it) }
        db.categoryDao().getAllCategoriesList().filter { it.id == categoryId }.forEach { db.categoryDao().deleteCategory(it) }
        db.close()
        audio.delete()
        MobileDataPrompts.blockedStream.value = null
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes().decodeToString() }

    private fun <T> onMain(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    private fun <T> await(future: () -> ListenableFuture<T>): T = onMain(future).get(15, TimeUnit.SECONDS)

    /** Connects the way a car does. [asCar] false is any other app that Android trusts. */
    private fun connect(asCar: Boolean = true): MediaBrowser {
        CarAccess.testCarPackages = if (asCar) setOf(context.packageName) else emptySet()
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val listener = object : MediaBrowser.Listener {
            override fun onError(controller: MediaController, sessionError: SessionError) { errors += sessionError.message }
        }
        return await { MediaBrowser.Builder(context, token).setListener(listener).buildAsync() }.also { browser = it }
    }

    private fun MediaBrowser.children(parent: String): List<MediaItem> =
        await { getChildren(parent, 0, Int.MAX_VALUE, null) }.also { assertEquals("children of $parent", LibraryResult.RESULT_SUCCESS, it.resultCode) }.value!!

    private fun List<MediaItem>.titles() = map { it.mediaMetadata.title.toString() }

    private fun MediaBrowser.entry(parent: String, title: String): MediaItem =
        children(parent).firstOrNull { it.mediaMetadata.title.toString() == title } ?: throw AssertionError("No “$title” in $parent: ${children(parent).titles()}")

    /** As Android Auto does for a tap on an entry, and for "play ..." by voice. */
    private fun MediaBrowser.ask(item: MediaItem) = onMain {
        setMediaItem(item)
        prepare()
        play()
    }

    private fun playing() = PlaybackStateHolder.currentlyPlayingEpisodeId.takeIf { PlaybackStateHolder.isPlaying }

    private fun waitForPlaying(n: Int) = waitUntil("playing episode $n, not ${ids.indexOf(playing()) + 1}") { playing() == ids[n - 1] }

    private fun upNext(): List<Long> = runBlocking {
        db.queueSnapshotDao().getActiveSnapshotOnce()?.let { db.queueSnapshotDao().getSnapshotItemsList(it.id) }.orEmpty().map { it.episodeId }
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        repeat(150) { if (condition()) return else Thread.sleep(100) }
        throw AssertionError("Not $what after 15 seconds")
    }

    @Test
    fun theTabs_areThoseOfTheApp_andEachListIsInTheAppsOrder() {
        val car = connect()
        val root = await { car.getLibraryRoot(null) }
        assertEquals(LibraryResult.RESULT_SUCCESS, root.resultCode)
        val tabs = car.children(root.value!!.mediaId)
        // No folders with audiobooks here, so no tab for them, and at most four in any case
        assertEquals(listOf("Continue", "My Episodes", "Downloads", "Podcasts"), tabs.titles())
        assertTrue(tabs.all { it.mediaMetadata.isBrowsable == true && it.mediaMetadata.isPlayable == false })

        // My Episodes: in the user's own order
        assertEquals(listOf("Car episode 1", "Car episode 2", "The Pogmanay special", "Car episode 4"), car.children(CarLibrary.MY).titles().filter { "Car" in it || "Pogmanay" in it })
        // Podcasts by category, then the podcast with its newest episode first
        val category = car.entry(CarLibrary.PODCASTS, "Car category")
        val podcast = car.children(category.mediaId).single { it.mediaMetadata.title.toString() == "Motorway Stories" }
        val episodes = car.children(podcast.mediaId)
        assertEquals(listOf("Car episode 4", "The Pogmanay special", "Car episode 2", "Car episode 1"), episodes.titles())
        assertTrue(episodes.all { it.mediaMetadata.isPlayable == true && it.mediaMetadata.isBrowsable == false })
        // Downloads by podcast: only what is on the phone
        val downloads = car.children(car.entry(CarLibrary.DOWNLOADS, "Motorway Stories").mediaId)
        assertEquals(setOf("Car episode 2", "The Pogmanay special", "Car episode 4"), downloads.titles().toSet())
        // Nothing plays yet
        assertEquals(emptyList<String>(), car.children(CarLibrary.CONTINUE).titles())
    }

    @Test
    fun anEntryOfMyEpisodes_plays_andMyEpisodesBecomesUpNext_whichContinueShows() {
        val car = connect()
        car.ask(car.entry(CarLibrary.MY, "Car episode 2"))
        waitForPlaying(2)
        waitUntil("My Episodes is Up next") { upNext().filter { it in ids } == ids }
        // Continue: what plays, then what waits behind it
        waitUntil("Continue shows it") { car.children(CarLibrary.CONTINUE).titles().take(3) == listOf("Car episode 2", "The Pogmanay special", "Car episode 4") }
        // An entry of Continue only moves on in Up next
        car.ask(car.entry(CarLibrary.CONTINUE, "Car episode 4"))
        waitForPlaying(4)
        assertEquals(ids, upNext().filter { it in ids })
    }

    @Test
    fun anEntryOfAPodcast_plays_withWhatFollowsInThePlayOrderOfThePodcast() {
        val car = connect()
        val podcast = car.children(car.entry(CarLibrary.PODCASTS, "Car category").mediaId).single { it.mediaMetadata.title.toString() == "Motorway Stories" }
        car.ask(car.entry(podcast.mediaId, "Car episode 2"))
        waitForPlaying(2)
        // The next newer ones follow, as after a tap in the list of the podcast on the phone
        waitUntil("the newer ones follow") { upNext() == listOf(ids[1], ids[2], ids[3]) }
    }

    @Test
    fun playByVoice_findsAPodcastOrAnEpisodeOfTheLibrary_andSaysSoWhenNothingMatches() {
        val car = connect()
        fun say(words: String) = car.ask(MediaItem.Builder().setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery(words).build()).build())

        say("pogmanay")
        waitForPlaying(3)

        // A podcast: as "Play All" on its screen, which starts with the oldest of its unfinished episodes and goes on to the newest
        runBlocking { db.episodeDao().upsertEpisode(db.episodeDao().getEpisodeById(ids[0])!!.copy(playState = com.wittrplayer.app.data.local.entity.PlayState.PLAYED)) }
        say("Motorway Stories podcast")
        waitForPlaying(2)
        waitUntil("the unfinished ones are Up next") { upNext() == ids.drop(1) }
        val before = playing()

        say("something that is not in the library")
        waitUntil("the car is told") { errors.any { "Nothing in your podcasts matches" in it } }
        Thread.sleep(1_000)
        assertEquals("what played goes on", before, playing())
    }

    /** "Play ... on WittrPlayer", said to the assistant of the phone, opens the app with the words. No car is connected. */
    @Test
    fun playByVoiceOnThePhone_findsTheSame_andSaysInTheAppWhenNothingMatches() {
        context.startService(PlaybackService.playFromSearchIntent(context, "pogmanay"))
        waitForPlaying(3)
        context.startService(PlaybackService.playFromSearchIntent(context, "something that is not in the library"))
        waitUntil("the app says so") { PlaybackMessages.message.value?.contains("Nothing in your podcasts matches") == true }
        assertEquals(ids[2], playing())
    }

    @Test
    fun theSkipButtons_skipByTheAmountsOfTheApp() {
        val car = connect()
        assertEquals(listOf("Skip back 10 seconds", "Skip forward 30 seconds"), onMain { car.mediaButtonPreferences.map { it.displayName.toString() } })
        car.ask(car.entry(CarLibrary.MY, "Car episode 2"))
        waitForPlaying(2)
        val start = onMain { car.currentPosition }
        await { car.sendCustomCommand(CarAccess.SKIP_FORWARD, Bundle.EMPTY) }
        waitUntil("30 seconds on") { onMain { car.currentPosition } in start + 29_000..start + 40_000 }
        await { car.sendCustomCommand(CarAccess.SKIP_BACK, Bundle.EMPTY) }
        waitUntil("10 seconds back") { onMain { car.currentPosition } in start + 19_000..start + 30_000 }
        // Pause and play, as the buttons of the car
        onMain { car.pause() }
        waitUntil("paused") { !PlaybackStateHolder.isPlaying }
        onMain { car.play() }
        waitForPlaying(2)
    }

    @Test
    fun anEpisodeThatMayNotStream_isNamedOnTheCarScreen_andTheNextOnePlays_withoutAQuestionOnThePhone() {
        runBlocking { settings.edit { it[AppSettings.STREAM_ON_WIFI_ONLY] = true } }
        if (context.currentConnection() != Connection.METERED) {
            // "AndroidWifi;none": the name of the network and whether the user called it metered
            val wifi = shell("cmd netpolicy list wifi-networks").lineSequence().map { it.trim() }.firstOrNull { ';' in it }
            if (wifi != null) {
                wifiBefore = wifi.substringBefore(';') to wifi.substringAfter(';')
                shell("cmd netpolicy set metered-network ${wifi.substringBefore(';')} true")
                repeat(50) { if (context.currentConnection() != Connection.METERED) Thread.sleep(100) }
            }
        }
        // As the app sees it. Up to Android 11 the emulator's Wi-Fi stays free of charge for apps whatever the shell says, so there
        // this test cannot run
        assumeTrue("this device has no connection that can be made metered", context.currentConnection() == Connection.METERED)

        val car = connect()
        car.ask(car.entry(CarLibrary.MY, "Car episode 1"))   // not on the phone
        waitUntil("the car is told why, not $errors") { errors.any { "“Car episode 1” is not downloaded, and streaming is set to Wi-Fi only." in it && "Playing the next episode." in it } }
        waitForPlaying(2)
        assertNull("nothing asks on the phone", MobileDataPrompts.blockedStream.value)
        assertEquals(ids, upNext().filter { it in ids })
    }

    @Test
    fun whatIsNoCar_cannotLookThroughTheLibrary_orAskForAnEpisode() {
        val other = connect(asCar = false)
        assertFalse(onMain { other.isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM) || other.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS) })
        assertTrue(onMain { other.isCommandAvailable(Player.COMMAND_PLAY_PAUSE) })
        val root = runCatching { await { other.getLibraryRoot(null) } }
        assertTrue("$root", root.isFailure || root.getOrNull()?.resultCode != LibraryResult.RESULT_SUCCESS)
        assertEquals(true, runBlocking { settings.data.first()[AppSettings.STREAM_ON_WIFI_ONLY] } != true)
    }
}
