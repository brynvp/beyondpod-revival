package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.converter.Converters
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.EpisodeSortOrder
import com.wittrplayer.app.data.local.entity.NextEpisode
import com.wittrplayer.app.data.local.entity.toSummary
import com.wittrplayer.app.data.local.entity.PlayState
import org.junit.Assert.assertEquals
import org.junit.Test

class FeedPlayOrderTest {

    private fun episode(id: Long, pubDate: Long, isArchived: Boolean = false) =
        EpisodeEntity(id = id, feedId = 1, guid = "g$id", title = "E$id", url = "u$id", pubDate = pubDate, isArchived = isArchived).toSummary()

    /** Newest first, as on screen. The ID of an episode is also its date. */
    private val longFeed = (320L downTo 1L).map { episode(it, pubDate = it) }

    @Test
    fun `a tapped episode is followed by the newer ones, up to the limit and never by an earlier one`() {
        assertEquals((100L..114L).toList(), FeedPlayOrder.queueFrom(100, longFeed, NextEpisode.NEWER))
        assertEquals(15, FeedPlayOrder.MAX_QUEUE)
    }

    @Test
    fun `with older next, the older ones follow`() {
        assertEquals((100L downTo 86L).toList(), FeedPlayOrder.queueFrom(100, longFeed, NextEpisode.OLDER))
    }

    @Test
    fun `near the end of the feed there are fewer`() {
        assertEquals(listOf(319L, 320L), FeedPlayOrder.queueFrom(319, longFeed, NextEpisode.NEWER))
        assertEquals(listOf(320L), FeedPlayOrder.queueFrom(320, longFeed, NextEpisode.NEWER))
        assertEquals(listOf(2L, 1L), FeedPlayOrder.queueFrom(2, longFeed, NextEpisode.OLDER))
        assertEquals(emptyList<Long>(), FeedPlayOrder.queueFrom(999, longFeed, NextEpisode.NEWER))
    }

    @Test
    fun `play all takes the newest unfinished episodes in play order`() {
        val feed = longFeed.map { if (it.id == 319L) it.copy(playState = PlayState.PLAYED) else it }
        val newest = (305L..318L).toList() + 320L
        assertEquals(newest, FeedPlayOrder.playAll(feed, NextEpisode.NEWER, isSerial = false))
        assertEquals(newest.reversed(), FeedPlayOrder.playAll(feed, NextEpisode.OLDER, isSerial = false))
        assertEquals(emptyList<Long>(), FeedPlayOrder.playAll(feed.map { it.copy(playState = PlayState.PLAYED) }, NextEpisode.NEWER, isSerial = false))
    }

    @Test
    fun `play all on a serial feed goes on where the user is`() {
        val feed = longFeed.map { if (it.id <= 40) it.copy(playState = PlayState.PLAYED) else it }
        assertEquals((41L..55L).toList(), FeedPlayOrder.playAll(feed, NextEpisode.NEWER, isSerial = true))
    }

    @Test
    fun `archived episodes take their place by date, and equal dates keep the order of the list`() {
        val asListed = listOf(
            episode(5, pubDate = 500), episode(4, pubDate = 300), episode(3, pubDate = 300),
            episode(2, pubDate = 400, isArchived = true), episode(1, pubDate = 100, isArchived = true)
        )
        assertEquals(listOf(5L, 2L, 4L, 3L, 1L), FeedPlayOrder.queueFrom(5, asListed, NextEpisode.OLDER))
        assertEquals(listOf(1L, 3L, 4L, 2L, 5L), FeedPlayOrder.queueFrom(1, asListed, NextEpisode.NEWER))
    }

    @Test
    fun `in the order shown goes down the list, whatever it is sorted by`() {
        for (order in FeedSort.options(isFolder = false)) {
            val shown = FeedSort.sort(longFeed, order)
            val ids = shown.map { it.id }
            assertEquals(order.name, ids.subList(100, 115), FeedPlayOrder.queueFrom(ids[100], shown, NextEpisode.AS_SHOWN))
            assertEquals(order.name, ids.takeLast(2), FeedPlayOrder.queueFrom(ids[318], shown, NextEpisode.AS_SHOWN))
        }
        assertEquals((5L..19L).toList(), FeedPlayOrder.queueFrom(5, FeedSort.sort(longFeed, EpisodeSortOrder.PUB_DATE_ASC), NextEpisode.AS_SHOWN))
    }

    @Test
    fun `play all in the order shown starts at the top, without finished episodes`() {
        val shown = longFeed.map { if (it.id == 319L) it.copy(playState = PlayState.PLAYED) else it }
        assertEquals(listOf(320L) + (318L downTo 305L), FeedPlayOrder.playAll(shown, NextEpisode.AS_SHOWN, isSerial = false))
    }

    @Test
    fun `without a queue, the next unfinished one below it follows`() {
        val shown = longFeed.map { if (it.id == 9L) it.copy(playState = PlayState.PLAYED) else it }
        assertEquals(8L, FeedPlayOrder.nextShown(10, shown))
        assertEquals(null, FeedPlayOrder.nextShown(1, shown))
        assertEquals(null, FeedPlayOrder.nextShown(999, shown))
    }

    @Test
    fun `the values in the database keep their meaning`() {
        val converters = Converters()
        assertEquals(listOf(NextEpisode.OLDER, NextEpisode.NEWER, NextEpisode.AS_SHOWN, null, null), listOf(0, 1, 2, 3, null).map(converters::toNextEpisode))
        for (next in NextEpisode.entries + null) assertEquals(next, converters.toNextEpisode(converters.fromNextEpisode(next)))
    }
}
