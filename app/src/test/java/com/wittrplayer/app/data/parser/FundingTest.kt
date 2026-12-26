package com.wittrplayer.app.data.parser

import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.FeedRssUpdate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** "Support this show": the link that a feed carries for it (podcast:funding), and what may be shown and opened. */
class FundingTest {

    private fun parse(channel: String) = FeedParser().parse("""
        <rss version="2.0" xmlns:podcast="https://podcastindex.org/namespace/1.0"><channel><title>Show</title>
        $channel
        <item><title>One</title><enclosure url="https://cdn.example/1.mp3" type="audio/mpeg"/></item>
        </channel></rss>
    """.trimIndent().byteInputStream())

    @Test
    fun `the link and the publisher's own wording are read from the feed`() {
        val funding = parse("""<podcast:funding url="https://example.com/donate">Buy us a coffee!</podcast:funding>""").funding
        assertEquals(Funding("https://example.com/donate", "Buy us a coffee!"), funding)
        assertEquals("Buy us a coffee!", funding?.label)
    }

    @Test
    fun `without wording the button says Support this show`() {
        val funding = parse("""<podcast:funding url="https://example.com/donate"/>""").funding
        assertEquals(Funding("https://example.com/donate", null), funding)
        assertEquals("Support this show", funding?.label)
        assertEquals("Support this show", parse("""<podcast:funding url="http://example.com/d">   </podcast:funding>""").funding?.label)
    }

    @Test
    fun `a podcast without the tag has no link`() {
        assertNull(parse("<description>Send money to https://example.com/donate</description>").funding)
        assertNull(parse("<podcast:funding>Support us</podcast:funding>").funding)
    }

    @Test
    fun `only http and https addresses are taken`() {
        for (address in listOf(
            "javascript:alert(1)", "java\nscript:alert(1)", "intent://example.com#Intent;scheme=https;end", "file:///sdcard/x", "content://media/1",
            "mailto:show@example.com", "wittrplayer://subscribe/x", "ftp://example.com/x", "example.com/donate", "https://", "https:// example.com", ""
        )) {
            assertNull(address, Funding.of(address, "Support"))
            assertNull(address, parse("""<podcast:funding url="${address.replace("\n", "&#10;")}">Support</podcast:funding>""").funding)
        }
        assertEquals("http://example.com/d?a=1&b=2", Funding.of(" http://example.com/d?a=1&b=2 ", null)?.url)
        assertEquals("HTTPS://Example.com", Funding.of("HTTPS://Example.com", null)?.url)
    }

    @Test
    fun `the first link that can be shown counts, and one of an episode does not`() {
        val feed = FeedParser().parse("""
            <rss version="2.0" xmlns:podcast="https://podcastindex.org/namespace/1.0"><channel><title>Show</title>
            <item><title>One</title><enclosure url="https://cdn.example/1.mp3" type="audio/mpeg"/>
            <podcast:funding url="https://example.com/episode">For this episode</podcast:funding></item>
            <podcast:funding url="javascript:void(0)">Bad</podcast:funding>
            <podcast:funding url="https://example.com/first">First</podcast:funding>
            <podcast:funding url="https://example.com/second">Second</podcast:funding>
            </channel></rss>
        """.trimIndent().byteInputStream())
        assertEquals(Funding("https://example.com/first", "First"), feed.funding)
    }

    @Test
    fun `the wording is plain text on one line, and not longer than the tag allows`() {
        assertEquals("Support the show", Funding.of("https://example.com", "  <b>Support</b>\n the   show ")?.text)
        val long = Funding.of("https://example.com", "word ".repeat(60))?.text.orEmpty()
        assertEquals(Funding.MAX_TEXT, long.length)
        assertEquals('…', long.last())
    }

    @Test
    fun `an update stores the link as the feed has it now, and takes it away when the feed drops it`() {
        val feed = FeedEntity(id = 1, url = "https://example.com/feed", title = "Show", fundingUrl = "https://example.com/old", fundingText = "Old")
        val changed = FeedRssUpdate.from(feed, ParsedFeed(title = "Show", funding = Funding("https://example.com/new", null)), now = 5)
        assertEquals("https://example.com/new" to null, changed.fundingUrl to changed.fundingText)
        val gone = FeedRssUpdate.from(feed, ParsedFeed(title = "Show"), now = 5)
        assertEquals(null to null, gone.fundingUrl to gone.fundingText)
    }

    @Test
    fun `a podcast shows the link only when it has one, and a folder never`() {
        val feed = FeedEntity(id = 1, url = "https://example.com/feed", title = "Show")
        assertNull(feed.funding)
        assertEquals("Support this show", feed.copy(fundingUrl = "https://example.com/d").funding?.label)
        assertNull(feed.copy(fundingUrl = "javascript:alert(1)", fundingText = "Support").funding)
        assertNull(feed.copy(fundingUrl = "https://example.com/d", isVirtualFeed = true).funding)
    }
}
