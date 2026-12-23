package com.wittrplayer.app.ui.screens.feeddetail

import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.toSummary
import com.wittrplayer.app.data.local.entity.PlayState
import org.junit.Assert.assertEquals
import org.junit.Test

class FeedEpisodeListTest {

    private fun episode(id: Long, isArchived: Boolean = true) =
        EpisodeEntity(id = id, feedId = 1, guid = "$id", title = "E$id", pubDate = 1000 - id, url = "u$id", isArchived = isArchived).toSummary()

    private val current = (1L..3L).map { episode(it, isArchived = false) }

    @Test
    fun `a few older episodes are always shown, after the current ones`() {
        val older = (4L..13L).map { episode(it) }
        val list = FeedEpisodeList.of(current + older)
        assertEquals(FeedEpisodeList(current, older, emptyList()), list)
        assertEquals(current + older, list.shown(isExpanded = false))
    }

    @Test
    fun `many older episodes are collapsed, and nothing is lost`() {
        val older = (4L..14L).map { episode(it) }
        val list = FeedEpisodeList.of(current + older)
        assertEquals(current, list.shown(isExpanded = false))
        assertEquals(current + older, list.shown(isExpanded = true))
    }

    @Test
    fun `older episodes in use stay visible`() {
        val idle = (20L..40L).map { episode(it) } + episode(41).copy(downloadState = DownloadStateEnum.DELETED, playState = PlayState.PLAYED)
        val inUse = listOf(
            episode(4).copy(isInMyEpisodes = true),
            episode(5).copy(isStarred = true),
            episode(6).copy(playState = PlayState.IN_PROGRESS),
            episode(7).copy(downloadState = DownloadStateEnum.DOWNLOADED),
            episode(8).copy(downloadState = DownloadStateEnum.DOWNLOADING),
            episode(9).copy(downloadState = DownloadStateEnum.FAILED)
        )
        assertEquals(FeedEpisodeList(current, inUse, idle), FeedEpisodeList.of(current + inUse + idle))
    }
}
