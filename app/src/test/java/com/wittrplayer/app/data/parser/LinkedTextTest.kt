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
        assertEquals(emptyList<String>(), addresses("nothing here, not even www.example.com or ftp://example.com"))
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
