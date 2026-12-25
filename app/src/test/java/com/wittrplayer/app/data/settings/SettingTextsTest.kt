package com.wittrplayer.app.data.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the settings say. A switch explains below its title what it does: it never just says "On" or "Off", which it shows itself. */
class SettingTextsTest {

    private val switches = listOf(SharedSetting.AUTO_DELETE_PLAYED, SharedSetting.DOWNLOAD_ON_WIFI_ONLY, SharedSetting.ADD_AUTO_DOWNLOADS)

    @Test
    fun `every switch has an explanation`() {
        for (setting in switches) {
            val explanation = setting.explanation.orEmpty()
            assertTrue(setting.title, explanation.length > 20 && explanation.endsWith("."))
        }
        for (setting in NotificationSetting.entries) assertTrue(setting.title, setting.explanation.length > 20 && setting.explanation.endsWith("."))
    }

    @Test
    fun `what goes into My Episodes is worded for the user`() {
        assertEquals("What goes into My Episodes", SharedSetting.MY_EPISODES_HEADING)
        assertEquals("Episodes the app downloads for me", SharedSetting.ADD_AUTO_DOWNLOADS.title)
        assertEquals("New episodes that download automatically appear in My Episodes.", SharedSetting.ADD_AUTO_DOWNLOADS.explanation)
        assertEquals("Episodes I download myself", SharedSetting.ADD_MANUAL_DOWNLOADS_TITLE)
        assertEquals("Episodes you download by hand appear in My Episodes.", SharedSetting.ADD_MANUAL_DOWNLOADS_EXPLANATION)
    }

    /** The wording is new, the stored values are not: databases and backups have them. */
    @Test
    fun `the settings about My Episodes are stored as before`() {
        assertEquals("add_automatic_downloads_to_my_episodes", AppSettings.ADD_AUTO_DOWNLOADS.name)
        assertEquals("add_manual_downloads_to_my_episodes", AppSettings.ADD_MANUAL_DOWNLOADS.name)
        assertEquals("manual_downloads_on_top", AppSettings.MANUAL_DOWNLOADS_ON_TOP.name)
    }

    /** A podcast chooses between on, off and the global value, so there the two words are the choices. */
    @Test
    fun `a podcast still chooses between on, off and the global value`() {
        val setting = SharedSetting.ADD_AUTO_DOWNLOADS
        assertEquals(listOf("On", "Off", "Global default (on)"), listOf(setting.feedLabel(true, false), setting.feedLabel(false, true), setting.feedLabel(null, true)))
    }
}
