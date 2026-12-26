package com.wittrplayer.app.ui

import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import com.wittrplayer.app.AppShell
import com.wittrplayer.app.MainActivity
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.entity.CategoryEntity
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.SmartPlaylistEntity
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
import kotlin.math.abs

/**
 * Swipes over the rows of every list in the real app. Three episodes once left My Episodes while the user tried to open the menu with
 * a swipe. Up next has its own test, because it opens only while something plays.
 */
class SwipeTest {

    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    /** Only Hilt may open the database of the app, so this takes it from there. */
    private val db: WittrPlayerDatabase by lazy {
        val dao = EntryPointAccessors.fromApplication(compose.activity, FeedListWidgetFactory.Dependencies::class.java).episodeDao
        dao.javaClass.getDeclaredField("__db").apply { isAccessible = true }.get(dao) as WittrPlayerDatabase
    }
    private val screen = MutableStateFlow<Screen?>(null)
    private var feedId = 0L
    private var shelfId = 0L
    private var categoryId = 0L
    private var playlistId = 0L
    private lateinit var folder: File

    @Before
    fun fill() = runBlocking {
        categoryId = db.categoryDao().addAtEnd(CategoryEntity(name = "Swipe category"))
        feedId = db.feedDao().upsertFeed(FeedEntity(url = "http://127.0.0.1:1/swipe", title = "Swipe podcast", primaryCategoryId = categoryId, autoUpdate = false))
        folder = File(compose.activity.getExternalFilesDir(null), "podcasts/$feedId").apply { mkdirs() }
        val ids = db.episodeDao().insertEpisodes((1..5).map { n ->
            val file = File(folder, "$n.mp3").apply { writeText("audio") }
            EpisodeEntity(
                feedId = feedId, guid = "g$n", title = "Swipe episode $n", url = "http://127.0.0.1:1/$n.mp3", pubDate = 1_000_000L * n,
                downloadState = if (n == 5) DownloadStateEnum.FAILED else DownloadStateEnum.DOWNLOADED, localFilePath = file.path.takeIf { n < 5 }
            )
        })
        for (id in ids) {
            db.episodeDao().joinMyEpisodes(id, 1)
            db.episodeDao().appendToMyEpisodes(id, false)
        }
        shelfId = db.feedDao().upsertFeed(FeedEntity(url = "content://docs/tree/swipe", title = "Swipe folder", isVirtualFeed = true, pathInFolder = "", autoUpdate = false))
        for (path in listOf("Swipe author/Swipe book", "Swipe single")) db.feedDao().upsertFeed(FeedEntity(
            url = "content://docs/tree/$path", title = path.substringAfter('/'), isVirtualFeed = true, inFolder = shelfId, pathInFolder = path, autoUpdate = false
        ))
        playlistId = db.smartPlaylistDao().upsertPlaylist(SmartPlaylistEntity(name = "Swipe playlist", sortOrder = 99))
        compose.runOnUiThread { compose.activity.setContent { WittrPlayerTheme { AppShell(screen) } } }
    }

    @After
    fun remove() = runBlocking {
        db.feedDao().getFeedById(feedId)?.let { db.feedDao().deleteFeed(it) }
        (db.feedDao().getBooksIn(shelfId) + listOfNotNull(db.feedDao().getFeedById(shelfId))).forEach { db.feedDao().deleteFeed(it) }
        db.categoryDao().getAllCategoriesList().filter { it.id == categoryId }.forEach { db.categoryDao().deleteCategory(it) }
        db.smartPlaylistDao().getPlaylistById(playlistId)?.let { db.smartPlaylistDao().deletePlaylist(it) }
        folder.deleteRecursively()
        Unit
    }

    /** Without the starter podcast, which can load during a test. */
    private fun library(): List<List<String?>> = listOf(
        "SELECT id, playState, downloadState, isInMyEpisodes, isStarred, isProtected, playPosition, localFilePath FROM episodes WHERE feedId = $feedId",
        "SELECT id, title, sortOrder, primaryCategoryId, autoUpdate FROM feeds WHERE id IN ($feedId, $shelfId) OR inFolder = $shelfId",
        "SELECT id, name, sortOrder FROM categories", "SELECT id, name FROM smart_playlists", "SELECT id, episodeId, position FROM queue_snapshot_items"
    ).flatMap { sql ->
        db.openHelper.writableDatabase.query("$sql ORDER BY 1, 2").use { c -> buildList { while (c.moveToNext()) add(List(c.columnCount) { c.getString(it) }) } }
    } + listOf(inMyEpisodes().map { "$it" }, folder.list()!!.sorted())

    private fun isShown(text: String) = compose.onAllNodes(hasText(text)).let { nodes ->
        nodes.fetchSemanticsNodes().indices.any { nodes[it].isDisplayed() }
    }

    /** Scrolls to it when the screen is too small. */
    private fun shown(text: String) = compose.onAllNodes(hasText(text)).let { nodes ->
        compose.waitUntil("$text is shown", 10_000) {
            isShown(text) || compose.onAllNodes(hasScrollToNodeAction()).let { lists ->
                lists.fetchSemanticsNodes().indices.forEach { runCatching { lists[it].performScrollToNode(hasText(text)) } }
                isShown(text)
            }
        }
        nodes[nodes.fetchSemanticsNodes().indices.first { nodes[it].isDisplayed() }]
    }

    /** In Downloads the episodes of a podcast are behind its name. The card of a failed download has that name too. */
    private fun openDownloadsOfThePodcast() {
        val group = hasText("Swipe podcast") and hasStateDescription("Collapsed")
        compose.waitUntil("the downloads of the podcast are listed", 10_000) {
            compose.onAllNodes(hasScrollToNodeAction()).let { lists ->
                lists.fetchSemanticsNodes().indices.forEach { runCatching { lists[it].performScrollToNode(group) } }
            }
            compose.onAllNodes(group).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(group).performClick()
        compose.waitForIdle()
    }

    private fun open(destination: Screen) {
        compose.runOnIdle { screen.value = destination }
        compose.waitForIdle()
    }

    /** A swipe can open a panel, which is what the user wanted. */
    private fun closePanel() {
        compose.waitForIdle()
        val outside = compose.onAllNodes(hasContentDescription("Close panel"))
        if (outside.fetchSemanticsNodes().isEmpty()) return
        outside[0].performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil("the panel is closed", 5_000) { outside.fetchSemanticsNodes().isEmpty() }
    }

    private fun swipeOver(where: String, vararg rows: String) {
        val before = library()
        for ((name, swipe) in SWIPES) for (row in rows) {
            val node = shown(row)
            if (isShown("Not now")) shown("Not now").performClick()   // the offer about backups of an earlier installation
            compose.waitForIdle()
            compose.swipeOver(node, swipe)
            closePanel()
            assertEquals("$name over $row in $where", before, library())
        }
    }

    @Test
    fun aSwipeOverARow_neverChangesAnything() {
        open(Screen.MyEpisodes)
        swipeOver("My Episodes", "Swipe episode 2", "Swipe episode 5")
        open(Screen.Downloads)
        swipeOver("Downloads", "Swipe episode 5", "Swipe podcast")
        openDownloadsOfThePodcast()
        swipeOver("Downloads", "Swipe episode 3")
        open(Screen.SmartPlaylists)
        swipeOver("Smart Playlists", "Swipe playlist", "My Episodes")
        open(Screen.CategoryManagement)
        swipeOver("Manage Categories", "Swipe category")
        open(Screen.AllPublished)
        swipeOver("Manage podcasts", "Swipe podcast")
        shown("Swipe podcast").performClick()
        swipeOver("the podcast", "Swipe episode 2", "Swipe episode 5")
    }

    /** Through every level, with the title of each, and back again one level at a time. */
    @Test
    fun aSwipeInAFolder_neverChangesAnything() {
        open(Screen.AllPublished)
        swipeOver("Manage podcasts", "Swipe folder")
        shown("Swipe folder").performClick()
        swipeOver("the folder", "Swipe author", "Swipe single")
        shown("Swipe author").performClick()
        shown("Swipe book")
        compose.waitUntil("the title says where the user is", 5_000) { isShown("Swipe author") && !isShown("Swipe single") }
        swipeOver("the folder in the folder", "Swipe book")
        shown("Swipe book").performClick()
        compose.waitUntil(5_000) { isShown("Swipe book") && !isShown("Swipe author") }
        for (title in listOf("Swipe author", "Swipe folder")) {
            compose.onAllNodes(hasContentDescription("Back")).let { nodes -> nodes[nodes.fetchSemanticsNodes().indices.first { nodes[it].isDisplayed() }] }.performClick()
            shown(title)
        }
    }

    /** Its place, also when a part of it is outside the screen. */
    private val SemanticsNode.middle: Float get() = positionInRoot.y + size.height / 2f

    private fun menuOf(title: String, item: String) {
        val row = shown(title).fetchSemanticsNode().middle
        val buttons = compose.onAllNodes(hasContentDescription("More options"))
        val nearest = buttons.fetchSemanticsNodes().withIndex().minBy { (_, node) -> abs(node.middle - row) }.index
        buttons[nearest].performSemanticsAction(SemanticsActions.OnClick)
        shown(item).performClick()
    }

    private fun inMyEpisodes() = runBlocking { db.episodeDao().getMyEpisodesIds() }

    @Test
    fun removingFromMyEpisodes_offersUndo() {
        open(Screen.MyEpisodes)
        val before = library()
        val ids = inMyEpisodes()
        menuOf("Swipe episode 2", "Remove from My Episodes")
        compose.waitUntil(5_000) { inMyEpisodes().size == ids.size - 1 }
        shown("Undo").performClick()
        compose.waitUntil(5_000) { inMyEpisodes() == ids }
        assertEquals(before, library())
    }

    @Test
    fun deletingADownload_asksFirst() {
        open(Screen.Downloads)
        openDownloadsOfThePodcast()
        val before = library()
        menuOf("Swipe episode 3", "Delete download")
        shown("Cancel").performClick()
        compose.waitForIdle()
        assertEquals(before, library())

        menuOf("Swipe episode 3", "Delete download")
        shown("Delete").performClick()
        compose.waitUntil(5_000) { !File(folder, "3.mp3").exists() }
    }
}
