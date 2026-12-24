package com.wittrplayer.app.data.settings

import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import com.wittrplayer.app.ui.screens.settings.SettingsUiState
import org.junit.Assert.assertEquals
import org.junit.Test

class MiniPlayerSizeTest {

    @Test
    fun `it is large until the user changes it, and the settings screen agrees`() {
        assertEquals(MiniPlayerSize.LARGE, emptyPreferences().miniPlayerSize)
        assertEquals(MiniPlayerSize.LARGE, SettingsUiState().miniPlayerSize)
        assertEquals(MiniPlayerSize.LARGE, preferencesOf(AppSettings.MINI_PLAYER_SIZE to "SOMETHING_ELSE").miniPlayerSize)
    }
}
