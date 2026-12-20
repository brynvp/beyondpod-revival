package mobi.beyondpod.revival.data.parser

import org.junit.Assert.assertEquals
import org.junit.Test

class FeedParserLinkTest {

    private fun parse(xml: String) = FeedParser().parse(xml.byteInputStream())

    @Test
    fun `an RSS feed gives the web pages, not its own address`() {
        val feed = parse("""
            <rss version="2.0" xmlns:atom="http://www.w3.org/2005/Atom"><channel><title>Feed</title>
            <atom:link rel="self" href="https://feeds.example/rss?auth=SECRET"/><link>https://example.com</link>
            <item><title>One</title><link>https://example.com/1</link><enclosure url="https://cdn.example/1.mp3" type="audio/mpeg"/></item>
            <item><title>Two</title><enclosure url="https://cdn.example/2.mp3" type="audio/mpeg"/></item>
            </channel></rss>
        """.trimIndent())
        assertEquals("https://example.com", feed.website)
        assertEquals(listOf("https://example.com/1", ""), feed.episodes.map { it.link })
    }

    @Test
    fun `an Atom feed gives the web pages, not its own address`() {
        val feed = parse("""
            <feed xmlns="http://www.w3.org/2005/Atom"><title>Feed</title>
            <link rel="self" href="https://feeds.example/atom?auth=SECRET"/><link href="https://example.com"/>
            <entry><title>One</title><link rel="self" href="https://feeds.example/1?auth=SECRET"/><link href="https://example.com/1"/>
            <link rel="enclosure" href="https://cdn.example/1.mp3"/></entry></feed>
        """.trimIndent())
        assertEquals("https://example.com", feed.website)
        assertEquals("https://example.com/1", feed.episodes.single().link)
    }
}
