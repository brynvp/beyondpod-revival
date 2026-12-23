package com.wittrplayer.app.data.network

import com.wittrplayer.app.data.network.SubscribeLink.ApplePodcast
import com.wittrplayer.app.data.network.SubscribeLink.Feed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubscribeLinkTest {

    private val both = Feed(listOf("https://example.com/Feed.xml?k=1", "http://example.com/Feed.xml?k=1"))

    @Test
    fun `podcast schemes try https before http`() {
        for (scheme in SubscribeLink.PODCAST_SCHEMES) assertEquals(scheme, both, SubscribeLink.of("$scheme://example.com/Feed.xml?k=1"))
        assertEquals(both, SubscribeLink.of("ITPC://example.com/Feed.xml?k=1"))
    }

    @Test
    fun `a full address inside a podcast link keeps its own scheme`() {
        val feed = Feed(listOf("https://example.com/feed"))
        for (link in listOf("feed:https://example.com/feed", "feed://https://example.com/feed", "pcast://https//example.com/feed", "HTTPS://example.com/feed")) {
            assertEquals(link, feed, SubscribeLink.of(link))
        }
        assertEquals(Feed(listOf("http://example.com/feed")), SubscribeLink.of("http://example.com/feed"))
    }

    @Test
    fun `a shared text can have words around the link`() {
        assertEquals(Feed(listOf("https://example.com/feed")), SubscribeLink.of("My favourite podcast:\nhttps://example.com/feed. Enjoy!"))
        assertEquals(Feed(listOf("https://example.com/feed")), SubscribeLink.of("A podcast (https://example.com/feed)"))
    }

    @Test
    fun `Apple links give the ID of the podcast, not of the episode`() {
        for (link in listOf(
            "https://podcasts.apple.com/gb/podcast/some-show/id1234567890",
            "https://podcasts.apple.com/podcast/id1234567890?i=1000600000000",
            "https://podcasts.apple.com/id1234567890",
            "http://itunes.apple.com/us/podcast/some-show/id1234567890?mt=2#x",
            "podcast://podcasts.apple.com/gb/podcast/some-show/id1234567890",
            "Listen: https://podcasts.apple.com/gb/podcast/some-show/id1234567890."
        )) assertEquals(link, ApplePodcast(1234567890), SubscribeLink.of(link))
    }

    @Test
    fun `other addresses with an ID are no Apple links`() {
        val link = "https://example.com/podcasts.apple.com/id123"
        assertEquals(Feed(listOf(link)), SubscribeLink.of(link))
        assertEquals(Feed(listOf("https://podcasts.apple.com/gb/browse")), SubscribeLink.of("https://podcasts.apple.com/gb/browse"))
    }

    @Test
    fun `Subscribe on Android links hold the address of the feed`() {
        assertEquals(both, SubscribeLink.of("https://subscribeonandroid.com/example.com/Feed.xml?k=1"))
        assertEquals(Feed(listOf("http://example.com/feed")), SubscribeLink.of("https://www.subscribeonandroid.com/http://example.com/feed"))
    }

    @Test
    fun `text without a link is no link`() {
        for (text in listOf("", "a podcast", "feed://", "https://", "example.com/feed", "file:///sdcard/feed.xml", "content://x/feed")) {
            assertNull(text, SubscribeLink.of(text))
        }
    }
}
