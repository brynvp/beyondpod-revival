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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MiniPlayerTest {

    @get:Rule val compose = createComposeRule()

    private val events = mutableListOf<String>()
    private var size by mutableStateOf(MiniPlayerSize.SMALL)
    private var fontScale by mutableStateOf(1f)
    private val title = "A long title of an episode that needs at least two lines on a phone, and then some more"

    private fun show(isDark: Boolean = false) = compose.setContent {
        WittrPlayerTheme(isDark) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                Column(Modifier.width(360.dp)) {
                    MiniPlayerBar(
                        size, title, "38 min left", null, isPlaying = false, progress = { 0.4f }, onTap = { events += "open" },
                        onRewind = { events += "back" }, onPlayPause = { events += "play" }, onForward = { events += "forward" }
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
}
