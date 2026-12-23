package com.wittrplayer.app.data.repository

import androidx.datastore.preferences.core.Preferences
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.EpisodeSummary
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.settings.AppSettings

/**
 * Which episode follows another one when a feed is played: the newer one, which is up the list, or the older one.
 * Only for episodes played from their feed. A playlist and My Episodes play in the order they show.
 */
object FeedPlayOrder {

    /** A serial feed always goes on with the newer episode. Otherwise the feed's own setting, then the global one. */
    fun isNewerNext(feed: FeedEntity?, globalNewerNext: Boolean): Boolean =
        feed?.downloadStrategy == DownloadStrategy.DOWNLOAD_IN_ORDER || feed?.newerEpisodeNext ?: globalNewerNext

    /** The most episodes of a feed that go in the queue at once. A feed can have thousands. */
    const val MAX_QUEUE = 15

    /**
     * The queue when [tappedId] is tapped in the list of its feed: that episode and the ones that follow it. Nothing
     * from before it.
     */
    fun queueFrom(tappedId: Long, episodes: List<EpisodeSummary>, isNewerNext: Boolean): List<Long> =
        inOrder(episodes, isNewerNext).map { it.id }.dropWhile { it != tappedId }.take(MAX_QUEUE)

    /**
     * The queue for "Play All" on a feed: the newest unfinished episodes, in play order. A serial feed starts at its
     * oldest unfinished episode instead.
     */
    fun playAll(episodes: List<EpisodeSummary>, isNewerNext: Boolean, isSerial: Boolean): List<Long> {
        val unfinished = inOrder(episodes, isNewerNext).filterNot { it.isFinished }
        return (if (isNewerNext && !isSerial) unfinished.takeLast(MAX_QUEUE) else unfinished.take(MAX_QUEUE)).map { it.id }
    }

    /** Goes by date alone: archived episodes are at the end of the list on screen, whatever their date. */
    private fun inOrder(episodes: List<EpisodeSummary>, isNewerNext: Boolean): List<EpisodeSummary> {
        val newestFirst = episodes.sortedByDescending { it.pubDate }   // stable, so equal dates keep the list's order
        return if (isNewerNext) newestFirst.asReversed() else newestFirst
    }
}

/** "Next episode in a feed": true for the newer one, which is the default. */
val Preferences.newerEpisodeNext: Boolean get() = this[AppSettings.AUTOPLAY_NEWER_NEXT] ?: true
