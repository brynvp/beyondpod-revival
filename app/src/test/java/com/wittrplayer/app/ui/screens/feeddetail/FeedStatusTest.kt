package com.wittrplayer.app.ui.screens.feeddetail

import com.wittrplayer.app.data.local.entity.FeedEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class FeedStatusTest {

    private val new = FeedEntity(id = 1, url = "https://example.com/feed", title = "Feed")
    private val loaded = new.copy(lastUpdated = 1)
    private val reason = "its address no longer works (error 410)"

    @Test
    fun `no episodes yet is only for a feed that was read`() {
        assertEquals(FeedStatus.Loading, FeedStatus.of(new, hasEpisodes = false))
        assertEquals(FeedStatus.Empty, FeedStatus.of(loaded, hasEpisodes = false))
        assertEquals(FeedStatus.Fine, FeedStatus.of(loaded, hasEpisodes = true))
        assertEquals(FeedStatus.Empty, FeedStatus.of(new.copy(isVirtualFeed = true), hasEpisodes = false))
    }

    @Test
    fun `a feed that failed says why`() {
        assertEquals(FeedStatus.Problem("This podcast could not be loaded: $reason."), FeedStatus.of(new.copy(lastUpdateError = reason), false))
        assertEquals(FeedStatus.Problem("This podcast could not be updated: $reason."), FeedStatus.of(loaded.copy(lastUpdateError = reason), true))
    }
}
