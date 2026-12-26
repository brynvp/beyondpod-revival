package com.wittrplayer.app.ui.screens.settings

import android.os.Build
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.datastore.preferences.core.edit
import com.wittrplayer.app.AppShell
import com.wittrplayer.app.MainActivity
import com.wittrplayer.app.data.settings.AppColour
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.data.settings.appColour
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.ui.theme.WittrPlayerTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** The settings screen: what goes into My Episodes, an explanation under every switch, and the theme and colour of the app. */
class SettingsScreenTest {

    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val settings get() = compose.activity.dataStore
    private var colourBefore: String? = null

    @Before
    fun open() {
        colourBefore = runBlocking { settings.data.first()[AppSettings.COLOUR] }
        compose.runOnUiThread { compose.activity.setContent { WittrPlayerTheme { AppShell(MutableStateFlow<Screen?>(Screen.Settings)) } } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Skip back").fetchSemanticsNodes().isNotEmpty() }
    }

    @After
    fun putBack(): Unit = runBlocking {
        settings.edit { prefs -> colourBefore?.let { prefs[AppSettings.COLOUR] = it } ?: prefs.remove(AppSettings.COLOUR) }
    }

    /** The list of the settings. The two panels have lists as well. */
    private val list: SemanticsNodeInteraction by lazy {
        val all = compose.onAllNodes(hasScrollToNodeAction())
        all[all.fetchSemanticsNodes().indexOfFirst { node -> node.boundsInRoot.top > 0f && node.boundsInRoot.width > 0f && node.layoutInfo.isPlaced && hasSkipBack(node) }]
    }

    private fun hasSkipBack(node: androidx.compose.ui.semantics.SemanticsNode): Boolean =
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "Skip back" } || node.children.any(::hasSkipBack)

    private fun find(text: String) {
        list.performScrollToNode(hasText(text))
        compose.waitForIdle()
    }

    @Test
    fun whatGoesIntoMyEpisodes_hasItsOwnHeading_andTheNewWords() {
        for (text in listOf(
            "What goes into My Episodes", "Episodes the app downloads for me", "New episodes that download automatically appear in My Episodes.",
            "Episodes I download myself", "Episodes you download by hand appear in My Episodes."
        )) {
            find(text)
            compose.onNodeWithText(text).assertExists()
        }
        for (old in listOf("Add automatic downloads to My Episodes", "Add manual downloads to My Episodes")) compose.onNodeWithText(old).assertDoesNotExist()
    }

    /** Every row with a switch has its title and a sentence below it, and neither is "On" or "Off". */
    @Test
    fun everySwitch_saysWhatItDoes() {
        val isSwitch = SemanticsMatcher("is a switch") { it.config.getOrNull(SemanticsProperties.Role) == Role.Switch }
        val seen = mutableSetOf<String>()
        repeat(30) {
            val rows = compose.onAllNodes(isSwitch, useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { it.parent }
            for (row in rows) {
                val texts = row.children.flatMap { child -> listOf(child) + child.children }
                    .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
                if (texts.isEmpty()) continue
                assertTrue("a title and an explanation: $texts", texts.size >= 2 && texts.last().length > 20)
                assertTrue("never On or Off: $texts", texts.none { it == "On" || it == "Off" })
                seen += texts.first()
            }
            list.performTouchInputSwipeUp()
        }
        assertTrue("found the switches of every section: $seen", seen.containsAll(listOf("Skip silence", "Check for new episodes automatically", "Download on Wi-Fi only", "New episodes")))
    }

    private fun SemanticsNodeInteraction.performTouchInputSwipeUp() {
        val height = fetchSemanticsNode().size.height
        performTouchInput { swipeUp(startY = height * 0.7f, endY = height * 0.3f, durationMillis = 150) }
        compose.waitForIdle()
    }

    @Test
    fun theTheme_saysWhatSystemMeansNow_andTheColourCanBeChosen() {
        find("Theme")
        val shown = compose.onAllNodes(hasText("System (", substring = true)).fetchSemanticsNodes()
        if (shown.isNotEmpty()) assertTrue(shown.any { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "System (light now)" || it.text == "System (dark now)" }
        })
        compose.onNodeWithText("Theme").performClick()
        // In the row behind the choices, and as the first choice
        assertEquals(2, compose.onAllNodes(hasText("System (light now)") or hasText("System (dark now)")).fetchSemanticsNodes().size)
        compose.onNodeWithText("Cancel").performClick()

        find("Colour")
        compose.onNodeWithText("Colour").performClick()
        val choices = AppColour.available(Build.VERSION.SDK_INT)
        for (choice in choices) assertTrue(choice.title, compose.onAllNodesWithText(choice.title).fetchSemanticsNodes().isNotEmpty())
        assertEquals("My phone's colours only from Android 12", Build.VERSION.SDK_INT >= 31, AppColour.PHONE in choices)
        compose.onAllNodesWithText("Blue").let { nodes -> nodes[nodes.fetchSemanticsNodes().indices.last { nodes[it].isDisplayed() }].performClick() }
        compose.waitUntil("the choice is stored", 10_000) { runBlocking { settings.data.first().appColour } == AppColour.BLUE }
    }
}
