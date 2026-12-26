package com.wittrplayer.app.ui.screens.myepisodes

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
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
import androidx.compose.ui.test.assertIsDisplayed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
        db.episodeDao().reorderMyEpisodes(ids)   // at the top, whatever an emulator has in the list already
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

    /** What is stored, as the numbers of the cards. */
    private fun storedOrder(): List<Int> = runBlocking { db.episodeDao().getMyEpisodesIds().filter { it in ids }.map { ids.indexOf(it) + 1 } }

    /** Until the screen and the database both have this order and the cards stand still: a card moves to its new place over a moment. */
    private fun waitForOrder(vararg expected: Int) {
        val wanted = expected.toList()
        var last = emptyList<Float>()
        runCatching {
            compose.waitUntil(8_000) {
                val tops = (1..3).map { compose.onNodeWithText("Card episode $it").fetchSemanticsNode().boundsInRoot.top }
                val isStill = tops == last
                last = tops
                Thread.sleep(150)
                isStill && order() == wanted && storedOrder() == wanted
            }
        }
        assertEquals(wanted, order())
        assertEquals(wanted, storedOrder())
    }

    private fun menuOf(episode: Int, item: String) {
        // The menu button of this card: the first one below its title. The order of the nodes is not that of the screen
        compose.waitForIdle()
        val title = compose.onNodeWithText("Card episode $episode").fetchSemanticsNode().boundsInRoot.top
        val menus = compose.onAllNodesWithContentDescription("More options")
        val tops = menus.fetchSemanticsNodes().map { it.boundsInRoot.top }
        menus[tops.indices.filter { tops[it] > title }.minByOrNull { tops[it] }!!].performClick()
        compose.onNodeWithText(item).performClick()
    }

    private fun screenMenu(item: String) {
        compose.onAllNodes(hasContentDescription("Menu")).onFirstNode().performClick()
        compose.onNodeWithText(item).performClick()
        compose.waitForIdle()
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteractionCollection.onFirstNode() = this[0]

    /** How heavy the first text that reads [text] is drawn. */
    private fun weightOf(text: String): FontWeight? {
        val results = mutableListOf<TextLayoutResult>()
        compose.onAllNodes(hasText(text), useUnmergedTree = true)[0].fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(results)
        return results.single().layoutInput.style.fontWeight
    }

    @Test
    fun aCard_namesThePodcast_andShowsOnlyTheStateThatIsTheException() {
        compose.onAllNodes(hasText("CARD PODCAST")).assertCountEquals(3)
        // In capitals and on its own line. Neither it nor the title below it is bold
        assertEquals(FontWeight.Normal, weightOf("CARD PODCAST"))
        assertEquals(FontWeight.Normal, weightOf("Card episode 1"))
        val podcast = compose.onAllNodes(hasText("CARD PODCAST"), useUnmergedTree = true)[0].fetchSemanticsNode().boundsInRoot
        assertTrue("the podcast has a line of its own", podcast.bottom <= compose.onNodeWithText("Card episode 1", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top + 1f)
        compose.onAllNodes(hasText("Notes that My Episodes leaves out.", substring = true)).assertCountEquals(0)
        // The date stands beside the length
        val lengthAndDate = SemanticsMatcher("starts with the length, then the date") { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.startsWith("2 min · ") && it.text.endsWith("2023") }
        }
        compose.onAllNodes(lengthAndDate).assertCountEquals(3)
        // Nothing for the two that are on the phone, words for the one that failed
        compose.onNodeWithText("Card episode 3").assertIsDisplayed()
        val states = compose.onAllNodes(hasTestTag(DOWNLOAD_INDICATOR_TAG), useUnmergedTree = true).fetchSemanticsNodes().size
        assertEquals("a state only for what is not simply on the phone", states, compose.onAllNodes(hasText("Download failed")).fetchSemanticsNodes().size)
        assertTrue(states >= 1)
        compose.onAllNodesWithContentDescription("Downloaded").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Drag to reorder", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun theMenuOfACard_movesItUp_downAndToTheTop() {
        waitForOrder(1, 2, 3)
        menuOf(3, "Move to top")
        waitForOrder(3, 1, 2)
        compose.onNodeWithText("Card episode 3").assertIsDisplayed()   // the list once kept its place, with the moved card above the screen
        menuOf(3, "Move down")
        waitForOrder(1, 3, 2)
        menuOf(2, "Move up")
        waitForOrder(1, 2, 3)
        // What the screen shows is what is stored
        menuOf(2, "Move to top")
        waitForOrder(2, 1, 3)
    }

    @Test
    fun reorder_showsAHandleOnEveryCard_untilDone_andDraggingItMovesTheCard() {
        screenMenu("Reorder")
        val handles = compose.onAllNodesWithContentDescription("Drag to reorder", useUnmergedTree = true)
        // One on every card that is on screen. An emulator can have more cards than the three of this test
        assertEquals(compose.onAllNodes(hasContentDescription("Play ", substring = true)).fetchSemanticsNodes().size, handles.fetchSemanticsNodes().size)
        assertTrue(handles.fetchSemanticsNodes().size >= 3)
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
    }
}
