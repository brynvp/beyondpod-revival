package com.wittrplayer.app.data.settings

import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.NextEpisode
import com.wittrplayer.app.service.IntroOutroPolicy
import com.wittrplayer.app.service.PlaybackSpeedPolicy

/**
 * A setting that is both global and per feed. The settings screen and the feed screen take the title, the options and
 * their wording from here, so the two always match. [FeedSettings] decides which value applies.
 */
class SharedSetting<T : Any>(
    val title: String, val options: List<T>, val note: String? = null, val explanation: String? = null, val label: (T) -> String
) {

    /** The value of a feed, where null follows the global setting. */
    fun feedLabel(own: T?, global: T): String = own?.let(label) ?: "Global default (${label(global).inSentence()})"

    private fun String.inSentence() = if (startsWith("Wi-Fi")) this else replaceFirstChar { it.lowercase() }

    companion object {
        private const val DEFERRED =
            "Nothing is deleted now. The new limit applies the next time feeds update or a download finishes."
        private val ON_OFF = listOf(true, false)

        private fun onOff(isOn: Boolean) = if (isOn) "On" else "Off"
        private fun episodes(n: Int) = if (n == 1) "1 episode" else "$n episodes"
        private fun seconds(n: Int) = if (n == 0) "Off" else "$n seconds"

        val DOWNLOAD_STRATEGY = SharedSetting(
            "Download strategy", DownloadStrategy.entries - DownloadStrategy.GLOBAL,
            "Newest suits most podcasts. In order starts at the oldest episode, for a series."
        ) {
            when (it) {
                DownloadStrategy.DOWNLOAD_IN_ORDER -> "Download in order"
                DownloadStrategy.STREAM_NEWEST     -> "Stream newest"
                DownloadStrategy.MANUAL            -> "Manual"
                else                               -> "Download newest"
            }
        }
        val DOWNLOAD_COUNT = SharedSetting("Download latest", listOf(0, 1, 3, 5, 10, 20)) { if (it == 0) "Off" else episodes(it) }
        val KEEP_AT_MOST = SharedSetting(
            "Keep at most", listOf(1, 3, 5, 10, 20, 50, 0), "$DEFERRED Unplayed episodes that you download yourself are kept as well."
        ) { if (it == 0) "No limit" else episodes(it) }
        val DELETE_OLDER_THAN = SharedSetting(
            "Delete episodes older than", listOf(7, 30, 90, 180, 365, FeedSettings.NEVER),
            "$DEFERRED Unplayed episodes that you download yourself are kept."
        ) {
            when (it) {
                7    -> "1 week"
                30   -> "1 month"
                90   -> "3 months"
                180  -> "6 months"
                365  -> "1 year"
                else -> if (it >= FeedSettings.NEVER) "Never" else "$it days"
            }
        }
        // A switch on the settings screen shows its explanation, never "On" or "Off". The labels are for the choice that a podcast has
        val AUTO_DELETE_PLAYED = SharedSetting(
            "Auto-delete played episodes", ON_OFF,
            explanation = "The download of an episode is deleted when you have played it. Protected episodes are kept.", label = ::onOff
        )
        val DOWNLOAD_ON_WIFI_ONLY = SharedSetting(
            "Download on Wi-Fi only", ON_OFF, explanation = "Episodes download on Wi-Fi, not on mobile data or another connection with a data limit."
        ) { if (it) "Wi-Fi only" else "Any connection" }

        /** The heading of the two settings about My Episodes, on the settings screen and on that of a podcast. */
        const val MY_EPISODES_HEADING = "What goes into My Episodes"
        val ADD_AUTO_DOWNLOADS = SharedSetting(
            "Episodes the app downloads for me", ON_OFF, explanation = "New episodes that download automatically appear in My Episodes.", label = ::onOff
        )
        const val ADD_MANUAL_DOWNLOADS_TITLE = "Episodes I download myself"
        const val ADD_MANUAL_DOWNLOADS_EXPLANATION = "Episodes you download by hand appear in My Episodes."

        val PLAYBACK_SPEED = SharedSetting(
            "Playback speed", PlaybackSpeedPolicy.SPEEDS,
            "A playlist's own speed comes first, then the podcast's, then the global one.", label = PlaybackSpeedPolicy::label
        )
        val NEXT_EPISODE = SharedSetting(
            "Next episode in a feed", NextEpisode.entries,
            "“In the order shown” plays down the list, in the order that you chose with “Sort by” in the podcast. " +
                "Feeds that download in order always play from old to new."
        ) {
            when (it) {
                NextEpisode.NEWER    -> "Newer"
                NextEpisode.OLDER    -> "Older"
                NextEpisode.AS_SHOWN -> "In the order shown"
            }
        }
        val SKIP_INTRO = SharedSetting("Skip intro", IntroOutroPolicy.SECONDS, "Start every episode after this many seconds.", label = ::seconds)
        val SKIP_OUTRO = SharedSetting("Skip outro", IntroOutroPolicy.SECONDS, "Finish every episode this many seconds before its end.", label = ::seconds)
        val VOLUME_BOOST = SharedSetting("Volume boost", (1..10).toList()) { if (it <= 1) "Off" else "+${it - 1} dB" }
    }
}
