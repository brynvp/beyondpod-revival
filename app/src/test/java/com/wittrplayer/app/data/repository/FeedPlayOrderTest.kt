package com.wittrplayer.app.data.repository

import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.toSummary
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.settings.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class FeedPlayOrderTest {

    private fun feed(strategy: DownloadStrategy = DownloadStrategy.GLOBAL, newerNext: Boolean? = null) =
        FeedEntity(url = "u", title = "F", downloadStrategy = strategy, newerEpisodeNext = newerNext)

    private fun episode(id: Long, pubDate: Long, isArchived: Boolean = false) =
        EpisodeEntity(id = id, feedId = 1, guid = "g$id", title = "E$id", url = "u$id", pubDate = pubDate, isArchived = isArchived).toSummary()

    @Test
    fun `the newer episode is next by default`() {
        assertEquals(true, emptyPreferences().newerEpisodeNext)
        assertEquals(false, preferencesOf(AppSettings.AUTOPLAY_NEWER_NEXT to false).newerEpisodeNext)
    }

    @Test
    fun `the feed's own setting comes before the global one`() {
        for (global in listOf(true, false)) {
            assertEquals(global, FeedPlayOrder.isNewerNext(feed(), global))
            assertEquals(global, FeedPlayOrder.isNewerNext(null, global))
            assertEquals(true, FeedPlayOrder.isNewerNext(feed(newerNext = true), global))
            assertEquals(false, FeedPlayOrder.isNewerNext(feed(newerNext = false), global))
        }
    }

    @Test
    fun `a serial feed always plays from old to new`() {
        for (own in listOf(null, true, false)) for (global in listOf(true, false)) {
            assertEquals(true, FeedPlayOrder.isNewerNext(feed(DownloadStrategy.DOWNLOAD_IN_ORDER, own), global))
        }
    }

    /** Newest first, as on screen. The ID of an episode is also its date. */
    private val longFeed = (320L downTo 1L).map { episode(it, pubDate = it) }

    @Test
    fun `a tapped episode is followed by the newer ones, up to the limit and never by an earlier one`() {
        assertEquals((100L..114L).toList(), FeedPlayOrder.queueFrom(100, longFeed, isNewerNext = true))
        assertEquals(15, FeedPlayOrder.MAX_QUEUE)
    }

    @Test
    fun `with older next, the older ones follow`() {
        assertEquals((100L downTo 86L).toList(), FeedPlayOrder.queueFrom(100, longFeed, isNewerNext = false))
    }

    @Test
    fun `near the end of the feed there are fewer`() {
        assertEquals(listOf(319L, 320L), FeedPlayOrder.queueFrom(319, longFeed, isNewerNext = true))
        assertEquals(listOf(320L), FeedPlayOrder.queueFrom(320, longFeed, isNewerNext = true))
        assertEquals(listOf(2L, 1L), FeedPlayOrder.queueFrom(2, longFeed, isNewerNext = false))
        assertEquals(emptyList<Long>(), FeedPlayOrder.queueFrom(999, longFeed, isNewerNext = true))
    }

    @Test
    fun `play all takes the newest unfinished episodes in play order`() {
        val feed = longFeed.map { if (it.id == 319L) it.copy(playState = PlayState.PLAYED) else it }
        val newest = (305L..318L).toList() + 320L
        assertEquals(newest, FeedPlayOrder.playAll(feed, isNewerNext = true, isSerial = false))
        assertEquals(newest.reversed(), FeedPlayOrder.playAll(feed, isNewerNext = false, isSerial = false))
        assertEquals(emptyList<Long>(), FeedPlayOrder.playAll(feed.map { it.copy(playState = PlayState.PLAYED) }, isNewerNext = true, isSerial = false))
    }

    @Test
    fun `play all on a serial feed goes on where the user is`() {
        val feed = longFeed.map { if (it.id <= 40) it.copy(playState = PlayState.PLAYED) else it }
        assertEquals((41L..55L).toList(), FeedPlayOrder.playAll(feed, isNewerNext = true, isSerial = true))
    }

    @Test
    fun `archived episodes take their place by date, and equal dates keep the order of the list`() {
        val asListed = listOf(
            episode(5, pubDate = 500), episode(4, pubDate = 300), episode(3, pubDate = 300),
            episode(2, pubDate = 400, isArchived = true), episode(1, pubDate = 100, isArchived = true)
        )
        assertEquals(listOf(5L, 2L, 4L, 3L, 1L), FeedPlayOrder.queueFrom(5, asListed, isNewerNext = false))
        assertEquals(listOf(1L, 3L, 4L, 2L, 5L), FeedPlayOrder.queueFrom(1, asListed, isNewerNext = true))
    }
}
