package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.FeedProblem
import com.wittrplayer.app.data.network.FeedMark
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedFetchPolicyTest {

    private val hour = 3_600_000L
    private val now = 1_000_000 * hour
    private val feed = FeedEntity(
        id = 1, url = "https://example.com/feed", title = "Feed", lastUpdated = now - hour, etag = "\"v1\"",
        lastModified = "Wed, 21 Oct 2026 07:28:00 GMT", lastFullFetchAt = now - 2 * hour
    )

    private fun mark(feed: FeedEntity, isByHand: Boolean = false) = FeedFetchPolicy.markToSend(feed, isByHand, now)

    @Test
    fun `an update asks whether the feed has changed since the version that is stored`() {
        assertEquals(FeedMark("\"v1\"", "Wed, 21 Oct 2026 07:28:00 GMT"), mark(feed))
        assertEquals(FeedMark(null, "Wed, 21 Oct 2026 07:28:00 GMT"), mark(feed.copy(etag = null)))
    }

    @Test
    fun `the user who refreshes this one podcast gets the whole feed`() = assertNull(mark(feed, isByHand = true))

    @Test
    fun `once a day the whole feed is fetched, in case the server answers wrongly`() {
        assertNull(mark(feed.copy(lastFullFetchAt = now - 24 * hour)))
        assertNull(mark(feed.copy(lastFullFetchAt = null)))
        assertNull("a clock that went back proves nothing", mark(feed.copy(lastFullFetchAt = now + hour)))
        assertEquals("\"v1\"", mark(feed.copy(lastFullFetchAt = now - 23 * hour))?.etag)
    }

    @Test
    fun `a podcast that never loaded or has trouble is fetched in full`() {
        assertNull(mark(feed.copy(lastUpdated = 0)))
        assertNull(mark(feed.copy(lastUpdateError = "its server answered with error 503")))
        assertNull(mark(feed.copy(lastUpdateFailed = true)))
        assertNull(mark(feed.copy(problem = FeedProblem.NO_EPISODES)))
    }

    @Test
    fun `without anything from the server there is nothing to ask`() = assertNull(mark(feed.copy(etag = null, lastModified = null)))

    @Test
    fun `only what can be sent back as it is counts as a mark`() {
        assertNull(FeedMark.of(null, null))
        assertNull(FeedMark.of("", "  "))
        assertNull(FeedMark.of("\"v\u00e9\"", "line\nbreak"))
        assertNull(FeedMark.of("x".repeat(501), null))
        assertEquals(FeedMark("W/\"abc\"", null), FeedMark.of("W/\"abc\"", "caf\u00e9"))
    }

    @Test
    fun `a folder is looked through once a day by the updates`() {
        val folder = feed.copy(isVirtualFeed = true)
        assertFalse(FeedFetchPolicy.isFolderScanDue(folder.copy(lastUpdated = now - 23 * hour), now))
        assertTrue(FeedFetchPolicy.isFolderScanDue(folder.copy(lastUpdated = now - 24 * hour), now))
        assertTrue(FeedFetchPolicy.isFolderScanDue(folder.copy(lastUpdated = 0), now))
        assertTrue(FeedFetchPolicy.isFolderScanDue(folder.copy(lastUpdated = now + hour), now))
    }
}
