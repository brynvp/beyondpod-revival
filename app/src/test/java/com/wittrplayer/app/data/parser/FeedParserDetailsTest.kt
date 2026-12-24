package com.wittrplayer.app.data.parser

import android.util.Log
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.xml.sax.SAXException
import java.time.Instant

/** Dates, durations, authors and addresses as real feeds write them, and feeds that mean harm. */
class FeedParserDetailsTest {

    @Before
    fun noLog() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>()) } returns 0
    }

    @After
    fun close() = unmockkStatic(Log::class)

    private fun rss(items: String, head: String = "") =
        """<rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd" xmlns:dc="http://purl.org/dc/elements/1.1/">
            <channel><title>Feed</title>$head$items</channel></rss>"""

    private fun item(inside: String, url: String = "https://cdn.example/1.mp3") = """<item>$inside<enclosure url="$url" type="audio/mpeg"/></item>"""

    private fun parse(xml: String) = FeedParser().parse(xml.byteInputStream())

    private fun at(text: String) = Instant.parse(text).toEpochMilli()

    @Test
    fun `dates in the forms of Atom`() {
        assertEquals(at("2026-05-01T09:00:00Z"), FeedParser.parseDate("2026-05-01T11:00:00+02:00"))
        assertEquals(at("2026-05-01T11:00:00Z"), FeedParser.parseDate("2026-05-01T11:00:00Z"))
        assertEquals(at("2026-05-01T11:00:00Z"), FeedParser.parseDate("2026-05-01T11:00:00"))
        assertEquals(at("2026-05-01T11:00:00.250Z"), FeedParser.parseDate("2026-05-01T11:00:00.250+00:00"))
        assertEquals(0L, FeedParser.parseDate("2026-13-45Tnonsense"))
    }

    @Test
    fun `dates in the forms of RSS`() {
        assertEquals(at("2026-05-05T11:00:00Z"), FeedParser.parseDate("Tue, 05 May 2026 11:00:00 GMT"))
        assertEquals(at("2026-05-07T09:00:00Z"), FeedParser.parseDate("Thu, 07 May 2026 11:00:00 +0200"))
        assertEquals(at("2026-05-07T09:00:00Z"), FeedParser.parseDate("Thu, 07 May 2026 11:00:00 +02:00"))
        assertEquals(0L, FeedParser.parseDate(""))
    }

    @Test
    fun `a date from Dublin Core counts when there is no other`() {
        val feed = parse(rss(item("<title>One</title><dc:date>2026-05-01T11:00:00+02:00</dc:date>")))
        assertEquals(at("2026-05-01T09:00:00Z"), feed.episodes.single().pubDate)
    }

    @Test
    fun `durations with and without colons and decimals`() {
        assertEquals(3_723_000L, FeedParser.parseDuration("1:02:03"))
        assertEquals(3_723_500L, FeedParser.parseDuration("1:02:03.5"))
        assertEquals(3_723_000L, FeedParser.parseDuration("62:03"))
        assertEquals(1_234_000L, FeedParser.parseDuration(" 1234 "))
        assertEquals(1_234_500L, FeedParser.parseDuration("1234.5"))
        for (wrong in listOf("", "soon", "1:2:3:4", "-5", "1:xx", "NaN", "1e99")) assertEquals(wrong, 0L, FeedParser.parseDuration(wrong))
    }

    @Test
    fun `the author of an Atom feed is in an element of its own`() {
        val feed = parse("""<feed xmlns="http://www.w3.org/2005/Atom"><title>Feed</title><author><name>The Maker</name><email>a@example.com</email></author>
            <entry><title>One</title><author><name>A Guest</name></author><link rel="enclosure" href="https://cdn.example/1.mp3"/></entry>
            <entry><title>Two</title><link rel="enclosure" href="https://cdn.example/2.mp3"/></entry></feed>""")
        assertEquals("The Maker", feed.author)
        assertEquals(listOf("A Guest", ""), feed.episodes.map { it.author })
    }

    @Test
    fun `the plain title wins over the one for Apple, wherever it stands`() {
        val feed = parse(rss(
            item("<title>S1E1: Full title</title><itunes:title>Full title</itunes:title>") +
                item("<itunes:title>Short</itunes:title><title>Long</title>", "https://cdn.example/2.mp3") +
                item("<itunes:title>Only this</itunes:title>", "https://cdn.example/3.mp3")
        ))
        assertEquals(listOf("S1E1: Full title", "Long", "Only this"), feed.episodes.map { it.title })
    }

    @Test
    fun `only episodes on the web count, and white space around an address goes`() {
        val feed = parse(rss(
            item("<title>Web</title>", "  https://cdn.example/1.mp3\n") + item("<title>File</title>", "file:///sdcard/secret.mp3") +
                item("<title>Content</title>", "content://media/external/audio/1") + item("<title>Ftp</title>", "ftp://example.com/1.mp3")
        ))
        assertEquals(listOf("https://cdn.example/1.mp3"), feed.episodes.map { it.url })
        assertEquals("https://cdn.example/1.mp3", feed.episodes.single().guid)
    }

    @Test
    fun `nothing that a feed refers to is fetched or read`() {
        val secret = java.io.File.createTempFile("secret", ".txt").apply { writeText("TOP SECRET"); deleteOnExit() }
        val xml = """<?xml version="1.0"?><!DOCTYPE rss [<!ENTITY x SYSTEM "${secret.toURI()}">]>""" + rss(item("<title>One &x;</title>"))
        assertEquals("One", parse(xml).episodes.single().title)
    }

    @Test
    fun `entities that refer to each other do not fill the memory`() {
        val levels = (1..9).joinToString("") { n -> "<!ENTITY e$n \"${"&e${n - 1};".repeat(10)}\">" }
        val xml = """<?xml version="1.0"?><!DOCTYPE rss [<!ENTITY e0 "${"x".repeat(1000)}">$levels]>""" + rss(item("<title>&e9;</title>"))
        // The parser of the computer refuses it itself, Android's older ones do not
        runCatching { parse(xml) }.onSuccess { assertTrue(it.episodes.single().title.length <= 2 * 1024 * 1024) }
            .onFailure { assertTrue(it.toString(), it is SAXException) }
    }

    @Test
    fun `very long show notes are cut off`() {
        val feed = parse(rss(item("<title>One</title><description>${"word ".repeat(600_000)}</description>")))
        assertTrue(feed.episodes.single().description.length in 1_000_000..2 * 1024 * 1024)
    }

    @Test
    fun `what is no XML says so`() {
        assertThrows(SAXException::class.java) { parse("ID3\u0004 this is audio") }
    }
}
