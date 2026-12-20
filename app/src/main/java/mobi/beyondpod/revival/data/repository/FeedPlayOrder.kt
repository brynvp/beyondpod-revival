package mobi.beyondpod.revival.data.repository

import androidx.datastore.preferences.core.Preferences
import mobi.beyondpod.revival.data.local.entity.DownloadStrategy
import mobi.beyondpod.revival.data.local.entity.EpisodeEntity
import mobi.beyondpod.revival.data.local.entity.FeedEntity
import mobi.beyondpod.revival.data.settings.AppSettings

/**
 * Which episode follows another one when a feed is played: the newer one, which is up the list, or the older one.
 * Only for episodes played from their feed. A playlist and My Episodes play in the order they show.
 */
object FeedPlayOrder {

    /** A serial feed always goes on with the newer episode. Otherwise the feed's own setting, then the global one. */
    fun isNewerNext(feed: FeedEntity?, globalNewerNext: Boolean): Boolean =
        feed?.downloadStrategy == DownloadStrategy.DOWNLOAD_IN_ORDER || feed?.newerEpisodeNext ?: globalNewerNext

    /**
     * The queue for [episodes] of one feed, listed newest first, so that "next" in the queue is the episode that has
     * to follow. Goes by date alone: archived episodes are at the end of the list on screen, whatever their date.
     */
    fun queue(episodes: List<EpisodeEntity>, isNewerNext: Boolean): List<Long> {
        val newestFirst = episodes.sortedByDescending { it.pubDate }   // stable, so equal dates keep the list's order
        return (if (isNewerNext) newestFirst.asReversed() else newestFirst).map { it.id }
    }
}

/** "Next episode in a feed": true for the newer one, which is the default. */
val Preferences.newerEpisodeNext: Boolean get() = this[AppSettings.AUTOPLAY_NEWER_NEXT] ?: true
