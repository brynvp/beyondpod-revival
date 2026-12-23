package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.network.FeedHttpException
import com.wittrplayer.app.data.network.FeedUnreachableException
import com.wittrplayer.app.data.network.Lookup
import com.wittrplayer.app.data.network.NotAFeedException
import com.wittrplayer.app.service.FailureReasons
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class FindPodcastPolicyTest {

    private val day = 86_400_000L
    private val now = 100 * day

    private fun isOffered(error: Throwable, url: String = "https://example.com/feed.xml", daysFailing: Int = 0) = FeedRetryPolicy.canSearchForIt(
        FeedEntity(id = 1, url = url, title = "Show", createdAt = 1, lastUpdated = now - daysFailing * day, lastUpdateError = FailureReasons.forFeed(error)), now
    )

    private val unknownServer = FeedUnreachableException("example.com", Lookup.NOT_FOUND, UnknownHostException())

    @Test
    fun `offered when the podcast is gone`() {
        assertTrue(isOffered(FeedHttpException(404)))
        assertTrue(isOffered(FeedHttpException(410)))
        assertTrue(isOffered(NotAFeedException(isWebPage = true)))
        assertTrue(isOffered(unknownServer, daysFailing = 3))
    }

    @Test
    fun `not offered for a problem that can pass`() {
        assertFalse(isOffered(unknownServer, daysFailing = 2))
        assertFalse("blocked, not gone", isOffered(FeedUnreachableException("example.com", Lookup.BLOCKED, ConnectException()), daysFailing = 30))
        assertFalse(isOffered(FeedHttpException(503), daysFailing = 30))
        assertFalse(isOffered(FeedHttpException(403), daysFailing = 30))
        assertFalse(isOffered(FeedUnreachableException("example.com", Lookup.FOUND, SocketTimeoutException()), daysFailing = 30))
    }

    @Test
    fun `never offered for a private feed`() {
        listOf("https://a.supportingcast.fm/x", "https://access.acast.com/x", "https://user:pw@example.com/feed", "https://example.com/feed?token=1")
            .forEach { assertFalse(it, isOffered(FeedHttpException(410), url = it)) }
    }
}
