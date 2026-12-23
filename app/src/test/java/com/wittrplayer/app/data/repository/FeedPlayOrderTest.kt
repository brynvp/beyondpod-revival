package com.wittrplayer.app.data.repository

import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.toSummary
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.settings.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class FeedPlayOrderTest {

    private fun feed(strategy: DownloadStrategy = DownloadStrategy.GLOBAL, newerNext: Boolean? = null) =
        FeedEntity(url = "u", title = "F", downloadStrategy = strategy, newerEpisodeNext = newerNext)

    private fun episode(id: Long, pubDate: Long, isArchived: Boolean = false) =
        EpisodeEntity(id = id, feedId = 1, guid = "g$id", title = "E$id", url = "u$id", pubDate = pubDate, isArchived = isArchived).toSummary()

    private fun List<Long>.after(id: Long) = getOrNull(indexOf(id) + 1)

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

    @Test
    fun `part 2 of a show follows part 1`() {
        val (part2, part1, lastWeek) = listOf(episode(30, pubDate = 300), episode(20, pubDate = 200), episode(10, pubDate = 100))
        val asListed = listOf(part2, part1, lastWeek)

        val newerNext = FeedPlayOrder.queue(asListed, isNewerNext = true)
        assertEquals(listOf(10L, 20L, 30L), newerNext)
        assertEquals(part2.id, newerNext.after(part1.id))
        assertEquals("nothing is newer", null, newerNext.after(part2.id))

        val olderNext = FeedPlayOrder.queue(asListed, isNewerNext = false)
        assertEquals(asListed.map { it.id }, olderNext)
        assertEquals(lastWeek.id, olderNext.after(part1.id))
    }

    @Test
    fun `archived episodes take their place by date, and equal dates keep the order of the list`() {
        val asListed = listOf(
            episode(5, pubDate = 500), episode(4, pubDate = 300), episode(3, pubDate = 300),
            episode(2, pubDate = 400, isArchived = true), episode(1, pubDate = 100, isArchived = true)
        )
        assertEquals(listOf(5L, 2L, 4L, 3L, 1L), FeedPlayOrder.queue(asListed, isNewerNext = false))
        assertEquals(listOf(1L, 3L, 4L, 2L, 5L), FeedPlayOrder.queue(asListed, isNewerNext = true))
    }
}
