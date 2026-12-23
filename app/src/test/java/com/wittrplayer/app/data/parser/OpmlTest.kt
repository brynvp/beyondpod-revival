package com.wittrplayer.app.data.parser

import org.junit.Assert.assertEquals
import org.junit.Test

/** Podcast lists as the original BeyondPod and other players write them. */
class OpmlTest {

    private fun parse(body: String, start: String = "<?xml version='1.0' encoding='utf-8' standalone='no' ?>") =
        FeedParser().parseOpml("$start<opml version=\"1.1\"><head><title>BeyondPod Feeds</title></head><body>$body</body></opml>")

    private fun feed(name: String) = """<outline text="$name" type="rss" xmlUrl="http://example.com/$name" />"""

    @Test
    fun `folders become the categories of all podcasts in them`() {
        val feeds = parse("""<outline text="News">${feed("a")}${feed("b")}</outline><outline text="History">${feed("c")}</outline>${feed("d")}""")
        assertEquals(listOf("a" to "News", "b" to "News", "c" to "History", "d" to null), feeds.map { it.second to it.third })
        assertEquals("http://example.com/a", feeds.first().first)
    }

    @Test
    fun `a tab in the name of a folder becomes a space`() {
        assertEquals("Science and Technology", parse("""<outline text="Science and&#9;Technology">${feed("a")}</outline>""").single().third)
    }

    @Test
    fun `the folder for podcasts without a category is no category`() {
        assertEquals(null, parse("""<outline text="Uncategorized">${feed("a")}</outline>""").single().third)
    }

    @Test
    fun `an empty folder adds nothing, and a byte order mark does not matter`() {
        assertEquals(1, parse("""<outline text="Empty"></outline>${feed("a")}""", start = "\uFEFF<?xml version='1.0' encoding='utf-8'?>").size)
    }
}
