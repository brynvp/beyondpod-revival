package com.wittrplayer.app.ui

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.wittrplayer.app.AppShell
import com.wittrplayer.app.MainActivity
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.entity.CategoryEntity
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.EpisodeFilter
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.SmartPlaylistEntity
import com.wittrplayer.app.data.repository.silence
import com.wittrplayer.app.service.NewQueue
import com.wittrplayer.app.service.PlaybackService
import com.wittrplayer.app.service.PlaybackStateHolder
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.ui.theme.WittrPlayerTheme
import com.wittrplayer.app.widget.FeedListWidgetFactory
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * No label, button or tab breaks a word in the middle, on a narrow phone with the text of Android at 130%, 150% and 200%. On the owner's
 * phone "Downloads" once stood in the right panel as "Download" with the "s" alone below it.
 */
class LargeTextTest {

    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val db: WittrPlayerDatabase by lazy {
        val dao = EntryPointAccessors.fromApplication(compose.activity, FeedListWidgetFactory.Dependencies::class.java).episodeDao
        dao.javaClass.getDeclaredField("__db").apply { isAccessible = true }.get(dao) as WittrPlayerDatabase
    }
    private val screen = MutableStateFlow<Screen?>(null)
    private var fontScale by mutableFloatStateOf(1f)
    private var feedId = 0L
    private var categoryId = 0L
    private var playlistId = 0L
    private lateinit var folder: File
    private val found = mutableListOf<String>()
    private var playing = 0L

    @Before
    fun fill() = runBlocking {
        categoryId = db.categoryDao().addAtEnd(CategoryEntity(name = "Large category"))
        // With a filter and a link for support, so that the screen of the podcast shows both
        feedId = db.feedDao().upsertFeed(FeedEntity(
            url = "http://127.0.0.1:1/large", title = "Large podcast", primaryCategoryId = categoryId, autoUpdate = false,
            episodeFilter = EpisodeFilter.UNPLAYED, fundingUrl = "https://example.com/support", fundingText = "Support the programme with a membership"
        ))
        folder = File(compose.activity.getExternalFilesDir(null), "podcasts/$feedId").apply { mkdirs() }
        val ids = db.episodeDao().insertEpisodes((1..3).map { n ->
            val file = File(folder, "$n.wav").apply { writeBytes(silence(120)) }
            EpisodeEntity(
                feedId = feedId, guid = "g$n", title = "Large episode $n", url = "http://127.0.0.1:1/$n.wav", pubDate = 1_000_000L * n, duration = 120_000,
                description = "What this episode is about, in a sentence or two.",
                downloadState = if (n == 3) DownloadStateEnum.FAILED else DownloadStateEnum.DOWNLOADED, localFilePath = file.path.takeIf { n < 3 }
            )
        })
        for (id in ids) {
            db.episodeDao().joinMyEpisodes(id, 1)
            db.episodeDao().appendToMyEpisodes(id, false)
        }
        playing = ids.first()
        playlistId = db.smartPlaylistDao().upsertPlaylist(SmartPlaylistEntity(name = "Large playlist", sortOrder = 99))
        compose.runOnUiThread {
            compose.activity.setContent {
                val density = LocalDensity.current
                // As narrow as the smallest phones, whatever the device of the test
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.width(320.dp).fillMaxHeight()) {
                        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) { WittrPlayerTheme { AppShell(screen) } }
                    }
                }
            }
        }
    }

    @After
    fun remove() = runBlocking {
        compose.activity.startService(PlaybackService.intent(compose.activity, PlaybackService.ACTION_STOP_PLAYBACK))
        repeat(100) { if (PlaybackStateHolder.currentlyPlayingEpisodeId == playing) Thread.sleep(100) }
        db.queueSnapshotDao().deactivateAllSnapshots()
        db.feedDao().getFeedById(feedId)?.let { db.feedDao().deleteFeed(it) }
        db.categoryDao().getAllCategoriesList().filter { it.id == categoryId }.forEach { db.categoryDao().deleteCategory(it) }
        db.smartPlaylistDao().getPlaylistById(playlistId)?.let { db.smartPlaylistDao().deletePlaylist(it) }
        folder.deleteRecursively()
        Unit
    }

    private fun isShown(text: String) = compose.onAllNodes(hasText(text)).let { nodes -> nodes.fetchSemanticsNodes().indices.any { nodes[it].isDisplayed() } }

    private fun shownCount(description: String) = compose.onAllNodes(hasContentDescription(description, substring = true)).let { nodes ->
        nodes.fetchSemanticsNodes().indices.count { nodes[it].isDisplayed() }
    }

    /** Scrolls to it when it is further down a list. */
    private fun find(text: String) = compose.waitUntil("$text is shown", 10_000) {
        isShown(text) || compose.onAllNodes(hasScrollToNodeAction()).let { lists ->
            lists.fetchSemanticsNodes().indices.forEach { runCatching { lists[it].performScrollToNode(hasText(text)) } }
            isShown(text)
        }
    }

    private fun tap(text: String) = compose.onAllNodes(hasText(text)).let { nodes ->
        find(text)
        nodes[nodes.fetchSemanticsNodes().indices.first { nodes[it].isDisplayed() }].performClick()
        compose.waitForIdle()
    }

    private fun tapDescription(description: String) = compose.onAllNodes(hasContentDescription(description, substring = true)).let { nodes ->
        compose.waitUntil("$description is shown", 10_000) { shownCount(description) > 0 }
        nodes[nodes.fetchSemanticsNodes().indices.first { nodes[it].isDisplayed() }].performClick()
        compose.waitForIdle()
    }

    /** Looks at what is on screen, and at the rest of everything that scrolls. */
    private fun look(where: String) {
        compose.waitForIdle()
        fun note() = compose.brokenWords().forEach { found += "${(fontScale * 100).toInt()}% $where: $it" }
        note()
        val lists = compose.onAllNodes(hasScrollAction())
        for (index in lists.fetchSemanticsNodes().indices) repeat(12) {
            val node = runCatching { lists[index].fetchSemanticsNode() }.getOrNull() ?: return@repeat
            if (!node.layoutInfo.isPlaced || node.config.getOrNull(SemanticsActions.ScrollBy) == null) return@repeat
            runCatching { lists[index].performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, node.size.height * 0.8f) } }
            compose.waitForIdle()
            note()
        }
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /** A menu is a window of its own, which the Back of the activity does not reach. */
    private fun closeMenu() {
        androidx.test.espresso.Espresso.pressBack()
        compose.waitForIdle()
    }

    private fun open(destination: Screen, title: String) {
        compose.runOnIdle { screen.value = destination }
        compose.waitUntil("$title is open", 10_000) { isShown(title) && shownCount("Back") == 1 }
        look(title)
    }

    @Test
    fun noWordBreaksInTheMiddle_at130_150And200Percent() {
        compose.waitUntil(10_000) { shownCount("Podcasts") == 1 }
        // Something plays, so that the mini player and the player are there
        compose.activity.startService(PlaybackService.playListIntent(compose.activity, NewQueue(listOf(playing))))
        compose.waitUntil("it plays", 15_000) { PlaybackStateHolder.isPlaying && PlaybackStateHolder.currentlyPlayingEpisodeId == playing }
        for (scale in listOf(1.3f, 1.5f, 2f)) {
            compose.runOnIdle { fontScale = scale }
            compose.waitUntil("My Episodes at $scale", 10_000) { shownCount("Podcasts") == 1 }
            find("Large episode 1")
            look("My Episodes")
            tapDescription("Menu")
            look("the menu of My Episodes")
            tap("Reorder")
            look("My Episodes while reordering")
            tap("Done")
            tapDescription("More options")
            tap("Select")
            look("My Episodes while selecting")
            tapDescription("Actions for the selected episodes")
            look("the actions for selected episodes")
            closeMenu()
            back()
            compose.waitUntil("selecting is over", 10_000) { shownCount("Podcasts") == 1 }

            compose.runOnIdle { screen.value = Screen.FullPlayer }
            compose.waitUntil("the player is open", 10_000) { isShown("Now playing") }
            look("the player")
            back()
            compose.waitUntil("the player is closed", 10_000) { !isShown("Now playing") && shownCount("Podcasts") == 1 }

            tapDescription("Podcasts")
            compose.waitUntil(10_000) { shownCount("Close panel") == 1 }
            look("the left panel")
            tap("Add podcast")
            look("the ways to add a feed")
            closeMenu()
            tap("Large podcast")
            compose.waitUntil("the podcast is open", 10_000) { shownCount("Back") == 1 && shownCount("Close panel") == 0 }
            look("a podcast")
            tap("Settings")
            look("the settings of a podcast")
            back()
            compose.waitUntil(10_000) { shownCount("Close panel") == 1 }
            back()

            tapDescription("Up next, ")
            compose.waitUntil(10_000) { shownCount("Close panel") == 1 }
            look("the right panel")
            back()

            tap("Large episode 1")
            compose.waitUntil("the details are open", 10_000) { shownCount("Back") == 1 }
            look("Episode details")
            back()

            for ((destination, title) in listOf(
                Screen.AllPublished to "Manage podcasts", Screen.Downloads to "Downloads", Screen.SmartPlaylists to "Smart Playlists",
                Screen.Settings to "Settings", Screen.PodcastSearch to "Search Podcasts", Screen.AddFeed to "Add Podcast",
                Screen.AddFolderFeed to "Add Folder", Screen.CategoryManagement to "Manage Categories", Screen.BackupRestore to "Backup & Restore",
                Screen.About to "About", Screen.Help to "Help", Screen.Licences to "Open-source licences"
            )) {
                open(destination, title)
                if (destination == Screen.SmartPlaylists) {
                    tap("Large playlist")
                    look("a playlist")
                    back()
                }
            }
            compose.runOnIdle { screen.value = Screen.MyEpisodes }
            compose.waitUntil("back on My Episodes", 10_000) { shownCount("Podcasts") == 1 }
        }
        assertEquals("words that break in the middle:\n" + found.distinct().joinToString("\n"), 0, found.distinct().size)
    }
}
