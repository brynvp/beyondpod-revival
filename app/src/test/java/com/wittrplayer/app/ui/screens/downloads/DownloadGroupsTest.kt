package com.wittrplayer.app.ui.screens.downloads

import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeSummary
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.PlayState
import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadGroupsTest {

    private fun episode(id: Long, feedId: Long, at: Long, played: Boolean = false, isProtected: Boolean = false, replay: Boolean = false) = EpisodeSummary(
        id = id, feedId = feedId, title = "Episode $id", pubDate = 0, mimeType = "audio/mpeg", duration = 0,
        playState = if (played) PlayState.PLAYED else PlayState.NEW, playedFraction = 0f, playCount = 0, lastPlayed = null, isStarred = false,
        isProtected = isProtected, isArchived = false, downloadState = DownloadStateEnum.DOWNLOADED, localFilePath = "/x/$id.mp3",
        downloadedAt = at, replayPending = replay, isInMyEpisodes = false
    )

    private val feeds = listOf(FeedEntity(id = 1, url = "https://example.com/a", title = "beta"), FeedEntity(id = 2, url = "https://example.com/b", title = "Alpha"))
        .associateBy { it.id }
    private val downloaded = listOf(
        episode(1, 1, at = 500, played = true), episode(2, 1, at = 300, played = true, isProtected = true), episode(3, 2, at = 100),
        episode(4, 2, at = 900, played = true, replay = true), episode(5, 3, at = 50, played = true)
    )
    private val sizes = mapOf(1L to 10_000_000L, 2L to 20_000_000L, 3L to 5_000_000L, 4L to 1_500_000_000L, 5L to 1L)

    private fun order(sort: GroupSort) = DownloadGroups.of(downloaded, sizes, feeds, sort).map { it.feedId }

    @Test
    fun `groups are sorted by size, name or oldest download`() {
        assertEquals(listOf(2L, 1L, 3L), order(GroupSort.SIZE))
        assertEquals(listOf(2L, 1L, 3L), order(GroupSort.NAME))   // Alpha, beta, Podcast without a name
        assertEquals(listOf(3L, 2L, 1L), order(GroupSort.OLDEST))
    }

    @Test
    fun `a group counts its episodes and their size`() {
        val group = DownloadGroups.of(downloaded, sizes, feeds, GroupSort.NAME).first { it.feedId == 1L }
        assertEquals(2, group.episodes.size)
        assertEquals(30_000_000L, group.bytes)
        assertEquals(300L, group.oldest)
    }

    @Test
    fun `played downloads leave out protected episodes and those that wait to be played again`() {
        val cleanUp = DownloadGroups.played(downloaded, sizes)
        assertEquals(listOf(1L, 5L), cleanUp.episodeIds)
        assertEquals(10_000_001L, cleanUp.bytes)
        assertEquals(1, cleanUp.kept)
        assertEquals("2 episodes, 10 MB", cleanUp.amount)
    }

    @Test
    fun `all downloads of a podcast never include a protected episode`() {
        val group = DownloadGroups.of(downloaded, sizes, feeds, GroupSort.NAME).first { it.feedId == 1L }
        val cleanUp = DownloadGroups.all(group, sizes)
        assertEquals(listOf(1L), cleanUp.episodeIds)
        assertEquals(1, cleanUp.kept)
        assertEquals("1 episode, 10 MB", cleanUp.amount)
    }

    @Test
    fun `sizes are said as a phone says them`() {
        assertEquals("0 MB", DownloadGroups.size(0))
        assertEquals("less than 1 MB", DownloadGroups.size(999_999))
        assertEquals("850 MB", DownloadGroups.size(850_400_000))
        assertEquals(String.format("%.1f GB", 1.4), DownloadGroups.size(1_400_000_000))
    }
}
