package com.wittrplayer.app.ui

import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.wittrplayer.app.AppShell
import com.wittrplayer.app.MainActivity
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.ui.theme.WittrPlayerTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.Rule

/** A screen has one title bar. The frame around the screens once had one as well, so every title was there twice. */
class ScreenTitlesTest {

    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val inDrawer = mapOf(
        Screen.MyEpisodes to "My Episodes", Screen.AllPublished to "Feeds", Screen.Downloads to "Downloads",
        Screen.SmartPlaylists to "Smart Playlists", Screen.Settings to "Settings"
    )
    private val others = mapOf(
        Screen.PodcastSearch to "Search Podcasts", Screen.AddFeed to "Add Podcast", Screen.CategoryManagement to "Manage Categories",
        Screen.BackupRestore to "Backup & Restore", Screen.About to "About", Screen.Licences to "Open-source licences"
    )

    /** The drawer is there while it is closed, but outside the screen. */
    private fun shown(description: String) = compose.onAllNodes(hasContentDescription(description)).let { nodes ->
        nodes.fetchSemanticsNodes().indices.count { nodes[it].isDisplayed() }
    }

    @Test
    fun everyScreen_hasOneTitleAndOneWayToLeaveIt() {
        val screen = MutableStateFlow<Screen?>(null)
        compose.runOnUiThread { compose.activity.setContent { WittrPlayerTheme { AppShell(screen) } } }
        for ((destination, title) in inDrawer + others) {
            compose.runOnIdle { screen.value = destination }
            // The title is the highest place where the text stands, below the status bar and in the height of one bar
            val titles = compose.onAllNodes(hasText(title))
            compose.waitUntil(10_000) { titles.fetchSemanticsNodes().indices.any { titles[it].isDisplayed() } }
            compose.waitForIdle()
            assertEquals("$title: menu buttons", if (destination in inDrawer) 1 else 0, shown("Open menu"))
            assertEquals("$title: back buttons", if (destination in inDrawer) 0 else 1, shown("Back"))
            val barHeight = 64 * compose.density.density
            val inBar = titles.fetchSemanticsNodes().indices.filter { titles[it].isDisplayed() }
                .map { titles[it].fetchSemanticsNode().boundsInRoot.top }
            assertEquals("$title: titles at $inBar", 1, inBar.count { it < 3 * barHeight })
        }
    }

    @Test
    fun theMenuButton_opensTheDrawer_whichLeadsToTheSearch() {
        compose.runOnUiThread { compose.activity.setContent { WittrPlayerTheme { AppShell(MutableStateFlow(null)) } } }
        compose.onNodeWithContentDescription("Open menu").performClick()
        compose.onNode(hasText("Search Podcasts")).assertIsDisplayed().performClick()
        compose.waitUntil(10_000) { shown("Back") == 1 }
        compose.onAllNodes(hasContentDescription("Open menu")).assertCountEquals(0)
    }
}
