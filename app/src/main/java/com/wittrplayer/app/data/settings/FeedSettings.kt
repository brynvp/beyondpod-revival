package com.wittrplayer.app.data.settings

import androidx.datastore.preferences.core.Preferences
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.NextEpisode
import com.wittrplayer.app.data.repository.nextEpisode

/**
 * The settings that apply to [feed]: its own, or else the global ones. Without a feed, the global ones. The only place
 * that decides this, for the code that applies a setting and the screens that show it. The playback speed also depends
 * on the playlist, see [com.wittrplayer.app.service.PlaybackSpeedPolicy].
 */
class FeedSettings(feed: FeedEntity?, prefs: Preferences) {

    /** Never [DownloadStrategy.GLOBAL]. */
    val downloadStrategy: DownloadStrategy = feed?.downloadStrategy?.takeIf { it != DownloadStrategy.GLOBAL } ?: prefs.globalDownloadStrategy

    val downloadCount: Int = feed?.downloadCount ?: prefs[AppSettings.GLOBAL_DOWNLOAD_COUNT] ?: 1

    /** 0 = no limit */
    val maxEpisodesToKeep: Int = feed?.maxEpisodesToKeep ?: prefs[AppSettings.GLOBAL_MAX_KEEP] ?: 5

    /** [NEVER] = no limit */
    val deleteOlderThanDays: Int = feed?.maxTrackAgeDays ?: prefs[AppSettings.GLOBAL_DELETE_OLDER_THAN_DAYS] ?: NEVER

    val autoDeletePlayed: Boolean = feed?.autoDeletePlayed ?: prefs[AppSettings.AUTO_DELETE_PLAYED] ?: false
    val downloadOnWifiOnly: Boolean = feed?.downloadOnlyOnWifi ?: prefs.downloadOnWifiOnly
    val addAutoDownloads: Boolean = feed?.autoAddToMyEpisodes ?: prefs[AppSettings.ADD_AUTO_DOWNLOADS] ?: true

    val playbackSpeed: Float = feed?.playbackSpeed ?: prefs[AppSettings.GLOBAL_PLAYBACK_SPEED] ?: 1f
    val skipIntroSeconds: Int = feed?.skipIntroSeconds ?: prefs[AppSettings.GLOBAL_SKIP_INTRO] ?: 0
    val skipOutroSeconds: Int = feed?.skipOutroSeconds ?: prefs[AppSettings.GLOBAL_SKIP_OUTRO] ?: 0

    /** 1 = off. In a feed 0 means the global setting, and there 0 is off as well. */
    val volumeBoost: Int = (feed?.playbackVolumeBoost?.takeIf { it > 0 } ?: prefs[AppSettings.VOLUME_BOOST_GLOBAL] ?: 0).coerceAtLeast(1)

    /** The setting itself. Use [nextEpisode] to play. */
    val nextEpisodeSetting: NextEpisode = feed?.nextEpisode ?: prefs.nextEpisode

    /** A serial feed always goes on with the newer episode. */
    val nextEpisode: NextEpisode = if (downloadStrategy == DownloadStrategy.DOWNLOAD_IN_ORDER) NextEpisode.NEWER else nextEpisodeSetting

    /** Null = no limit */
    val keepLimit: Int? get() = maxEpisodesToKeep.takeIf { it > 0 }

    /** Episodes published before this are too old. Null = no limit */
    fun ageCutoffMs(now: Long): Long? =
        // Less than a day cannot be chosen. A backup that was changed by hand must not delete everything with it.
        if (deleteOlderThanDays >= NEVER || deleteOlderThanDays < 1) null else now - deleteOlderThanDays * 86_400_000L

    /** Only the strategy that downloads the newest episodes adds them to My Episodes (§7.5). */
    val addsDownloadsToMyEpisodes: Boolean get() = addAutoDownloads && downloadStrategy == DownloadStrategy.DOWNLOAD_NEWEST

    companion object {
        const val NEVER = 99999
    }
}

private val Preferences.globalDownloadStrategy: DownloadStrategy
    get() = DownloadStrategy.entries.firstOrNull { it.name == this[AppSettings.GLOBAL_DOWNLOAD_STRATEGY] && it != DownloadStrategy.GLOBAL }
        ?: DownloadStrategy.DOWNLOAD_NEWEST
