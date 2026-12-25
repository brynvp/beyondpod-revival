package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class AutoDownloadPolicyTest {

    private val day = 86_400_000L
    private val now = 1_000 * day
    private val feed = FeedEntity(id = 1, url = "https://example.com/feed", title = "Feed")

    /** Episode 1 is the newest. Each one is a day older than the one before. */
    private fun episode(id: Long) = EpisodeEntity(
        id = id, feedId = 1, guid = "g$id", title = "Episode $id", url = "https://example.com/$id.mp3",
        pubDate = now - id * day
    )

    /**
     * Repeats cleanup and auto-download, completing every download, the way DownloadRunner chains
     * them. Returns every episode that was fetched. The windows mirror EpisodeDao.getNewestEpisodesForWindow.
     */
    private fun fetchedByChain(downloadCount: Int, keepCount: Int?, ageCutoffMs: Long? = null): List<Long> {
        val episodes = (1L..200L).map { episode(it) }.toMutableList()
        val fetched = mutableListOf<Long>()
        fun newest(count: Int) = episodes.filter { it.downloadState != DownloadStateEnum.DELETED }.take(count)
        fun setState(ids: List<Long>, state: DownloadStateEnum) =
            episodes.replaceAll { if (it.id in ids) it.copy(downloadState = state) else it }

        while (true) {
            val keepIds = keepCount?.let { newest(it).map(EpisodeEntity::id).toSet() }
            val deleted = CleanupPolicy.selectForDeletion(feed, episodes, keepIds, ageCutoffMs, playingId = -1L)
            setState(deleted.map { it.id }, DownloadStateEnum.DELETED)

            val window = newest(AutoDownloadPolicy.newestWindowSize(downloadCount, keepCount))
            val next = AutoDownloadPolicy.selectNewest(window, ageCutoffMs, downloadCount).map { it.id }
            if (next.isEmpty()) return fetched
            fetched += next
            setState(next, DownloadStateEnum.DOWNLOADED)
        }
    }

    @Test
    fun `unlimited keep fetches only the download count`() {
        assertEquals(listOf(1L, 2L, 3L), fetchedByChain(downloadCount = 3, keepCount = null))
    }

    @Test
    fun `keep limit above the download count does not raise it`() {
        assertEquals(listOf(1L), fetchedByChain(downloadCount = 1, keepCount = 50))
    }

    @Test
    fun `keep limit below the download count caps it`() {
        assertEquals(listOf(1L, 2L), fetchedByChain(downloadCount = 10, keepCount = 2))
    }

    @Test
    fun `episodes past the age limit are not fetched`() {
        val cutoff = now - 2 * day
        assertEquals(listOf(1L, 2L), fetchedByChain(downloadCount = 5, keepCount = null, ageCutoffMs = cutoff))
    }

    /** An episode has to be within both limits, and nothing is fetched to be deleted again: the chain would never end. */
    @Test
    fun `with both limits the stricter one counts`() {
        val within90Days = (1L..90L).toList()
        assertEquals(within90Days.take(20), fetchedByChain(downloadCount = 50, keepCount = 20, ageCutoffMs = now - 90 * day))
        assertEquals(within90Days.take(7), fetchedByChain(downloadCount = 50, keepCount = 20, ageCutoffMs = now - 7 * day))
        assertEquals(emptyList<Long>(), fetchedByChain(downloadCount = 50, keepCount = 20, ageCutoffMs = now))
    }

    @Test
    fun `what is wanted are the episodes of the window that are not too old, in any state`() {
        val window = (1L..4L).map { episode(it).copy(pubDate = 100 - it, downloadState = if (it == 2L) DownloadStateEnum.DOWNLOADING else DownloadStateEnum.NOT_DOWNLOADED) }
        assertEquals(setOf(1L, 2L, 3L, 4L), AutoDownloadPolicy.wantedIds(window, ageCutoffMs = null))
        assertEquals(setOf(1L, 2L), AutoDownloadPolicy.wantedIds(window, ageCutoffMs = 98))
        assertEquals("without a date an episode is never too old", setOf(9L), AutoDownloadPolicy.wantedIds(listOf(episode(9).copy(pubDate = 0)), ageCutoffMs = 98))
    }

    @Test
    fun `disabled auto-download fetches nothing`() {
        assertEquals(emptyList<Long>(), fetchedByChain(downloadCount = 0, keepCount = null))
    }

    @Test
    fun `only episodes that were never downloaded are fetched, up to the free slots`() {
        val window = DownloadStateEnum.entries.mapIndexed { i, state -> episode(i + 1L).copy(downloadState = state) } +
            episode(50) + episode(51)
        val expected = listOf(window.first { it.downloadState == DownloadStateEnum.NOT_DOWNLOADED }.id, 50L)
        assertEquals(expected, AutoDownloadPolicy.selectNewest(window, null, slots = 2).map { it.id })
        assertEquals(emptyList<EpisodeEntity>(), AutoDownloadPolicy.selectNewest(window, null, slots = -1))
    }

    @Test
    fun `in-order feed waits until the user has played an episode`() {
        assertEquals(3, AutoDownloadPolicy.inOrderSlots(downloadCount = 3, inFlight = 0, unplayedAutoDownloads = 0))
        assertEquals(1, AutoDownloadPolicy.inOrderSlots(downloadCount = 3, inFlight = 1, unplayedAutoDownloads = 1))
        assertEquals(0, AutoDownloadPolicy.inOrderSlots(downloadCount = 3, inFlight = 0, unplayedAutoDownloads = 3))
        assertEquals(0, AutoDownloadPolicy.inOrderSlots(downloadCount = 1, inFlight = 2, unplayedAutoDownloads = 5))
    }
}
