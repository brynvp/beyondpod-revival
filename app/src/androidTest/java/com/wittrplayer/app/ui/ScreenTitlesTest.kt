package com.wittrplayer.app.ui

import androidx.activity.compose.setContent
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
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule

/** A screen has one title bar. The frame around the screens once had one as well, so every title was there twice. */
class ScreenTitlesTest {

    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val titles = mapOf(
        Screen.MyEpisodes to "My Episodes", Screen.AllPublished to "Manage podcasts", Screen.Downloads to "Downloads",
        Screen.SmartPlaylists to "Smart Playlists", Screen.Settings to "Settings", Screen.PodcastSearch to "Search Podcasts",
        Screen.AddFeed to "Add Podcast", Screen.AddFolderFeed to "Add Folder", Screen.CategoryManagement to "Manage Categories",
        Screen.BackupRestore to "Backup & Restore", Screen.About to "About", Screen.Help to "Help", Screen.Licences to "Open-source licences"
    )

    /** The closed panels are there as well, but outside the screen. */
    private fun shown(description: String) = compose.onAllNodes(hasContentDescription(description, substring = true)).let { nodes ->
        nodes.fetchSemanticsNodes().indices.count { nodes[it].isDisplayed() }
    }

    private fun start(screen: MutableStateFlow<Screen?> = MutableStateFlow(null)) {
        compose.runOnUiThread { compose.activity.setContent { WittrPlayerTheme { AppShell(screen) } } }
        compose.waitUntil(10_000) { shown("Podcasts") == 1 }
    }

    @Test
    fun everyScreen_hasOneTitle_oneWayToLeaveIt_andUpNext() {
        val screen = MutableStateFlow<Screen?>(null)
        start(screen)
        for ((destination, title) in titles) {
            compose.runOnIdle { screen.value = destination }
            // The title is the highest place where the text stands, below the status bar and in the height of one bar
            val nodes = compose.onAllNodes(hasText(title))
            compose.waitUntil(10_000) { nodes.fetchSemanticsNodes().indices.any { nodes[it].isDisplayed() } }
            compose.waitForIdle()
            val isStart = destination == Screen.MyEpisodes
            assertEquals("$title: buttons of the left panel", if (isStart) 1 else 0, compose.onAllNodes(hasContentDescription("Podcasts")).fetchSemanticsNodes().size)
            assertEquals("$title: back buttons", if (isStart) 0 else 1, shown("Back"))
            assertEquals("$title: buttons of Up next", 1, shown("Up next, "))
            val barHeight = 64 * compose.density.density
            val inBar = nodes.fetchSemanticsNodes().indices.filter { nodes[it].isDisplayed() }
                .map { nodes[it].fetchSemanticsNode().boundsInRoot.top }
            assertEquals("$title: titles at $inBar", 1, inBar.count { it < 2 * barHeight })
        }
    }

    private fun tap(text: String) = compose.onAllNodes(hasText(text)).let { nodes ->
        compose.waitUntil("$text is shown", 10_000) { nodes.fetchSemanticsNodes().indices.any { nodes[it].isDisplayed() } }
        nodes[nodes.fetchSemanticsNodes().indices.first { nodes[it].isDisplayed() }].performClick()
    }

    /** Back or the arrow led back to the panel that the screen was opened from. A second Back closes it. */
    private fun leaveToThePanel(title: String, withArrow: Boolean) {
        if (withArrow) compose.onNodeWithContentDescription("Back").performClick() else compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil("$title leads back to its panel", 10_000) { shown("Close panel") == 1 && shown("Back") == 0 }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil("the panel closes after $title", 10_000) { shown("Close panel") == 0 && shown("Podcasts") == 1 }
    }

    /** From each button of both panels to its screen, which closes the panel, and with Back or the arrow to that panel again. */
    @Test
    fun theButtonsOfThePanels_leadToTheirScreens_andBackToThePanel() {
        start()
        val left = "Podcasts"
        val right = "Up next, "
        for ((panel, buttons, title) in listOf(
            Triple(left, listOf("Manage podcasts"), "Manage podcasts"), Triple(left, listOf("Add podcast", "Search podcasts"), "Search Podcasts"),
            Triple(left, listOf("Add podcast", "Add podcast by address"), "Add Podcast"), Triple(left, listOf("Add podcast", "Add folder"), "Add Folder"),
            Triple(right, listOf("Downloads"), "Downloads"), Triple(right, listOf("Playlists"), "Smart Playlists"),
            Triple(right, listOf("Help"), "Help"), Triple(right, listOf("About"), "About")
        )) {
            compose.onNode(hasContentDescription(panel, substring = panel == right)).performClick()
            buttons.forEach(::tap)
            compose.waitUntil("$title is open and the panel closed", 10_000) { shown("Back") == 1 && shown("Close panel") == 0 }
            compose.onAllNodes(hasText(title)).let { nodes -> assertTrue(title, nodes.fetchSemanticsNodes().indices.any { nodes[it].isDisplayed() }) }
            leaveToThePanel(title, withArrow = true)
            // The panel that comes back is the one it was opened from
            compose.onNode(hasContentDescription(panel, substring = panel == right)).performClick()
            buttons.forEach(::tap)
            compose.waitUntil("$title is open again", 10_000) { shown("Back") == 1 && shown("Close panel") == 0 }
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.waitUntil("$title leads back to its panel", 10_000) { shown("Close panel") == 1 }
            assertTrue("$title: the buttons of its own panel are shown", buttons.first().let { text ->
                compose.onAllNodes(hasText(text)).let { nodes -> nodes.fetchSemanticsNodes().indices.any { nodes[it].isDisplayed() } }
            })
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.waitUntil("the panel closes after $title", 10_000) { shown("Close panel") == 0 && shown("Podcasts") == 1 }
        }
        // Settings: the cog at the bottom of the left panel, and a word among the buttons of the right one
        for (panel in listOf(left, right)) {
            compose.onNode(hasContentDescription(panel, substring = panel == right)).performClick()
            if (panel == right) {
                assertEquals("no cog in the right panel", 0, shown("Settings"))
                tap("Settings")
            } else {
                val settings = compose.onAllNodes(hasContentDescription("Settings"))
                compose.waitUntil(10_000) { shown("Settings") == 1 }
                settings[settings.fetchSemanticsNodes().indices.first { settings[it].isDisplayed() }].performClick()
            }
            compose.waitUntil(10_000) { shown("Back") == 1 && shown("Close panel") == 0 }
            leaveToThePanel("Settings", withArrow = panel == left)
        }
    }

    @Test
    fun theMenuOfMyEpisodes_hasWhatTheBarHadBefore() {
        start()
        compose.onNodeWithContentDescription("Menu").performClick()
        for (item in listOf("Play All", "Shuffle", "Search podcasts", "Update all", "Clear My Episodes")) compose.onNode(hasText(item)).assertIsDisplayed()
        tap("Search podcasts")
        compose.waitUntil(10_000) { shown("Back") == 1 }
    }
}
