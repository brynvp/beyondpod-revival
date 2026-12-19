package mobi.beyondpod.revival.data.settings

import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import mobi.beyondpod.revival.ui.screens.settings.SettingsUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSettingsTest {

    @Test
    fun `wifi only is on until the user changes it, and the settings screen agrees`() {
        assertTrue(emptyPreferences().downloadOnWifiOnly)
        assertEquals(emptyPreferences().downloadOnWifiOnly, SettingsUiState().downloadOnWifiOnly)
    }

    @Test
    fun `a stored wifi only value wins over the default`() {
        assertFalse(preferencesOf(AppSettings.DOWNLOAD_ON_WIFI_ONLY to false).downloadOnWifiOnly)
        assertTrue(preferencesOf(AppSettings.DOWNLOAD_ON_WIFI_ONLY to true).downloadOnWifiOnly)
    }
}
