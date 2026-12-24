package com.wittrplayer.app.data.network

import org.junit.Assert.assertEquals
import org.junit.Test

/** A feed that names its own address confirms where it lives, but never moves the app from https to http. */
class FeedAddressTest {

    @Test
    fun `the spelling of the feed itself counts`() {
        assertEquals("https://Example.com/feed/", FeedFetcher.confirmed("https://example.com/feed", "https://Example.com/feed/"))
        assertEquals("https://example.com/feed", FeedFetcher.confirmed("http://example.com/feed", "https://example.com/feed"))
        assertEquals("http://example.com/feed/", FeedFetcher.confirmed("http://example.com/feed", "http://example.com/feed/"))
    }

    @Test
    fun `an old http address in the feed does not replace https`() {
        assertEquals("https://example.com/feed", FeedFetcher.confirmed("https://example.com/feed", "http://example.com/feed"))
        assertEquals("HTTPS://example.com/feed", FeedFetcher.confirmed("HTTPS://example.com/feed", "http://example.com/feed"))
    }
}
