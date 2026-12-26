package com.wittrplayer.app.ui.screens.myepisodes

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.activity.compose.setContent
import com.wittrplayer.app.AppShell
import com.wittrplayer.app.MainActivity
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.ui.theme.WittrPlayerTheme
import kotlinx.coroutines.flow.MutableStateFlow
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.repository.silence
import com.wittrplayer.app.ui.components.DOWNLOAD_INDICATOR_TAG
import com.wittrplayer.app.widget.FeedListWidgetFactory
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * The cards of My Episodes in the real app: the podcast on a line of its own, no notes, a download state only for the exception, and
 * no handle until "Reorder". Then the three ways to move a card.
 */
class MyEpisodesCardsTest {

    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val db: WittrPlayerDatabase by lazy {
        val dao = EntryPointAccessors.fromApplication(compose.activity, FeedListWidgetFactory.Dependencies::class.java).episodeDao
        dao.javaClass.getDeclaredField("__db").apply { isAccessible = true }.get(dao) as WittrPlayerDatabase
    }
    private var feedId = 0L
    private var ids = emptyList<Long>()
    private lateinit var folder: File

    @Before
    fun fill() = runBlocking {
        feedId = db.feedDao().upsertFeed(FeedEntity(url = "http://127.0.0.1:1/cards", title = "Card podcast", autoUpdate = false))
        folder = File(compose.activity.getExternalFilesDir(null), "podcasts/$feedId").apply { mkdirs() }
        ids = db.episodeDao().insertEpisodes((1..3).map { n ->
            val file = File(folder, "$n.wav").apply { writeBytes(silence(2)) }
            EpisodeEntity(
                feedId = feedId, guid = "g$n", title = "Card episode $n", url = "http://127.0.0.1:1/$n.wav", pubDate = 1_700_000_000_000L + n, duration = 120_000,
                description = "Notes that My Episodes leaves out.",
                downloadState = if (n == 3) DownloadStateEnum.FAILED else DownloadStateEnum.DOWNLOADED, localFilePath = file.path.takeIf { n < 3 }
            )
        })
        for (id in ids) {
            db.episodeDao().joinMyEpisodes(id, 1)
            db.episodeDao().appendToMyEpisodes(id, false)
        }
        // The app itself, without the welcome of a new installation
        compose.runOnUiThread { compose.activity.setContent { WittrPlayerTheme { AppShell(MutableStateFlow<Screen?>(null)) } } }
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Card episode 1")).fetchSemanticsNodes().isNotEmpty() }
    }

    @After
    fun remove() = runBlocking {
        db.feedDao().getFeedById(feedId)?.let { db.feedDao().deleteFeed(it) }
        folder.deleteRecursively()
        Unit
    }

    /** The numbers of the cards, from the top of the screen down. */
    private fun order(): List<Int> {
        compose.waitForIdle()
        return (1..3).sortedBy { compose.onNodeWithText("Card episode $it").fetchSemanticsNode().boundsInRoot.top }
    }

    private fun waitForOrder(vararg expected: Int) {
        runCatching { compose.waitUntil(5_000) { order() == expected.toList() } }
        assertEquals(expected.toList(), order())
    }

    private fun menuOf(episode: Int, item: String) {
        val menus = compose.onAllNodesWithContentDescription("More options")
        menus[order().indexOf(episode)].performClick()
        compose.onNodeWithText(item).performClick()
    }

    private fun screenMenu(item: String) {
        compose.onAllNodes(hasContentDescription("Menu")).onFirstNode().performClick()
        compose.onNodeWithText(item).performClick()
        compose.waitForIdle()
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteractionCollection.onFirstNode() = this[0]

    @Test
    fun aCard_namesThePodcast_andShowsOnlyTheStateThatIsTheException() {
        compose.onAllNodes(hasText("CARD PODCAST")).assertCountEquals(3)
        compose.onAllNodes(hasText("Notes that My Episodes leaves out.", substring = true)).assertCountEquals(0)
        compose.onAllNodes(hasText("2 min · ", substring = true)).assertCountEquals(3)   // the date stands beside the length
        // Nothing for the two that are on the phone, words for the one that failed
        compose.onAllNodes(hasTestTag(DOWNLOAD_INDICATOR_TAG), useUnmergedTree = true).assertCountEquals(1)
        compose.onAllNodes(hasText("Download failed")).assertCountEquals(1)
        compose.onAllNodesWithContentDescription("Downloaded").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Drag to reorder", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun theMenuOfACard_movesItUp_downAndToTheTop() {
        waitForOrder(1, 2, 3)
        menuOf(3, "Move to top")
        waitForOrder(3, 1, 2)
        menuOf(3, "Move down")
        waitForOrder(1, 3, 2)
        menuOf(2, "Move up")
        waitForOrder(1, 2, 3)
        // What the screen shows is what is stored
        menuOf(2, "Move to top")
        waitForOrder(2, 1, 3)
        compose.waitUntil(5_000) { runBlocking { db.episodeDao().getMyEpisodesIds().filter { it in ids } } == listOf(ids[1], ids[0], ids[2]) }
    }

    @Test
    fun reorder_showsAHandleOnEveryCard_untilDone_andDraggingItMovesTheCard() {
        screenMenu("Reorder")
        val handles = compose.onAllNodesWithContentDescription("Drag to reorder", useUnmergedTree = true)
        handles.assertCountEquals(3)
        compose.onAllNodesWithContentDescription("More options").assertCountEquals(0)   // nothing else to hit by accident
        val cardHeight = compose.onNodeWithText("Card episode 2").fetchSemanticsNode().boundsInRoot.top -
            compose.onNodeWithText("Card episode 1").fetchSemanticsNode().boundsInRoot.top
        handles[0].performTouchInput {   // down, and a little to the side as a thumb does
            down(center)
            repeat(20) { moveBy(Offset(-cardHeight / 60, cardHeight * 1.2f / 20), 16) }
            up()
        }
        waitForOrder(2, 1, 3)
        compose.onNodeWithText("Done").performClick()
        compose.onAllNodesWithContentDescription("Drag to reorder", useUnmergedTree = true).assertCountEquals(0)
        waitForOrder(2, 1, 3)
        compose.waitUntil(5_000) { runBlocking { db.episodeDao().getMyEpisodesIds().filter { it in ids } } == listOf(ids[1], ids[0], ids[2]) }
    }
}
