package com.wittrplayer.app.data.settings

import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import com.wittrplayer.app.ui.screens.settings.SettingsUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniPlayerSizeTest {

    @Test
    fun `it is large until the user changes it, and the settings screen agrees`() {
        assertEquals(MiniPlayerSize.LARGE, emptyPreferences().miniPlayerSize)
        assertEquals(MiniPlayerSize.LARGE, SettingsUiState().miniPlayerSize)
        assertEquals(MiniPlayerSize.LARGE, preferencesOf(AppSettings.MINI_PLAYER_SIZE to "SOMETHING_ELSE").miniPlayerSize)
    }

    @Test
    fun `it is the bar at the bottom until the user chooses the floating look, and the settings screen agrees`() {
        assertFalse(emptyPreferences().isMiniPlayerFloating)
        assertFalse(SettingsUiState().isMiniPlayerFloating)
        assertTrue(preferencesOf(AppSettings.FLOATING_MINI_PLAYER to true).isMiniPlayerFloating)
        assertEquals("floating_mini_player", AppSettings.FLOATING_MINI_PLAYER.name)
        assertEquals("Floating mini player", com.wittrplayer.app.ui.screens.settings.FLOATING_MINI_PLAYER_TITLE)
        assertEquals("Shows the player as a card that floats above the list.", com.wittrplayer.app.ui.screens.settings.FLOATING_MINI_PLAYER_NOTE)
    }
}
