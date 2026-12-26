package com.wittrplayer.app.ui.frame

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import com.wittrplayer.app.ui.brokenWords
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import com.wittrplayer.app.data.local.entity.CategoryEntity
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.ui.components.FeedMenu
import com.wittrplayer.app.ui.components.FeedSelection
import com.wittrplayer.app.ui.screens.feedlist.CategoryWithFeeds
import com.wittrplayer.app.ui.theme.WittrPlayerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The two panels over a list and a slider, with the real left panel and many podcasts in it. */
class PanelsTest {

    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private lateinit var panels: PanelState
    private val list = LazyListState()
    private val events = mutableListOf<String>()
    private var slider by mutableFloatStateOf(0.5f)
    private var collapsed by mutableStateOf(setOf<Long?>())

    private val groups = (1L..12L).map { c ->
        val feeds = (1L..25L).map { FeedEntity(id = c * 100 + it, url = "http://a.test/$c/$it", title = "Podcast $c-$it", autoUpdate = c != 1L || it != 2L) }
        CategoryEntity(id = c, name = "Category $c") to feeds
    }

    @Composable
    private fun Content(fontScale: Float = 1f, isDark: Boolean = false) = WittrPlayerTheme(isDark) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            panels = rememberPanelState()
            PanelFrame(
                panels,
                panel = { panel ->
                    if (panel == Panel.UP_NEXT) Text("Right content")
                    else PodcastsPanel(
                        groups.map { (category, feeds) -> CategoryWithFeeds(category, feeds, category.id !in collapsed) }, FeedMenu({}, {}, {}, {}), FeedSelection(),
                        onToggle = { collapsed = if (it in collapsed) collapsed - it else collapsed + it }, onOpen = { events += it }
                    )
                },
                messages = {}
            ) {
                Column {
                    Slider(slider, onValueChange = { slider = it }, modifier = Modifier.testTag("slider"))
                    LazyColumn(state = list) {
                        items(100) { Text("Row $it", Modifier.fillMaxWidth().height(60.dp).clickable { events += "row $it" }) }
                    }
                }
            }
        }
    }

    private fun touch(block: TouchInjectionScope.() -> Unit) {
        compose.onRoot().performTouchInput(block)
        compose.waitForIdle()
    }

    /** In parts of the width of the screen, for both directions, in [steps] of 16 ms. */
    private fun swipe(dx: Float, dy: Float = 0f, steps: Int = 12, x: Float = 0.5f, hold: Boolean = false) = touch {
        down(Offset(width * x, height * 0.5f))
        repeat(steps) { moveBy(Offset(width * dx / steps, width * dy / steps), 16) }
        if (hold) repeat(10) { move(30) }   // no speed left
        up()
    }

    private fun assertOpen(what: String, expected: Panel?) {
        assertEquals(what, expected, panels.open)
        assertEquals(what, expected?.side ?: 0f, panels.position)
    }

    @Test
    fun swipesOpenAndClose_andNeverTapARow() {
        compose.setContent { Content() }
        for ((panel, side) in listOf(Panel.PODCASTS to 1f, Panel.UP_NEXT to -1f)) {
            for ((name, one) in mapOf<String, (Float) -> Unit>(
                "long" to { d -> swipe(d * 0.5f, x = 0.5f - d * 0.25f) },
                "slow" to { d -> swipe(d * 0.4f, steps = 60, hold = true) },
                "short and fast" to { d -> swipe(d * 0.12f, steps = 4) },
                "diagonal" to { d -> swipe(d * 0.45f, dy = 0.2f, steps = 25) }
            )) {
                one(side)
                assertOpen("$name opens", panel)
                one(-side)
                assertOpen("$name closes", null)
            }
            swipe(side * 0.15f, steps = 20, hold = true)
            assertOpen("short and slow", null)
        }
        assertEquals(emptyList<String>(), events)
        assertEquals(0, list.firstVisibleItemIndex)
    }

    @Test
    fun thePanelFollowsTheFinger() {
        compose.setContent { Content() }
        touch {
            down(center)
            repeat(10) { moveBy(Offset(width * 0.03f, 0f), 16) }
        }
        val first = panels.position
        assertTrue("$first", first in 0.15f..0.4f)
        touch { repeat(5) { moveBy(Offset(width * 0.03f, 0f), 16) } }
        assertTrue(panels.position > first + 0.1f)
        touch { repeat(15) { moveBy(Offset(-width * 0.05f, 0f), 16) } }
        assertEquals("the other panel stays closed during this swipe", 0f, panels.position)
        touch { up() }
        assertOpen("back where it started", null)
    }

    @Test
    fun verticalSwipesScroll() {
        compose.setContent { Content() }
        swipe(dx = 0.2f, dy = -0.6f)
        assertOpen("steep", null)
        assertNotEquals(0, list.firstVisibleItemIndex)
        swipe(dx = 1f)
        assertEquals(Panel.PODCASTS, panels.open)
        swipe(dx = 0f, dy = -0.6f)
        assertOpen("scrolling in the panel", Panel.PODCASTS)
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun aSliderKeepsItsSwipe() {
        compose.setContent { Content() }
        for (way in listOf(0.3f, -0.5f)) {
            val before = slider
            compose.onNodeWithTag("slider").performTouchInput {
                down(Offset(width * slider, centerY))
                repeat(20) { moveBy(Offset(width * way / 20, 0f), 16) }
                up()
            }
            compose.waitForIdle()
            assertNotEquals(before, slider)
            assertOpen("slider", null)
        }
    }

    @Test
    fun tappingOutsideAndBack_close() {
        compose.setContent { Content() }
        for ((panel, outside) in listOf(Panel.PODCASTS to 0.95f, Panel.UP_NEXT to 0.05f)) {
            compose.runOnIdle { panels.show(panel) }
            compose.waitForIdle()
            touch { down(Offset(width * outside, height * 0.5f)); up() }
            assertOpen("a tap outside $panel", null)
            compose.runOnIdle { panels.show(panel) }
            compose.waitForIdle()
            Espresso.pressBack()
            compose.waitForIdle()
            assertOpen("Back in $panel", null)
        }
        assertEquals(emptyList<String>(), events)
    }

    /** What a screen reader gets: only the open panel and a way to close it. */
    @Test
    fun aScreenReaderStaysInTheOpenPanel() {
        compose.setContent { Content() }
        compose.onNodeWithText("Row 1").assertIsDisplayed()
        assertTrue(!compose.onNodeWithText("Category 1").isDisplayed())
        compose.runOnIdle { panels.show(Panel.PODCASTS) }
        compose.onNodeWithText("Category 1").assertIsDisplayed()
        compose.onNodeWithText("Row 1").assertDoesNotExist()
        compose.onNodeWithContentDescription("Close panel").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertOpen("closed", null)
        compose.onNodeWithText("Row 1").assertIsDisplayed()
    }

    @Test
    fun rotatingKeepsThePanelOpen() {
        val tester = StateRestorationTester(compose)
        tester.setContent { Content() }
        compose.runOnIdle { panels.show(Panel.UP_NEXT) }
        compose.waitForIdle()
        tester.emulateSavedInstanceStateRestore()
        assertOpen("after a rotation", Panel.UP_NEXT)
    }

    /** 300 podcasts, also with the largest text. The buttons at the bottom stay in place. */
    private fun aLongList(fontScale: Float, isDark: Boolean) {
        compose.setContent { Content(fontScale, isDark) }
        compose.runOnIdle { panels.show(Panel.PODCASTS) }
        compose.onNodeWithText("Podcast 1-2").assertIsDisplayed()
        // On a small screen with the largest text, the buttons at the bottom leave the list room for one podcast
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Updates stopped"))
        compose.onNodeWithText("Updates stopped", useUnmergedTree = true).assertIsDisplayed()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Category 1"))
        compose.onNodeWithText("Category 1").performClick()   // collapses it
        compose.waitForIdle()
        compose.onNodeWithText("Podcast 1-2").assertDoesNotExist()
        compose.onNode(hasText("Category 1") and hasStateDescription("Collapsed")).assertIsDisplayed()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Podcast 12-25"))
        compose.onNodeWithText("Podcast 12-25").performClick()
        assertEquals(listOf("feed_episodes/1225"), events)
        for (button in listOf("Add podcast", "Manage podcasts")) compose.onNodeWithText(button).assertIsDisplayed()
        // A cog while the buttons fit in one row, a word below the others when the text is too large for that
        compose.onNode(hasText("Settings") or hasContentDescription("Settings")).assertIsDisplayed()
        assertEquals("no word breaks in the middle", emptyList<String>(), compose.brokenWords())
    }

    @Test fun aLongList_scrolls_andCollapses() = aLongList(1f, isDark = false)

    @Test fun aLongList_withLargeText_inDark() = aLongList(2f, isDark = true)
}
