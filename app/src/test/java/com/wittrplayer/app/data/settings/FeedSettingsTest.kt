package com.wittrplayer.app.data.settings

import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.NextEpisode
import com.wittrplayer.app.data.repository.nextEpisode
import org.junit.Assert.assertEquals
import org.junit.Test

class FeedSettingsTest {

    private val newFeed = FeedEntity(url = "u", title = "F")

    /** Every setting that a feed can have, as one line. */
    private fun FeedSettings.all() = listOf(
        downloadStrategy, downloadCount, maxEpisodesToKeep, deleteOlderThanDays, autoDeletePlayed, downloadOnWifiOnly, addAutoDownloads,
        playbackSpeed, skipIntroSeconds, skipOutroSeconds, volumeBoost, nextEpisodeSetting
    )

    private val changed = preferencesOf(
        AppSettings.GLOBAL_DOWNLOAD_STRATEGY to "MANUAL", AppSettings.GLOBAL_DOWNLOAD_COUNT to 3, AppSettings.GLOBAL_MAX_KEEP to 10,
        AppSettings.GLOBAL_DELETE_OLDER_THAN_DAYS to 30, AppSettings.AUTO_DELETE_PLAYED to true, AppSettings.DOWNLOAD_ON_WIFI_ONLY to false,
        AppSettings.ADD_AUTO_DOWNLOADS to false, AppSettings.GLOBAL_PLAYBACK_SPEED to 1.5f, AppSettings.GLOBAL_SKIP_INTRO to 15,
        AppSettings.GLOBAL_SKIP_OUTRO to 30, AppSettings.VOLUME_BOOST_GLOBAL to 4, AppSettings.AUTOPLAY_NEWER_NEXT to false
    )

    @Test
    fun `the defaults`() {
        val expected = listOf(DownloadStrategy.DOWNLOAD_NEWEST, 1, 5, 99999, false, true, true, 1f, 0, 0, 1, NextEpisode.NEWER)
        assertEquals(expected, FeedSettings(null, emptyPreferences()).all())
        assertEquals(expected, FeedSettings(newFeed, emptyPreferences()).all())
    }

    @Test
    fun `a new feed follows every global setting`() {
        val expected = listOf(DownloadStrategy.MANUAL, 3, 10, 30, true, false, false, 1.5f, 15, 30, 4, NextEpisode.OLDER)
        assertEquals(expected, FeedSettings(null, changed).all())
        assertEquals(expected, FeedSettings(newFeed, changed).all())
    }

    @Test
    fun `a feed's own setting comes first, also when it switches something off`() {
        val own = newFeed.copy(
            downloadStrategy = DownloadStrategy.STREAM_NEWEST, downloadCount = 0, maxEpisodesToKeep = 0, maxTrackAgeDays = 99999,
            autoDeletePlayed = false, downloadOnlyOnWifi = true, autoAddToMyEpisodes = true, playbackSpeed = 1f, skipIntroSeconds = 0,
            skipOutroSeconds = 0, playbackVolumeBoost = 1, nextEpisode = NextEpisode.AS_SHOWN
        )
        val settings = FeedSettings(own, changed)
        assertEquals(listOf(DownloadStrategy.STREAM_NEWEST, 0, 0, 99999, false, true, true, 1f, 0, 0, 1, NextEpisode.AS_SHOWN), settings.all())
        assertEquals(null, settings.keepLimit)
        assertEquals(null, settings.ageCutoffMs(now = 0))
    }

    @Test
    fun `the age limit counts back from now`() {
        assertEquals(-30L * 24 * 3600 * 1000, FeedSettings(newFeed, changed).ageCutoffMs(now = 0))
    }

    @Test
    fun `a serial feed always plays from old to new, whoever chose that`() {
        val older = preferencesOf(AppSettings.AUTOPLAY_NEWER_NEXT to false, AppSettings.GLOBAL_DOWNLOAD_STRATEGY to "DOWNLOAD_IN_ORDER")
        assertEquals(NextEpisode.NEWER, FeedSettings(newFeed, older).nextEpisode)
        assertEquals(NextEpisode.NEWER, FeedSettings(newFeed.copy(downloadStrategy = DownloadStrategy.DOWNLOAD_IN_ORDER, nextEpisode = NextEpisode.AS_SHOWN), changed).nextEpisode)
        assertEquals(NextEpisode.OLDER, FeedSettings(newFeed, changed).nextEpisode)
    }

    @Test
    fun `only downloads of the newest episodes join My Episodes`() {
        for (strategy in DownloadStrategy.entries) for (isOn in listOf(true, false, null)) {
            val feed = newFeed.copy(downloadStrategy = strategy, autoAddToMyEpisodes = isOn)
            val isNewest = strategy == DownloadStrategy.GLOBAL || strategy == DownloadStrategy.DOWNLOAD_NEWEST
            assertEquals("$strategy $isOn", isNewest && isOn != false, FeedSettings(feed, emptyPreferences()).addsDownloadsToMyEpisodes)
        }
    }

    @Test
    fun `an unknown strategy in the settings is the default`() {
        for (name in listOf("GLOBAL", "SOMETHING")) assertEquals(
            DownloadStrategy.DOWNLOAD_NEWEST, FeedSettings(null, preferencesOf(AppSettings.GLOBAL_DOWNLOAD_STRATEGY to name)).downloadStrategy
        )
    }

    @Test
    fun `a feed that follows the global setting shows its value`() {
        assertEquals("Same as in Settings (5 episodes)", SharedSetting.KEEP_AT_MOST.feedLabel(null, 5))
        assertEquals("Same as in Settings (Wi-Fi only)", SharedSetting.DOWNLOAD_ON_WIFI_ONLY.feedLabel(null, true))
        assertEquals("Same as in Settings (the next newer one)", SharedSetting.NEXT_EPISODE.feedLabel(null, NextEpisode.NEWER))
        assertEquals("Same as in Settings (never)", SharedSetting.DELETE_OLDER_THAN.feedLabel(null, 99999))
        assertEquals("Same as in Settings (the newest episodes)", SharedSetting.DOWNLOAD_STRATEGY.feedLabel(null, DownloadStrategy.DOWNLOAD_NEWEST))
        assertEquals("1 episode", SharedSetting.DOWNLOAD_COUNT.feedLabel(1, 5))
        assertEquals("Off", SharedSetting.VOLUME_BOOST.feedLabel(1, 4))
    }

    @Test
    fun `a feed can have its own keep limit and follow the global age limit, and the other way round`() {
        val ownKeep = FeedSettings(newFeed.copy(maxEpisodesToKeep = 20), changed)
        assertEquals(20 to 30, ownKeep.keepLimit to ownKeep.deleteOlderThanDays)
        val ownAge = FeedSettings(newFeed.copy(maxTrackAgeDays = 90), changed)
        assertEquals(10 to 90, ownAge.keepLimit to ownAge.deleteOlderThanDays)
        val noKeep = FeedSettings(newFeed.copy(maxEpisodesToKeep = 0), changed)
        assertEquals(null to 30, noKeep.keepLimit to noKeep.deleteOlderThanDays)
        val noAge = FeedSettings(newFeed.copy(maxTrackAgeDays = FeedSettings.NEVER), changed)
        assertEquals(10 to null, noAge.keepLimit to noAge.ageCutoffMs(now = 0))
    }

    @Test
    fun `a choice from before there were three keeps its meaning until the user chooses again`() {
        for ((isNewer, expected) in listOf(true to NextEpisode.NEWER, false to NextEpisode.OLDER)) {
            assertEquals(expected, preferencesOf(AppSettings.AUTOPLAY_NEWER_NEXT to isNewer).nextEpisode)
            for (chosen in NextEpisode.entries) assertEquals(
                chosen, preferencesOf(AppSettings.AUTOPLAY_NEWER_NEXT to isNewer, AppSettings.NEXT_EPISODE to chosen.name).nextEpisode
            )
        }
        assertEquals(NextEpisode.NEWER, preferencesOf(AppSettings.NEXT_EPISODE to "SOMETHING").nextEpisode)
    }

    @Test
    fun `an age limit of less than a day, from a file that was changed by hand, deletes nothing`() {
        fun cutoff(days: Int) = FeedSettings(null, preferencesOf(AppSettings.GLOBAL_DELETE_OLDER_THAN_DAYS to days)).ageCutoffMs(now = 10L * 86_400_000L)
        assertEquals(9L * 86_400_000L, cutoff(1))
        assertEquals(null, cutoff(0))
        assertEquals(null, cutoff(-5))
        assertEquals(null, cutoff(FeedSettings.NEVER))
        assertEquals(null, FeedSettings(newFeed.copy(maxTrackAgeDays = -1), emptyPreferences()).ageCutoffMs(now = 10L * 86_400_000L))
    }
}
