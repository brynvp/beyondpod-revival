package com.wittrplayer.app.ui

import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.datastore.preferences.core.edit
import com.wittrplayer.app.AppShell
import com.wittrplayer.app.MainActivity
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.repository.silence
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.data.settings.MiniPlayerSize
import com.wittrplayer.app.service.NewQueue
import com.wittrplayer.app.service.PlaybackService
import com.wittrplayer.app.service.PlaybackStateHolder
import com.wittrplayer.app.service.StopWhenClosed
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.ui.theme.WittrPlayerTheme
import com.wittrplayer.app.widget.FeedListWidgetFactory
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import java.io.File

/**
 * The real app with a podcast of twelve downloaded episodes in My Episodes, for the tests of the mini player. They use the real
 * service, settings and database, so they replace the queue on the device.
 */
abstract class PlayingApp {

    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    protected val db: WittrPlayerDatabase by lazy {
        val dao = EntryPointAccessors.fromApplication(compose.activity, FeedListWidgetFactory.Dependencies::class.java).episodeDao
        dao.javaClass.getDeclaredField("__db").apply { isAccessible = true }.get(dao) as WittrPlayerDatabase
    }
    protected val settings by lazy { EntryPointAccessors.fromApplication(compose.activity.applicationContext, StopWhenClosed.Settings::class.java).dataStore }
    protected val screen = MutableStateFlow<Screen?>(null)
    protected var fontScale by mutableFloatStateOf(1f)
    protected var isDark by mutableStateOf(false)
    protected var feedId = 0L
    protected var ids = emptyList<Long>()
    private lateinit var folder: File

    protected val first get() = ids.first()

    @Before
    fun fill() = runBlocking {
        feedId = db.feedDao().upsertFeed(FeedEntity(url = "http://127.0.0.1:1/player", title = "Player podcast", autoUpdate = false))
        folder = File(compose.activity.getExternalFilesDir(null), "podcasts/$feedId").apply { mkdirs() }
        val file = File(folder, "episode.wav").apply { writeBytes(silence(120)) }
        ids = db.episodeDao().insertEpisodes((1..12).map { n ->
            EpisodeEntity(
                feedId = feedId, guid = "g$n", title = "Player episode $n", url = "http://127.0.0.1:1/$n.wav", pubDate = 1_700_000_000_000L - n, duration = 120_000,
                downloadState = DownloadStateEnum.DOWNLOADED, localFilePath = file.path
            )
        })
        for (id in ids) {
            db.episodeDao().joinMyEpisodes(id, 1)
            db.episodeDao().appendToMyEpisodes(id, false)
        }
        db.episodeDao().reorderMyEpisodes(ids)   // at the top, whatever an emulator has in the list already
        settings.edit { it.remove(AppSettings.FLOATING_MINI_PLAYER); it.remove(AppSettings.MINI_PLAYER_SIZE) }
        // The app itself, without the welcome of a new installation
        compose.runOnUiThread {
            compose.activity.setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) { WittrPlayerTheme(isDark) { AppShell(screen) } }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Player episode 1")).fetchSemanticsNodes().isNotEmpty() }
        root()
        Unit
    }

    @After
    fun remove() = runBlocking {
        compose.activity.startService(PlaybackService.intent(compose.activity, PlaybackService.ACTION_STOP_PLAYBACK))
        repeat(100) { if (PlaybackStateHolder.currentlyPlayingEpisodeId in ids) Thread.sleep(100) }
        settings.edit { it.remove(AppSettings.FLOATING_MINI_PLAYER); it.remove(AppSettings.MINI_PLAYER_SIZE) }
        db.queueSnapshotDao().deactivateAllSnapshots()
        db.feedDao().getFeedById(feedId)?.let { db.feedDao().deleteFeed(it) }
        folder.deleteRecursively()
        Unit
    }

    protected fun isLoaded(id: Long = first) = PlaybackStateHolder.currentlyPlayingEpisodeId == id
    protected fun isPlaying(id: Long = first) = PlaybackStateHolder.isPlaying && isLoaded(id)

    /** Plays the first episode with all twelve as Up next, and waits until the mini player is there. */
    protected fun play() {
        compose.activity.startService(PlaybackService.playListIntent(compose.activity, NewQueue(ids)))
        compose.waitUntil("it plays", 15_000) { isPlaying() }
        waitForPlayer()
    }

    protected fun pause() {
        compose.activity.startService(PlaybackService.intent(compose.activity, PlaybackService.ACTION_TOGGLE_PLAYBACK))
        compose.waitUntil("it is paused", 10_000) { !PlaybackStateHolder.isPlaying }
    }

    protected fun hasPlayer(): Boolean = compose.onAllNodesWithTag("mini_player").let { nodes ->
        nodes.fetchSemanticsNodes().indices.any { nodes[it].isDisplayed() }
    }

    /** Until the mini player has come up and stands still. */
    protected fun waitForPlayer() {
        compose.waitUntil("the mini player is there", 10_000) { hasPlayer() }
        var last: Rect? = null
        compose.waitUntil("the mini player stands still", 10_000) {
            val now = player()
            (now == last).also { last = now; if (!it) Thread.sleep(100) }
        }
    }

    protected fun waitUntilClosed() {
        compose.waitUntil("the player is closed", 10_000) { !isLoaded() && !PlaybackStateHolder.isPlaying && !hasPlayer() }
        runBlocking { PlaybackStateHolder.savingPosition?.join() }
    }

    /** The screen of the app. A dialog or a menu is a window of its own, and no test here expects one: say what it is. */
    protected fun root(): Rect {
        // On a device that had the app before, the first start offers access to its earlier backups
        if (isShown("Earlier backups")) tap("Not now")
        val roots = compose.onAllNodes(isRoot())
        val all = roots.fetchSemanticsNodes()
        if (all.size > 1) throw AssertionError("A window is open over the app:\n" + roots[1].printToString(maxDepth = 12))
        return all.single().boundsInRoot
    }

    protected fun player(): Rect = compose.onNodeWithTag("mini_player").fetchSemanticsNode().boundsInRoot

    protected fun setLook(floating: Boolean, size: MiniPlayerSize = MiniPlayerSize.LARGE) {
        runBlocking { settings.edit { it[AppSettings.FLOATING_MINI_PLAYER] = floating; it[AppSettings.MINI_PLAYER_SIZE] = size.name } }
        compose.waitForIdle()
    }

    protected fun isShown(text: String) = compose.onAllNodes(hasText(text)).let { nodes -> nodes.fetchSemanticsNodes().indices.any { nodes[it].isDisplayed() } }

    protected fun shownCount(description: String) = compose.onAllNodes(hasContentDescription(description, substring = true)).let { nodes ->
        nodes.fetchSemanticsNodes().indices.count { nodes[it].isDisplayed() }
    }

    protected fun tap(text: String) = compose.onAllNodes(hasText(text)).let { nodes ->
        compose.waitUntil("$text is shown", 10_000) { isShown(text) }
        nodes[nodes.fetchSemanticsNodes().indices.first { nodes[it].isDisplayed() }].performClick()
        compose.waitForIdle()
    }

    protected fun tapDescription(description: String) = compose.onAllNodes(hasContentDescription(description, substring = true)).let { nodes ->
        compose.waitUntil("$description is shown", 10_000) { shownCount(description) > 0 }
        nodes[nodes.fetchSemanticsNodes().indices.first { nodes[it].isDisplayed() }].performClick()
        compose.waitForIdle()
    }

    protected fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    protected fun upNext(): List<Long> = runBlocking {
        db.queueSnapshotDao().getActiveSnapshotOnce()?.let { snapshot -> db.queueSnapshotDao().getSnapshotItemsList(snapshot.id).map { it.episodeId } }.orEmpty()
    }

    protected fun savedPosition(id: Long = first): Long = runBlocking { db.episodeDao().getEpisodeById(id)!!.playPosition }
}
