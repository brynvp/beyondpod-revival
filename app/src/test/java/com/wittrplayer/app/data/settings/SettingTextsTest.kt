package com.wittrplayer.app.data.settings

import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.FeedProblem
import com.wittrplayer.app.data.local.entity.NextEpisode
import com.wittrplayer.app.data.network.PrivateFeed
import com.wittrplayer.app.ui.screens.settings.everyHours
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertEquals(listOf("On", "Off", "Same as in Settings (on)"), listOf(setting.feedLabel(true, false), setting.feedLabel(false, true), setting.feedLabel(null, true)))
    }

    private val shared = listOf(
        SharedSetting.DOWNLOAD_STRATEGY, SharedSetting.DOWNLOAD_COUNT, SharedSetting.KEEP_AT_MOST, SharedSetting.DELETE_OLDER_THAN, SharedSetting.AUTO_DELETE_PLAYED,
        SharedSetting.DOWNLOAD_ON_WIFI_ONLY, SharedSetting.ADD_AUTO_DOWNLOADS, SharedSetting.PLAYBACK_SPEED, SharedSetting.NEXT_EPISODE, SharedSetting.SKIP_INTRO,
        SharedSetting.SKIP_OUTRO, SharedSetting.VOLUME_BOOST
    )

    /** "Feed" is a word of the trade. The user reads "podcast", and "podcast address" where the web address is meant. */
    @Test
    fun `no setting, notification or status says feed`() {
        @Suppress("UNCHECKED_CAST")
        val texts = shared.flatMap { setting ->
            setting as SharedSetting<Any>
            listOfNotNull(setting.title, setting.note, setting.explanation) + setting.options.map { setting.label(it) } + setting.feedLabel(null, setting.options.first())
        } + NotificationSetting.entries.flatMap { listOf(it.title, it.explanation) } + FeedProblem.entries.flatMap { listOf(it.text, it.label) } +
            TinketyTonk.entries.map { it.title } + PrivateFeed.UNPROTECTED_WARNING
        for (text in texts) assertFalse(text, text.contains("feed", ignoreCase = true) || text.contains("URL") || text.contains("RSS"))
    }

    @Test
    fun `the plainer names of part 2`() {
        assertEquals("What to download", SharedSetting.DOWNLOAD_STRATEGY.title)
        assertEquals(
            listOf("The newest episodes", "From the oldest, in order", "Don't download, I stream", "Only what I ask for"),
            listOf(DownloadStrategy.DOWNLOAD_NEWEST, DownloadStrategy.DOWNLOAD_IN_ORDER, DownloadStrategy.STREAM_NEWEST, DownloadStrategy.MANUAL)
                .map(SharedSetting.DOWNLOAD_STRATEGY.label)
        )
        assertEquals("How many new episodes to download", SharedSetting.DOWNLOAD_COUNT.title)
        assertEquals("Downloads to keep per podcast", SharedSetting.KEEP_AT_MOST.title)
        assertEquals("After an episode, play", SharedSetting.NEXT_EPISODE.title)
        assertEquals(listOf("The next newer one", "The next older one", "The next in the list"), NextEpisode.entries.map(SharedSetting.NEXT_EPISODE.label))
        assertEquals("Skip the start of every episode", SharedSetting.SKIP_INTRO.title)
        assertEquals("Skip the end of every episode", SharedSetting.SKIP_OUTRO.title)
        assertEquals("Same as in Settings (the newest episodes)", SharedSetting.DOWNLOAD_STRATEGY.feedLabel(null, DownloadStrategy.DOWNLOAD_NEWEST))
        assertEquals(listOf("Every hour", "Every 4 hours"), listOf(1, 4).map(::everyHours))
    }

    /** Only the words changed: databases, backups and settings files hold these names and numbers. */
    @Test
    fun `what is stored is what it was`() {
        assertEquals(
            listOf("GLOBAL", "DOWNLOAD_NEWEST", "DOWNLOAD_IN_ORDER", "STREAM_NEWEST", "MANUAL"), DownloadStrategy.entries.map { it.name }
        )
        assertEquals(listOf("NEWER" to 1, "OLDER" to 0, "AS_SHOWN" to 2), NextEpisode.entries.map { it.name to it.stored })
        assertEquals(
            listOf("global_download_strategy", "global_download_count", "global_max_keep", "next_episode_in_feed", "global_skip_intro_seconds", "global_skip_outro_seconds",
                "auto_update_enabled", "update_interval_hours", "pause_on_headphone_unplug", "continuous_playback", "tinkety_tonk"),
            listOf(AppSettings.GLOBAL_DOWNLOAD_STRATEGY, AppSettings.GLOBAL_DOWNLOAD_COUNT, AppSettings.GLOBAL_MAX_KEEP, AppSettings.NEXT_EPISODE,
                AppSettings.GLOBAL_SKIP_INTRO, AppSettings.GLOBAL_SKIP_OUTRO, AppSettings.AUTO_UPDATE_ENABLED, AppSettings.UPDATE_INTERVAL_HOURS,
                AppSettings.PAUSE_ON_HEADPHONE_UNPLUG, AppSettings.CONTINUOUS_PLAYBACK, AppSettings.TINKETY_TONK).map { it.name }
        )
    }

    /** The words changed, the stored names did not. */
    @Test
    fun `Tinkety tonk says when it is said, in the owner's words`() {
        assertEquals("Say \"Tinkety tonk\"", TinketyTonk.SETTING)
        assertEquals("A spoken sign-off when your listening ends.", TinketyTonk.EXPLANATION)
        assertEquals(listOf("Off", "When everything has finished", "After every episode"), TinketyTonk.entries.map { it.title })
        assertEquals(
            listOf(null, "After the last episode in Up next, or when the sleep timer stops playback", null), TinketyTonk.entries.map { it.line }
        )
        assertEquals("Never when you pause or stop yourself, and never while casting.", TinketyTonk.note(hasCast = true))
        // The build without Cast does not speak of casting
        assertEquals("Never when you pause or stop yourself.", TinketyTonk.note(hasCast = false))
        assertEquals(listOf("OFF", "END_OF_QUEUE", "EVERY_EPISODE"), TinketyTonk.entries.map { it.name })
    }
}
