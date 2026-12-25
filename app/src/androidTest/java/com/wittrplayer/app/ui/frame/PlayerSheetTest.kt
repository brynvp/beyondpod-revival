package com.wittrplayer.app.ui.frame

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import com.wittrplayer.app.ui.theme.WittrPlayerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * The full player comes up from the mini player and goes back into it. It follows the finger, a short or slow drag changes nothing, and its
 * up and down never take a sideways swipe, the slider or a scrolling list.
 */
class PlayerSheetTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var state: PlayerSheetState
    private var isDark by mutableIntStateOf(0)
    private var contentColour = androidx.compose.ui.graphics.Color.Unspecified
    private var slider by mutableFloatStateOf(0.2f)
    private var isTall by mutableIntStateOf(0)

    @Before
    fun show() = compose.setContent {
        WittrPlayerTheme(darkTheme = isDark == 1) {
            state = rememberPlayerSheetState()
            var height by remember { mutableIntStateOf(0) }
            var mini by remember { mutableIntStateOf(0) }
            Box(Modifier.fillMaxSize().onSizeChanged { height = it.height }) {
                Text("Screen below")
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(90.dp).onSizeChanged { mini = it.height }.testTag("mini")
                        .dragsPlayer(state) { (height - mini).toFloat() }.clickable { state.open() }
                )
                PlayerSheet(state, height, mini) {
                    contentColour = androidx.compose.material3.LocalContentColor.current
                    Column(Modifier.fillMaxSize()) {
                        // Like the title bar of the player: its own height, and room for a status bar of 40dp above it
                        Box(Modifier.fillMaxWidth().testTag("bar").windowInsetsPadding(WindowInsets(top = 40.dp)).height(60.dp))
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                            Text("Player", Modifier.height(120.dp))
                            Slider(slider, { slider = it }, Modifier.testTag("slider"))
                            Box(Modifier.fillMaxWidth().height(if (isTall == 1) 3000.dp else 200.dp).testTag("rest"))
                            Text("End of the player")
                        }
                    }
                }
            }
        }
    }

    private fun screenHeight(): Int = compose.onRoot().fetchSemanticsNode().size.height

    private fun part(): Float = compose.runOnIdle { state.part }
    private fun isOpen(): Boolean = compose.runOnIdle { state.isOpen }

    private fun open() {
        compose.onNodeWithTag("mini").performClick()
        compose.waitUntil(5_000) { state.part == 1f }
    }

    @Test
    fun aTap_opensIt_andBackClosesIt() {
        assertEquals(0f, part())
        compose.onNodeWithText("Player").assertDoesNotExist()   // nothing of it for a screen reader while it is closed
        open()
        compose.onNodeWithText("Player").assertExists()
        Espresso.pressBack()
        compose.waitUntil(5_000) { state.part == 0f }
        assertTrue(!isOpen())
    }

    @Test
    fun draggingTheMiniPlayerUp_bringsThePlayerAlongWithTheFinger() {
        var halfway = 0f
        val step = screenHeight() * 0.04f   // by the size of the screen: the emulators differ
        compose.onNodeWithTag("mini").performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(0f, -step), 20) }
        }
        compose.runOnIdle { halfway = state.part }
        assertTrue("it has come up with the finger: $halfway", halfway > 0.15f && halfway < 1f)
        compose.onNodeWithTag("mini").performTouchInput {
            repeat(20) { moveBy(Offset(0f, -step), 20) }
            up()
        }
        compose.waitUntil(5_000) { state.part == 1f }
        assertTrue(isOpen())
    }

    @Test
    fun aShortOrSlowDrag_goesBackToWhereItWas() {
        val step = screenHeight() * 0.012f
        compose.onNodeWithTag("mini").performTouchInput {
            down(center)
            repeat(8) { moveBy(Offset(0f, -step), 120) }   // a tenth of the way, slowly
            up()
        }
        compose.waitUntil(5_000) { state.part == 0f }
        assertTrue(!isOpen())

        open()
        compose.onNodeWithText("Player").performTouchInput {
            down(center)
            repeat(8) { moveBy(Offset(0f, step), 120) }
            up()
        }
        compose.waitUntil(5_000) { state.part == 1f }
        assertTrue(isOpen())
    }

    @Test
    fun draggingThePlayerDown_closesIt() {
        open()
        compose.onNodeWithText("Player").performTouchInput { swipe(center, center + Offset(0f, height * 6f), 200) }
        compose.waitUntil(5_000) { state.part == 0f }
        assertTrue(!isOpen())
    }

    @Test
    fun sidewaysSwipes_andTheSlider_leaveThePlayerWhereItIs() {
        open()
        compose.onNodeWithTag("rest").performTouchInput { swipe(centerLeft + Offset(40f, 0f), centerRight - Offset(40f, 0f), 200) }
        compose.onNodeWithTag("rest").performTouchInput { swipe(centerRight - Offset(40f, 0f), centerLeft + Offset(40f, 0f), 200) }
        assertEquals(1f, part())

        compose.onNodeWithTag("slider").performTouchInput { swipe(centerLeft + Offset(20f, 0f), centerRight - Offset(20f, 0f), 300) }
        assertEquals(1f, part())
        assertTrue("the slider followed the finger: $slider", slider > 0.6f)
    }

    @Test
    fun aPlayerThatScrolls_scrollsFirst_andOnlyGoesDownFromItsTop() {
        compose.runOnIdle { isTall = 1 }
        val screen = screenHeight()
        open()
        compose.onNodeWithTag("rest").performTouchInput { swipe(center, center - Offset(0f, screen * 0.5f), 300) }   // scrolls down the content
        assertEquals(1f, part())
        assertTrue("scrolled out of view", !compose.onNodeWithText("Player").isDisplayed())
        compose.onNodeWithTag("rest").performTouchInput { swipe(center, center + Offset(0f, screen * 0.15f), 300) }   // scrolls back a little
        assertEquals(1f, part())
    }

    /** The bar of the player once kept the room for the status bar on its way down, so it looked taller there than at the top. */
    @Test
    fun theTitleBar_givesUpTheRoomForTheStatusBar_asFarAsThePlayerIsDown() {
        fun barHeight() = compose.onNodeWithTag("bar").fetchSemanticsNode().size.height.toFloat()
        val density = compose.density.density
        open()
        assertEquals("at the top, with the status bar over it", 100 * density, barHeight(), 1.5f)

        val screen = screenHeight()
        compose.onNodeWithText("Player").performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(0f, screen * 0.03f), 20) }
        }
        compose.waitForIdle()
        assertTrue("it is on its way down: ${state.part}", part() < 0.95f && part() > 0f)
        assertEquals("on its way, below the status bar", 60 * density, barHeight(), 1.5f)
        compose.onNodeWithText("Player").performTouchInput {
            repeat(10) { moveBy(Offset(0f, -screen * 0.04f), 20) }
            up()
        }
        compose.waitUntil(5_000) { state.part == 1f }
        assertEquals("back at the top", 100 * density, barHeight(), 1.5f)
    }

    /** The player once had black text and icons on its dark background: it stands on no Surface that sets their colour. */
    @Test
    fun whatIsOnThePlayer_hasTheColourThatGoesWithItsBackground() {
        open()
        compose.runOnIdle { assertEquals(com.wittrplayer.app.ui.theme.LightColors.onBackground, contentColour) }
        compose.runOnIdle { isDark = 1 }
        compose.runOnIdle { assertEquals(com.wittrplayer.app.ui.theme.DarkColors.onBackground, contentColour) }
    }
}
