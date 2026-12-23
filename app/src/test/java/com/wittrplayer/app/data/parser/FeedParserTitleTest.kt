package com.wittrplayer.app.data.parser

import org.junit.Assert.assertEquals
import org.junit.Test

/** The title of a picture or a file (`media:title`) is not the title of the episode. */
class FeedParserTitleTest {

    private fun titles(vararg items: String): List<String> {
        val xml = """<rss version="2.0" xmlns:media="http://search.yahoo.com/mrss/" xmlns:m="http://search.yahoo.com/mrss/"><channel>
            <media:title>cover.jpg</media:title><title>Feed</title>""" +
            items.joinToString("") { """<item>$it<enclosure url="https://cdn.example/1.mp3" type="audio/mpeg"/></item>""" } +
            "</channel></rss>"
        val feed = FeedParser().parse(xml.byteInputStream())
        assertEquals("Feed", feed.title)
        return feed.episodes.map { it.title }
    }

    @Test
    fun `a media title never replaces the title, wherever it stands`() {
        val media = """<media:content url="https://cdn.example/1.jpg" medium="image"><media:title>photo.jpg</media:title></media:content>"""
        assertEquals(
            listOf("Episode", "Episode", "Episode"),
            titles("<title>Episode</title>$media", "$media<title>Episode</title>", "<title>Episode</title><m:title>photo.jpg</m:title>")
        )
    }

    @Test
    fun `without a title of its own, the episode gets the media title`() {
        assertEquals(listOf("Clip"), titles("<media:title>Clip</media:title>"))
    }
}
