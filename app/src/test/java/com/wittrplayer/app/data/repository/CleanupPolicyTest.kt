package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.FeedProblem
import com.wittrplayer.app.data.local.entity.PlayState
import org.junit.Assert.assertEquals
import org.junit.Test

class CleanupPolicyTest {

    private val day = 86_400_000L
    private val now = 1_000 * day
    private val cutoff = now - 30 * day
    private val notPlaying = -1L

    private fun feed(
        strategy: DownloadStrategy = DownloadStrategy.GLOBAL,
        allowCleanupForManual: Boolean = false,
        isVirtual: Boolean = false
    ) = FeedEntity(
        id = 1, url = "https://example.com/feed", title = "Feed",
        downloadStrategy = strategy,
        allowCleanupForManual = allowCleanupForManual,
        isVirtualFeed = isVirtual
    )

    private fun episode(
        id: Long,
        ageDays: Long = id,
        isProtected: Boolean = false,
        state: DownloadStateEnum = DownloadStateEnum.DOWNLOADED
    ) = EpisodeEntity(
        id = id, feedId = 1, guid = "g$id", title = "Episode $id", url = "https://example.com/$id.mp3",
        pubDate = now - ageDays * day,
        downloadState = state,
        isProtected = isProtected
    )

    private fun selectedIds(
        feed: FeedEntity,
        episodes: List<EpisodeEntity>,
        keepIds: Set<Long>? = null,
        ageCutoffMs: Long? = null,
        playingId: Long = notPlaying
    ) = CleanupPolicy.selectForDeletion(feed, episodes, keepIds, ageCutoffMs, playingId).map { it.id }

    // ── Keep newest N ─────────────────────────────────────────────────────────

    @Test
    fun `keep limit deletes only downloads outside the window`() {
        val episodes = (1L..5L).map { episode(it) }
        assertEquals(listOf(4L, 5L), selectedIds(feed(), episodes, keepIds = setOf(1, 2, 3)))
    }

    @Test
    fun `an episode that waits in Up next stays, beyond both limits, without being protected`() {
        val episodes = (1L..5L).map { episode(it, ageDays = 40 + it) }
        val selected = CleanupPolicy.selectForDeletion(feed(), episodes, keepIds = setOf(1, 2), ageCutoffMs = cutoff, playingId = notPlaying, upNextIds = setOf(4))
        assertEquals(listOf(1L, 2L, 3L, 5L), selected.map { it.id })
    }

    @Test
    fun `no limits deletes nothing`() {
        assertEquals(emptyList<Long>(), selectedIds(feed(), (1L..50L).map { episode(it) }))
    }

    @Test
    fun `only downloaded episodes are selected`() {
        val episodes = DownloadStateEnum.entries.mapIndexed { i, state -> episode(i + 1L, state = state) }
        val downloadedId = episodes.single { it.downloadState == DownloadStateEnum.DOWNLOADED }.id
        assertEquals(listOf(downloadedId), selectedIds(feed(), episodes, keepIds = emptySet()))
    }

    // ── Older than ────────────────────────────────────────────────────────────

    @Test
    fun `age limit deletes only episodes published before the cutoff`() {
        val episodes = listOf(episode(1, ageDays = 29), episode(2, ageDays = 30), episode(3, ageDays = 31))
        assertEquals(listOf(3L), selectedIds(feed(), episodes, ageCutoffMs = cutoff))
    }

    @Test
    fun `age limit ignores episodes without a publish date`() {
        val undated = episode(1).copy(pubDate = 0L)
        assertEquals(emptyList<Long>(), selectedIds(feed(), listOf(undated), ageCutoffMs = cutoff))
    }

    @Test
    fun `age limit applies inside the keep window`() {
        val episodes = listOf(episode(1, ageDays = 1), episode(2, ageDays = 90))
        assertEquals(listOf(2L), selectedIds(feed(), episodes, keepIds = setOf(1, 2), ageCutoffMs = cutoff))
    }

    // ── Manual downloads ──────────────────────────────────────────────────────

    /** An old manual download, outside the keep window and past the age limit. */
    private fun manual(id: Long, playState: PlayState = PlayState.NEW) =
        episode(id, ageDays = 900).copy(isManualDownload = true, downloadedAt = now - 800 * day, playState = playState)

    @Test
    fun `neither limit deletes a manual download that was not played`() {
        for (state in PlayState.entries - PlayState.PLAYED) {
            val episodes = listOf(manual(1, state), episode(2, ageDays = 900))
            assertEquals(state.name, listOf(2L), selectedIds(feed(), episodes, ageCutoffMs = cutoff))
            assertEquals(state.name, listOf(2L), selectedIds(feed(), episodes, keepIds = emptySet()))
        }
    }

    @Test
    fun `a played manual download follows the age limit`() {
        val recent = manual(2, PlayState.PLAYED).copy(pubDate = now - day)
        val episodes = listOf(manual(1, PlayState.PLAYED), recent)
        assertEquals(listOf(1L), selectedIds(feed(), episodes, ageCutoffMs = cutoff))
    }

    @Test
    fun `a played manual download follows the keep limit`() {
        val episodes = listOf(manual(1, PlayState.PLAYED), manual(2, PlayState.PLAYED))
        assertEquals(listOf(2L), selectedIds(feed(), episodes, keepIds = setOf(1)))
        assertEquals(emptyList<Long>(), selectedIds(feed(), episodes))
    }

    @Test
    fun `a played episode that the user downloads again is kept until it is played again`() {
        val again = manual(1, PlayState.PLAYED).copy(replayPending = true)
        assertEquals(emptyList<Long>(), selectedIds(feed(), listOf(again), emptySet(), cutoff))
        assertEquals(listOf(1L), selectedIds(feed(), listOf(again.copy(replayPending = false)), emptySet(), cutoff))
    }

    @Test
    fun `a manual feed that opts in to cleanup follows the same rules`() {
        val feed = feed(DownloadStrategy.MANUAL, allowCleanupForManual = true)
        val episodes = listOf(manual(1), manual(2, PlayState.PLAYED))
        assertEquals(listOf(2L), selectedIds(feed, episodes, emptySet(), cutoff))
    }

    @Test
    fun `a played manual download is still protected by its flag and while it plays`() {
        val played = manual(1, PlayState.PLAYED)
        assertEquals(emptyList<Long>(), selectedIds(feed(), listOf(played.copy(isProtected = true)), emptySet(), cutoff))
        assertEquals(emptyList<Long>(), selectedIds(feed(), listOf(played), emptySet(), cutoff, playingId = 1))
    }

    // ── Vetoes ────────────────────────────────────────────────────────────────

    @Test
    fun `protected episodes are never deleted by any strategy`() {
        val episodes = listOf(episode(1, ageDays = 900, isProtected = true))
        for (strategy in DownloadStrategy.entries) {
            val feed = feed(strategy, allowCleanupForManual = true)
            assertEquals(strategy.name, emptyList<Long>(), selectedIds(feed, episodes, emptySet(), cutoff))
        }
    }

    @Test
    fun `the playing episode is never deleted`() {
        val episodes = listOf(episode(1, ageDays = 90), episode(2, ageDays = 91))
        assertEquals(listOf(2L), selectedIds(feed(), episodes, emptySet(), cutoff, playingId = 1))
    }

    // ── Per-feed strategy ─────────────────────────────────────────────────────

    @Test
    fun `newest and global feeds follow both limits`() {
        val episodes = listOf(episode(1, ageDays = 1), episode(2, ageDays = 2), episode(3, ageDays = 90))
        for (strategy in listOf(DownloadStrategy.GLOBAL, DownloadStrategy.DOWNLOAD_NEWEST)) {
            assertEquals(strategy.name, listOf(2L, 3L), selectedIds(feed(strategy), episodes, setOf(1, 3), cutoff))
        }
    }

    @Test
    fun `manual and in-order feeds are never trimmed`() {
        val episodes = listOf(episode(1, ageDays = 1), episode(2, ageDays = 900))
        for (strategy in listOf(DownloadStrategy.MANUAL, DownloadStrategy.DOWNLOAD_IN_ORDER)) {
            assertEquals(strategy.name, emptyList<Long>(), selectedIds(feed(strategy), episodes, emptySet(), cutoff))
        }
    }

    @Test
    fun `manual feed that opts in to cleanup is trimmed`() {
        val feed = feed(DownloadStrategy.MANUAL, allowCleanupForManual = true)
        assertEquals(listOf(2L), selectedIds(feed, listOf(episode(1), episode(2)), keepIds = setOf(1)))
    }

    @Test
    fun `in-order feed ignores the manual opt-in`() {
        val feed = feed(DownloadStrategy.DOWNLOAD_IN_ORDER, allowCleanupForManual = true)
        assertEquals(emptyList<Long>(), selectedIds(feed, listOf(episode(1, ageDays = 900)), emptySet(), cutoff))
    }

    @Test
    fun `stream feed follows the age limit but not the keep limit`() {
        val episodes = listOf(episode(1, ageDays = 1), episode(2, ageDays = 90))
        assertEquals(listOf(2L), selectedIds(feed(DownloadStrategy.STREAM_NEWEST), episodes, emptySet(), cutoff))
    }

    @Test
    fun `virtual folder feeds are never cleaned up`() {
        val episodes = listOf(episode(1, ageDays = 900))
        for (strategy in DownloadStrategy.entries) {
            val feed = feed(strategy, allowCleanupForManual = true, isVirtual = true)
            assertEquals(strategy.name, emptyList<Long>(), selectedIds(feed, episodes, emptySet(), cutoff))
        }
    }

    @Test
    fun `nothing of a podcast that cannot be fetched any more is deleted`() {
        for (problem in FeedProblem.entries)
            assertEquals(emptyList<Long>(), selectedIds(feed().copy(problem = problem), (1L..50L).map { episode(it) }, keepIds = emptySet(), ageCutoffMs = cutoff))
    }

    @Test
    fun `a podcast whose updates are stopped keeps everything`() {
        val stopped = feed().copy(autoUpdate = false)
        assertEquals(emptyList<Long>(), selectedIds(stopped, (1L..90L).map { episode(it) }, keepIds = setOf(1), ageCutoffMs = cutoff))
    }
}
