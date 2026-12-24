package com.wittrplayer.app.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.repository.AudioBooks
import com.wittrplayer.app.data.repository.FolderChoice
import com.wittrplayer.app.data.repository.FolderFile
import com.wittrplayer.app.data.repository.FolderNode
import com.wittrplayer.app.data.repository.FolderPlan
import com.wittrplayer.app.data.repository.FoundFile
import com.wittrplayer.app.ui.frame.Panel
import com.wittrplayer.app.ui.frame.PanelFrame
import com.wittrplayer.app.ui.frame.PanelState
import com.wittrplayer.app.ui.frame.PodcastsPanel
import com.wittrplayer.app.ui.frame.rememberPanelState
import com.wittrplayer.app.ui.screens.addfeed.FolderQuestion
import com.wittrplayer.app.ui.screens.feedlist.CategoryWithFeeds
import com.wittrplayer.app.ui.theme.WittrPlayerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The menu of a podcast or folder in the real left panel, next to its swipes and scrolling, and the questions that belong to it. */
class FeedMenuTest {

    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private lateinit var panels: PanelState
    private val events = mutableListOf<String>()
    private var selected by mutableStateOf<Set<Long>?>(null)
    private val feeds = (1L..60L).map { FeedEntity(id = it, url = "http://a.test/$it", title = "Podcast $it") }
    private val menu = FeedMenu(
        play = { events += "play ${it.id}" }, update = { events += "update ${it.id}" }, edit = { events += "edit ${it.id}" },
        remove = { events += "remove ${it.id}" }, select = { selected = setOf(it.id) }
    )

    private fun showPanel() {
        compose.setContent {
            WittrPlayerTheme {
                panels = rememberPanelState()
                PanelFrame(panels, panel = { panel ->
                    if (panel == Panel.UP_NEXT) Text("Right content")
                    else PodcastsPanel(
                        listOf(CategoryWithFeeds(null, feeds)), menu,
                        FeedSelection(
                            selected, toggle = { id -> selected = selected.orEmpty().let { if (id in it) it - id else it + id } }, stop = { selected = null },
                            remove = { all -> events += "remove " + all.map { it.id } }
                        ),
                        onToggle = {}, onOpen = { events += it }
                    )
                }, messages = {}) { Text("Content") }
            }
        }
        compose.runOnIdle { panels.show(Panel.PODCASTS) }
        compose.waitForIdle()
    }

    private fun isMenuOpen() = compose.onAllNodesWithText("Update").fetchSemanticsNodes().isNotEmpty()

    @Test
    fun aLongPressAndTheButton_openTheSameMenu() {
        showPanel()
        for ((item, event) in listOf("Play" to "play 2", "Update" to "update 2", "Edit" to "edit 2", "Remove" to "remove 2")) {
            compose.onNodeWithText("Podcast 2").performTouchInput { longClick() }
            compose.onNodeWithText(item).assertIsDisplayed().performClick()
            compose.onNodeWithContentDescription("Options for Podcast 2").performClick()
            compose.onNodeWithText(item).performClick()
            assertEquals(listOf(event, event), events)
            events.clear()
        }
        compose.onNodeWithText("Podcast 2").performTouchInput { click() }
        assertEquals(listOf("feed_episodes/2"), events)
    }

    @Test
    fun swipingAndScrolling_neverOpenTheMenu_andALongPressMovesNothing() {
        showPanel()
        compose.onNodeWithText("Podcast 3").performTouchInput {
            down(center)
            repeat(20) { moveBy(Offset(0f, -20f), 60) }   // slower than a long press, but it scrolls
            up()
        }
        compose.waitForIdle()
        assertEquals(false, isMenuOpen())
        assertEquals("the panel stays", Panel.PODCASTS, panels.open)
        assertEquals("the list has moved", false, compose.onAllNodesWithText("Podcast 1").fetchSemanticsNodes().isNotEmpty())

        val row = compose.onAllNodes(hasText("Podcast", substring = true))[6]
        row.performTouchInput { longClick() }
        assertEquals(true, isMenuOpen())
        androidx.test.espresso.Espresso.pressBack()
        compose.waitForIdle()
        assertEquals(listOf(false, Panel.PODCASTS), listOf(isMenuOpen(), panels.open))

        row.performTouchInput {
            down(center)
            repeat(25) { moveBy(Offset(-20f, 0f), 40) }   // and this one closes the panel
            up()
        }
        compose.waitForIdle()
        assertEquals(listOf(false, null), listOf(isMenuOpen(), panels.open))
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun movingAfterALongPress_keepsTheMenu_andThePanel() {
        showPanel()
        compose.onNodeWithText("Podcast 4").performTouchInput {
            down(center)
            advanceEventTime(800)
            repeat(10) { moveBy(Offset(-25f, 0f), 16) }
            up()
        }
        compose.waitForIdle()
        assertEquals(listOf(true, Panel.PODCASTS, 1f), listOf(isMenuOpen(), panels.open, panels.position))
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun select_ticksRows_andRemovesThemTogether() {
        showPanel()
        compose.onNodeWithText("Podcast 2").performTouchInput { longClick() }
        compose.onNodeWithText("Select").performClick()
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        compose.onNodeWithText("Podcast 5").performClick()
        compose.onNodeWithText("Podcast 6").performClick()
        compose.onNodeWithText("Podcast 6").performClick()
        compose.onNodeWithText("Podcast 5").assertIsOn()
        compose.onNodeWithText("Podcast 3").performTouchInput { longClick() }
        assertEquals("no menu while selecting", false, isMenuOpen())
        compose.onNodeWithText("Podcast 3").performClick()
        val ticked = selected!!.sorted()
        compose.onNodeWithContentDescription("Remove selected").performClick()
        assertEquals(listOf("remove $ticked"), events)
        assertTrue("$ticked", ticked.containsAll(listOf(2L, 5L)))
        androidx.test.espresso.Espresso.pressBack()
        compose.waitForIdle()
        assertEquals("back ends selecting, not the panel", listOf(null, Panel.PODCASTS), listOf(selected, panels.open))
    }

    @Test
    fun removingSeveral_saysHowMany_andOffersToKeepThoseWithProtectedEpisodes() {
        var protected by mutableStateOf(mapOf(1L to 2, 3L to 1))
        val some = feeds.take(5) + FeedEntity(id = 99, url = "x", title = "Folder", isVirtualFeed = true)
        val chosen = mutableListOf<Boolean?>()
        compose.setContent { RemoveSeveralDialog(FeedFix.RemoveSeveral(some, protected), onRemove = { chosen += it }, onClose = { chosen += null }) }
        compose.onNodeWithText("Remove 6 podcasts and folders?").assertIsDisplayed()
        compose.onNodeWithText("2 of them have protected episodes, 3 in total.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("The app never deletes them.", substring = true).assertIsDisplayed()
        listOf("Keep 2, remove the other 4", "Remove all anyway", "Cancel").forEach { compose.onNodeWithText(it).performClick() }
        protected = emptyMap()
        compose.onAllNodesWithText("Remove all anyway").assertCountEquals(0)
        listOf("Remove", "Cancel").forEach { compose.onNodeWithText(it).performClick() }
        assertEquals(listOf(true, false, null, false, null), chosen)
    }

    @Test
    fun theFolderQuestion_startsWithTheFolder_andAsksBeforeMovingBooks() {
        val root = FolderNode("root", "Audiobooks")
        val found = (1..9).map { FoundFile(FolderFile("$it", "1.mp3", "audio/mpeg", 1, 1), FolderNode("b$it", "Book $it", root)) }
        val chosen = mutableListOf<Pair<FolderChoice, Boolean>>()
        compose.setContent { FolderQuestion(FolderPlan(root, found, FolderChoice.SEPARATE_BOOKS, booksToMove = 9), { choice, move -> chosen += choice to move }, {}) }
        val top = listOf("Add as a folder", "Add each folder as its own book", "Add everything as one").map { compose.onNodeWithText(it).fetchSemanticsNode().boundsInRoot.top }
        assertEquals(top.sorted(), top)
        compose.onNodeWithText("Add").performClick()
        compose.onNodeWithText("Move these 9 books into this folder?").assertIsDisplayed()
        compose.onNodeWithText("No").performClick()
        assertEquals(emptyList<Any>(), chosen)
        compose.onNodeWithText("Add").performClick()
        compose.onNodeWithText("Move").performClick()
        compose.onNodeWithText("Add each folder as its own book").performClick()
        compose.onNodeWithText("Add").performClick()
        assertEquals(listOf(FolderChoice.AS_FOLDER to true, FolderChoice.SEPARATE_BOOKS to false), chosen)
        assertEquals(9, AudioBooks.separate(found).size)
    }
}
