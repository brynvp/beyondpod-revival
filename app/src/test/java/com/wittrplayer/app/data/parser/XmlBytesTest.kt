package com.wittrplayer.app.data.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class XmlBytesTest {

    private val feed = """<rss version="2.0"><channel><title>Café Zürich – naïve</title>
        <item><title>Ünö</title><enclosure url="https://cdn.example/1.mp3"/></item></channel></rss>"""

    private fun titles(bytes: ByteArray, byServer: Charset? = null): Pair<String, String> {
        val start = bytes.copyOf(minOf(bytes.size, XmlBytes.START))
        val parsed = FeedParser().parse(XmlBytes.reader(bytes.inputStream(), start, byServer))
        return parsed.title to parsed.episodes.single().title
    }

    private val expected = "Café Zürich – naïve" to "Ünö"

    @Test
    fun `white space or a mark before the declaration`() {
        val text = """<?xml version="1.0" encoding="UTF-8"?>$feed"""
        assertEquals(expected, titles(text.toByteArray()))
        assertEquals(expected, titles("\n\r\n  \t$text".toByteArray()))
        assertEquals(expected, titles(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "\n$text".toByteArray()))
        assertEquals(expected, titles(feed.toByteArray()))
    }

    @Test
    fun `an encoding that Android's parser does not know`() {
        val windows = Charset.forName("windows-1252")
        assertEquals(expected, titles("""<?xml version="1.0" encoding="windows-1252"?>$feed""".toByteArray(windows)))
        assertEquals(expected, titles("""<?xml version='1.0' encoding='ISO-8859-1'?>$feed""".replace("–", "-").toByteArray(Charsets.ISO_8859_1)).let { it.first.replace("-", "–") to it.second })
    }

    @Test
    fun `the encoding that the server names counts when the document names none`() {
        val windows = Charset.forName("windows-1252")
        assertEquals(expected, titles("""<?xml version="1.0"?>$feed""".toByteArray(windows), byServer = windows))
        // The document knows better than the server
        assertEquals(expected, titles("""<?xml version="1.0" encoding="UTF-8"?>$feed""".toByteArray(), byServer = windows))
    }

    @Test
    fun `sixteen bits per letter, with its mark`() {
        assertEquals(expected, titles("""<?xml version="1.0" encoding="UTF-16"?>$feed""".toByteArray(Charsets.UTF_16)))
    }

    @Test
    fun `an unknown or wrong name falls back`() {
        assertEquals(Charsets.UTF_8, XmlBytes.charset("""<?xml version="1.0" encoding="klingon"?><a/>""".toByteArray()))
        assertEquals(Charsets.UTF_8, XmlBytes.charset("""<?xml version="1.0" encoding="UTF-16"?><a/>""".toByteArray()))
        assertEquals(Charsets.UTF_8, XmlBytes.charset(ByteArray(0)))
    }

    @Test
    fun `what can be XML and what cannot`() {
        assertTrue(XmlBytes.startsAsXml("  \n<rss>".toByteArray()))
        assertTrue(XmlBytes.startsAsXml("<a/>".toByteArray(Charsets.UTF_16)))
        assertFalse(XmlBytes.startsAsXml("ID3\u0004audio".toByteArray()))
        assertFalse(XmlBytes.startsAsXml("{\"feeds\": []}".toByteArray()))
        assertFalse(XmlBytes.startsAsXml("   ".toByteArray()))
    }
}
