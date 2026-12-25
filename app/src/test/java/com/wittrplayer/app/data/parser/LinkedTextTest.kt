package com.wittrplayer.app.data.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinkedTextTest {

    private fun addresses(text: String) = LinkedText.create(text, emptyList()).links.map { it.address }

    @Test
    fun `only web and mail addresses are safe`() {
        for (address in listOf("https://example.com/?a=1&b=2#c", "HTTP://example.com", "mailto:me@example.com", "mailto:me@example.com?subject=Hi&body=All%20good"))
            assertEquals(address, LinkedText.safeAddress(address))
        for (address in listOf(
            "javascript:alert(1)", " JavaScript:alert(1)", "java\nscript:alert(1)", "data:text/html,<script>", "file:///data/data/x", "content://x/y",
            "intent://x#Intent;scheme=http;end", "tel:123", "sms:123", "market://details?id=x", "wittrplayer:x", "/relative", "//example.com", "example.com",
            "https:", "https://", "https:///path", "mailto:", "mailto:?subject=x", ""
        )) assertNull(address, LinkedText.safeAddress(address))
    }

    @Test
    fun `odd web and mail addresses are cleaned up`() {
        assertEquals("https://example.com/a%20b", LinkedText.safeAddress(" https://example.com/\na b "))
        assertEquals("mailto:me@example.com?subject=Hi", LinkedText.safeAddress("mailto:me@example.com?attach=/sdcard/x&subject=Hi&bcc=you@example.com&%61ttachment=y"))
    }

    @Test
    fun `addresses in the text are links, without the punctuation around them`() {
        assertEquals(listOf("https://example.com/a", "http://example.org"), addresses("See https://example.com/a, or (http://example.org)."))
        assertEquals(listOf("https://en.wikipedia.org/wiki/Film_(1965)"), addresses("https://en.wikipedia.org/wiki/Film_(1965)!"))
        assertEquals(emptyList<String>(), addresses("nothing here, not even ftp://example.com/file"))
    }

    private fun linked(text: String) = LinkedText.create(text, emptyList()).links.map { text.substring(it.start, it.end) to it.address }

    @Test
    fun `addresses without http are links when they are clearly web addresses, and open with https`() {
        for ((text, written) in listOf(
            "Visit www.example.com for more" to "www.example.com", "See www.example.museum." to "www.example.museum",
            "More at example.com/page." to "example.com/page", "Support us: patreon.example.com/show?tier=2, thanks" to "patreon.example.com/show?tier=2",
            "Find us on example.com." to "example.com", "Go to example.org" to "example.org", "It is on example.co.uk and elsewhere" to "example.co.uk",
            "(example.io/a_(b))" to "example.io/a_(b)", "Short link: youtu.be/abc123" to "youtu.be/abc123", "WWW.EXAMPLE.COM" to "WWW.EXAMPLE.COM",
            "Listen on example.fm!" to "example.fm", "my-show.example.net/feed" to "my-show.example.net/feed"
        )) assertEquals(text, listOf(written to "https://$written"), linked(text))
        assertEquals(listOf("example.com", "www.example.org/x"), linked("Both example.com and www.example.org/x").map { it.first })
    }

    @Test
    fun `file names, abbreviations, numbers and mail addresses are no links`() {
        for (text in listOf(
            "Download episode.mp3 here", "the file notes.txt", "read README.md first", "run setup.sh", "a clip.mov and an archive.zip",
            "e.g. this", "i.e. that", "at 10 a.m. or 5 p.m. today", "U.S. and U.K. listeners", "it costs 3.50 or 1.000,00", "version 2.0.1", "1.5x speed",
            "and so on...", "wait...what", "the end.It was good", "Thanks.In this episode", "a sentence.To be continued", "done.so we go", "see you.be well",
            "write to me@example.com", "first.last@example.com", "Dr.No", "www.", "www. example", "example.comic book", "node.js rocks", "Mr.Co"
        )) assertEquals(text, emptyList<Pair<String, String>>(), linked(text))
    }

    @Test
    fun `an address with http keeps it, and is one link`() {
        assertEquals(listOf("https://www.example.com/a" to "https://www.example.com/a"), linked("https://www.example.com/a"))
        assertEquals(listOf("http://example.com" to "http://example.com"), linked("http://example.com"))
    }

    @Test
    fun `links survive the database, and nothing unsafe or out of place comes back`() {
        val text = "Read the notes at https://example.com/x today"
        val linked = LinkedText.create(text, listOf(TextLink(5, 14, "https://example.com/notes")))
        assertEquals(listOf("https://example.com/notes", "https://example.com/x"), linked.links.map { it.address })
        assertEquals("5 14 https://example.com/notes", linked.encodedLinks)
        assertEquals(linked, LinkedText.of(text, linked.encodedLinks))
        assertNull(LinkedText.create("https://example.com", emptyList()).encodedLinks)
        for (bad in listOf("5 14 javascript:x", "5 999 https://a.example", "-1 3 https://a.example", "9 5 https://a.example", "x y z", "5 14", ""))
            assertEquals(bad, emptyList<TextLink>(), LinkedText.of("Read the notes", bad).links)
    }
}
