package com.wittrplayer.app.data.settings

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import kotlinx.coroutines.test.runTest
import com.wittrplayer.app.ui.screens.settings.SettingsUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSettingsTest {

    @Test
    fun `only downloads are wifi only until the user changes it, and the settings screen agrees`() {
        assertTrue(emptyPreferences().downloadOnWifiOnly)
        assertFalse(emptyPreferences().streamOnWifiOnly)
        assertEquals(emptyPreferences().downloadOnWifiOnly, SettingsUiState().shared.downloadOnWifiOnly)
        assertEquals(emptyPreferences().streamOnWifiOnly, SettingsUiState().streamOnWifiOnly)
    }

    @Test
    fun `stored values win over the defaults, each for its own setting`() {
        val prefs = preferencesOf(AppSettings.DOWNLOAD_ON_WIFI_ONLY to false, AppSettings.STREAM_ON_WIFI_ONLY to true)
        assertFalse(prefs.downloadOnWifiOnly)
        assertTrue(prefs.streamOnWifiOnly)
    }

    @Test
    fun `the notification switches show what the app does, also before the user changes one`() {
        assertEquals(NotificationSetting.entries.filter { emptyPreferences().isOn(it) }.toSet(), SettingsUiState().notifications)
        assertTrue(emptyPreferences().isOn(NotificationSetting.NEW_EPISODES))
        assertFalse(preferencesOf(NotificationSetting.NEW_EPISODES.key to false).isOn(NotificationSetting.NEW_EPISODES))
    }

    private suspend fun migrated(prefs: Preferences): Preferences {
        assertTrue(SplitWifiOnlyMigration.shouldMigrate(prefs))
        return SplitWifiOnlyMigration.migrate(prefs).also { assertFalse(SplitWifiOnlyMigration.shouldMigrate(it)) }
    }

    @Test
    fun `the value a user chose carries over to both settings`() = runTest {
        for (chosen in listOf(true, false)) {
            val prefs = migrated(preferencesOf(AppSettings.DOWNLOAD_ON_WIFI_ONLY to chosen))
            assertEquals(chosen, prefs.downloadOnWifiOnly)
            assertEquals(chosen, prefs.streamOnWifiOnly)
        }
    }

    @Test
    fun `users who never chose get the defaults, also after changing the download setting later`() = runTest {
        val prefs = migrated(emptyPreferences())
        assertTrue(prefs.downloadOnWifiOnly)
        assertFalse(prefs.streamOnWifiOnly)

        val later = prefs.toMutablePreferences().apply { this[AppSettings.DOWNLOAD_ON_WIFI_ONLY] = true }
        assertFalse(SplitWifiOnlyMigration.shouldMigrate(later))
    }

    @Test
    fun `only a new installation shows the welcome`() = runTest {
        suspend fun isDone(before: Preferences) = OnboardingMigration.migrate(before)[AppSettings.ONBOARDING_DONE]
        assertEquals(false, isDone(emptyPreferences()))
        assertEquals(true, isDone(preferencesOf(AppSettings.THEME to "dark")))
        assertEquals(false, OnboardingMigration.shouldMigrate(preferencesOf(AppSettings.ONBOARDING_DONE to false)))
        // The user finished it with an earlier version, or with this one
        assertEquals(false, OnboardingMigration.shouldMigrate(preferencesOf(AppSettings.ONBOARDING_DONE to true, AppSettings.THEME to "dark")))
    }

    @Test
    fun `the welcome goes on at the stored step`() {
        assertEquals(OnboardingStep.WELCOME, emptyPreferences().onboardingStep)
        OnboardingStep.entries.forEach { assertEquals(it, preferencesOf(AppSettings.ONBOARDING_STEP to it.name).onboardingStep) }
        assertEquals(OnboardingStep.WELCOME, preferencesOf(AppSettings.ONBOARDING_STEP to "SOMETHING_ELSE").onboardingStep)
    }
}
