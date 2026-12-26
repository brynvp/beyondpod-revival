package com.wittrplayer.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.preferencesOf
import com.wittrplayer.app.data.backup.SettingsBackup
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.data.settings.MiniPlayerSize
import com.wittrplayer.app.data.settings.miniPlayerSize
import com.wittrplayer.app.ui.theme.WittrPlayerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import com.wittrplayer.app.data.settings.isMiniPlayerFloating
import org.junit.Rule
import org.junit.Test

class MiniPlayerTest {

    @get:Rule val compose = createComposeRule()

    private val events = mutableListOf<String>()
    private var size by mutableStateOf(MiniPlayerSize.SMALL)
    private var fontScale by mutableStateOf(1f)
    private var isFloating by mutableStateOf(false)
    private val title = "A long title of an episode that needs at least two lines on a phone, and then some more"

    private fun show(isDark: Boolean = false) = compose.setContent {
        WittrPlayerTheme(isDark) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                Column(Modifier.width(360.dp)) {
                    MiniPlayerBar(
                        size, title, "38 min left", null, isPlaying = false, progress = { 0.4f }, onTap = { events += "open" },
                        onRewind = { events += "back" }, onPlayPause = { events += "play" }, onForward = { events += "forward" },
                        isFloating = isFloating, onClose = { events += "close" }
                    )
                }
            }
        }
    }

    private fun height(): Float = compose.onNodeWithTag("mini_player").fetchSemanticsNode().size.height / compose.density.density

    private fun lines(): Int {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(title, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(results)
        return results.single().lineCount
    }

    @Test
    fun largeIsHalfAsTallAgain_withTwoLinesAndAButtonToSkipBack() {
        show()
        val small = height()
        assertEquals(1, lines())
        compose.onNodeWithContentDescription("Rewind").assertDoesNotExist()
        listOf("Play", "Fast forward").forEach { compose.onNodeWithContentDescription(it).performClick() }
        compose.onNodeWithText("38 min left").performClick()

        size = MiniPlayerSize.LARGE
        compose.waitForIdle()
        // The space for the buttons of Android is the same in both, so the player itself is a little more than half as tall again
        assertTrue("$small and ${height()}", height() - small in 30f..36f)
        assertEquals(2, lines())
        listOf("Rewind", "Play", "Fast forward").forEach { compose.onNodeWithContentDescription(it).performClick() }
        compose.onNodeWithText("38 min left").performClick()
        assertEquals(listOf("play", "forward", "open", "back", "play", "forward", "open"), events)
    }

    @Test
    fun withLargeText_itGrows_andKeepsItsButtons() {
        fontScale = 2f
        show(isDark = true)
        for (one in MiniPlayerSize.entries) {
            size = one
            compose.waitForIdle()
            compose.onNodeWithText("38 min left", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithContentDescription("Fast forward").assertIsDisplayed()
        }
    }

    @Test
    fun aBackupKeepsTheSize() {
        val json = SettingsBackup.toJson(preferencesOf(AppSettings.MINI_PLAYER_SIZE to MiniPlayerSize.SMALL.name))
        val restored = mutablePreferencesOf(AppSettings.MINI_PLAYER_SIZE to MiniPlayerSize.LARGE.name)
        SettingsBackup.parse(json, replace = true)(restored)
        assertEquals(MiniPlayerSize.SMALL, restored.miniPlayerSize)
    }

    @Test
    fun theFloatingLook_hasTheSameContentAndButtons_inBothSizes_andIsAsTall() {
        show()
        for (one in MiniPlayerSize.entries) {
            size = one
            isFloating = false
            compose.waitForIdle()
            val bar = height()
            val barLines = lines()
            isFloating = true
            compose.waitForIdle()
            // The bar keeps room for the buttons of Android inside it. The card stands above them, so it is that much lower and no more
            val least = if (one == MiniPlayerSize.LARGE) 96f else 64f
            assertTrue("$least, ${height()} and $bar", height() >= least - 0.5f && height() <= bar + 0.5f)
            assertEquals(barLines, lines())
            events.clear()
            val buttons = if (one == MiniPlayerSize.LARGE) listOf("Rewind", "Play", "Fast forward") else listOf("Play", "Fast forward")
            buttons.forEach { compose.onNodeWithContentDescription(it).performClick() }
            compose.onNodeWithText("38 min left").performClick()
            assertEquals(buttons.map { mapOf("Rewind" to "back", "Play" to "play", "Fast forward" to "forward")[it] } + "open", events)
        }
    }

    @Test
    fun withLargeText_theFloatingLookGrowsToo_inLightAndDark() {
        fontScale = 2f
        isFloating = true
        show(isDark = false)
        for (one in MiniPlayerSize.entries) {
            size = one
            compose.waitForIdle()
            compose.onNodeWithText("38 min left", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithContentDescription("Fast forward").assertIsDisplayed()
        }
    }

    @Test
    fun aScreenReaderCanCloseThePlayer_inBothLooks() {
        show()
        for (floating in listOf(false, true)) {
            isFloating = floating
            compose.waitForIdle()
            events.clear()
            val actions = compose.onNodeWithText("38 min left").fetchSemanticsNode().config[SemanticsActions.CustomActions]
            assertEquals(listOf(CLOSE_PLAYER), actions.map { it.label })
            compose.runOnUiThread { actions.single().action() }
            assertEquals(listOf("close"), events)
        }
    }

    @Test
    fun aBackupKeepsTheLook() {
        val json = SettingsBackup.toJson(preferencesOf(AppSettings.FLOATING_MINI_PLAYER to true))
        val restored = mutablePreferencesOf(AppSettings.FLOATING_MINI_PLAYER to false)
        SettingsBackup.parse(json, replace = true)(restored)
        assertTrue(restored.isMiniPlayerFloating)
        // A backup from before the setting leaves the bar, the default
        val older = mutablePreferencesOf()
        SettingsBackup.parse(SettingsBackup.toJson(preferencesOf(AppSettings.MINI_PLAYER_SIZE to MiniPlayerSize.SMALL.name)), replace = true)(older)
        assertFalse(older.isMiniPlayerFloating)
    }
}
