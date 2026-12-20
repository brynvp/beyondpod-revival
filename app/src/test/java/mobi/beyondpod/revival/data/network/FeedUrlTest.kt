package mobi.beyondpod.revival.data.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class FeedUrlTest {

    private fun assertSame(a: String, b: String) = assertEquals(FeedUrl.key(a), FeedUrl.key(b))
    private fun assertDifferent(a: String, b: String) = assertNotEquals(FeedUrl.key(a), FeedUrl.key(b))

    @Test
    fun `addresses of one feed have the same key`() {
        val feed = "https://example.com/Show/feed"
        for (other in listOf(
            "http://example.com/Show/feed", "HTTPS://Example.COM/Show/feed", "https://example.com/Show/feed/",
            "https://example.com:443/Show/feed", "http://example.com:80/Show/feed", "https://example.com/Show/feed#latest",
            " https://example.com/Show/feed\n", "feed://example.com/Show/feed", "feed:https://example.com/Show/feed",
            "itpc://example.com/Show/feed", "pcast://example.com/Show/feed", "https://example.com/Show/feed?"
        )) assertSame(feed, other)
        assertSame("https://example.com", "http://example.com/")
        assertSame("https://example.com/feed/?id=1", "https://example.com/feed?id=1")
    }

    @Test
    fun `addresses that can be different feeds have different keys`() {
        val feed = "https://example.com/show/feed"
        for (other in listOf(
            "https://example.com/Show/feed", "https://example.com/show/feed?id=1", "https://www.example.com/show/feed",
            "https://example.com:8080/show/feed", "https://user:Secret@example.com/show/feed", "https://example.com/show"
        )) assertDifferent(feed, other)
        assertDifferent("https://example.com/feed?id=A", "https://example.com/feed?id=a")
        assertDifferent("https://a:X@example.com/feed", "https://a:x@example.com/feed")
    }

    @Test
    fun `a folder keeps its address, and so does anything that is no web address`() {
        val folder = "content://com.android.externalstorage.documents/tree/primary%3AMy%20Audio/"
        assertEquals(folder, FeedUrl.key(folder))
        assertEquals("", FeedUrl.key(" "))
        assertEquals("no address", FeedUrl.key("no address"))
    }
}
