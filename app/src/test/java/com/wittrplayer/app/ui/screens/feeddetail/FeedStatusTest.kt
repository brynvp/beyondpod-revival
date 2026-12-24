package com.wittrplayer.app.ui.screens.feeddetail

import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.FeedProblem
import com.wittrplayer.app.data.repository.FolderUnavailableException
import org.junit.Assert.assertEquals
import org.junit.Test

class FeedStatusTest {

    private val new = FeedEntity(id = 1, url = "https://example.com/feed", title = "Feed")
    private val loaded = new.copy(lastUpdated = 1)

    @Test
    fun `no episodes yet is only for a feed that was read`() {
        assertEquals(FeedStatus.Loading, FeedStatus.of(new, hasEpisodes = false))
        assertEquals(FeedStatus.Empty, FeedStatus.of(loaded, hasEpisodes = false))
        assertEquals(FeedStatus.Fine, FeedStatus.of(loaded, hasEpisodes = true))
        assertEquals(FeedStatus.EmptyFolder, FeedStatus.of(new.copy(isVirtualFeed = true), hasEpisodes = false))
        val lost = new.copy(isVirtualFeed = true, lastUpdateError = FolderUnavailableException.NO_ACCESS)
        assertEquals(FeedStatus.Problem(FolderUnavailableException.NO_ACCESS, isUpdateError = true), FeedStatus.of(lost, hasEpisodes = true))
    }

    @Test
    fun `a problem says why, also for a podcast that still has episodes`() {
        val busy = "its server answered with error 503"
        assertEquals(FeedStatus.Problem("This podcast could not be loaded: $busy.", true), FeedStatus.of(new.copy(lastUpdateError = busy), false))
        assertEquals(FeedStatus.Problem("This podcast could not be updated: $busy.", true), FeedStatus.of(loaded.copy(lastUpdateError = busy), true))
        FeedProblem.entries.forEach { assertEquals(FeedStatus.Problem(it.text, false), FeedStatus.of(loaded.copy(problem = it), true)) }
    }
}
