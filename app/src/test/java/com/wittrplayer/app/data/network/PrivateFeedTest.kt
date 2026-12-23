package com.wittrplayer.app.data.network

import org.junit.Assert.assertEquals
import org.junit.Test

class PrivateFeedTest {

    @Test
    fun `an address that belongs to one listener is private`() = listOf(
        "https://show.supportingcast.fm/content/abc.rss",
        "https://access.acast.com/rss/show/x",
        "https://www.patreon.com/rss/show?auth=x",
        "https://user:word@example.com/feed",
        "https://example.com/feed?token=x",
        "https://example.com/private/feed.xml",
        "https://example.com/rss/a1B2c3D4e5F6a7B8c9D0e1F2",
        "no address"
    ).forEach { assertEquals(it, true, PrivateFeed.isPrivate(it)) }

    @Test
    fun `an ordinary address is not`() = listOf(
        "http://www.npr.org/rss/podcast.php?id=510310",
        "https://feeds.megaphone.fm/ABC1234567890",
        "https://rss.acast.com/show",
        "https://feeds.acast.com/public/shows/60518a52f69aa815d2dba41c",
        "https://rss.example.com/0b0ec5d3-6f57-4ac9-9e5b-0a5d3c1f2e4b",
        "https://example.com/authors/keyboard/feed"
    ).forEach { assertEquals(it, false, PrivateFeed.isPrivate(it)) }
}
