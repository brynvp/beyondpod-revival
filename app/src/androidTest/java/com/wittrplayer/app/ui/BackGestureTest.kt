package com.wittrplayer.app.ui

import androidx.activity.BackEventCompat
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.wittrplayer.app.AppShell
import com.wittrplayer.app.MainActivity
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.ui.theme.WittrPlayerTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * A Back gesture inside the app never makes the screen smaller. The navigation library does that by default, which showed a screen
 * shrinking for a moment at every Back. Only Android's own animation is left, for the Back that leaves the app.
 */
class BackGestureTest {

    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun shownBounds(text: String): Rect? = compose.onAllNodes(hasText(text)).let { nodes ->
        nodes.fetchSemanticsNodes().indices.firstOrNull { nodes[it].isDisplayed() }?.let { nodes[it].fetchSemanticsNode().boundsInRoot }
    }

    @Test
    fun aBackGestureOnAScreen_leavesItsSize() {
        val screen = MutableStateFlow<Screen?>(null)
        compose.runOnUiThread { compose.activity.setContent { WittrPlayerTheme { AppShell(screen) } } }
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("Podcasts")).fetchSemanticsNodes().isNotEmpty() }
        for ((destination, title) in listOf(Screen.Settings to "Settings", Screen.Downloads to "Downloads", Screen.About to "About")) {
            compose.runOnIdle { screen.value = destination }
            compose.waitUntil("$title is open", 10_000) { shownBounds(title) != null && compose.onAllNodes(hasContentDescription("Back")).fetchSemanticsNodes().size == 1 }
            compose.waitForIdle()
            val before = shownBounds(title)!!

            val back = compose.activity.onBackPressedDispatcher
            compose.runOnUiThread {
                back.dispatchOnBackStarted(BackEventCompat(0f, 600f, 0f, BackEventCompat.EDGE_LEFT))
                back.dispatchOnBackProgressed(BackEventCompat(200f, 600f, 0.6f, BackEventCompat.EDGE_LEFT))
            }
            compose.waitForIdle()
            Thread.sleep(300)
            assertEquals("$title during the gesture", before, compose.runOnIdle { shownBounds(title) })

            compose.runOnUiThread { back.dispatchOnBackCancelled() }
            compose.waitForIdle()
            assertEquals("$title after the gesture was given up", before, shownBounds(title))
            compose.runOnUiThread { back.onBackPressed() }
            compose.waitUntil("$title closes", 10_000) { compose.onAllNodes(hasContentDescription("Back")).fetchSemanticsNodes().isEmpty() }
        }
    }
}
