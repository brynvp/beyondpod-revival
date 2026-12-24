package com.wittrplayer.app.data.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.xml.sax.SAXException
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** Podcast lists as the original BeyondPod and other players write them. */
class OpmlTest {

    private fun file(name: String) = Opml.read(javaClass.getResource("/opml/$name")!!.readText())
    private fun body(xml: String) = Opml.read("<opml version=\"2.0\"><body>$xml</body></opml>")
    private fun feed(name: String) = """<outline text="$name" type="rss" xmlUrl="http://example.com/$name" />"""
    private val OpmlFile.placed get() = podcasts.map { it.name to it.category }

    @Test
    fun `AntennaPod has a flat list`() {
        val file = file("antennapod.opml")
        assertEquals(emptyList<String>(), file.categories)
        assertEquals(listOf("Zebra Talk" to null, "Apples & Pears" to null, "Middle Ground" to null), file.placed)
        assertEquals("https://example.com/apples.xml?a=1&b=2", file.podcasts[1].address)
    }

    @Test
    fun `the one group of Pocket Casts is no category`() {
        val file = file("pocketcasts.opml")
        assertEquals(emptyList<String>(), file.categories)
        assertEquals(listOf("Zebra Talk" to null, "Apples" to null), file.placed)
    }

    @Test
    fun `a group called feeds is a category when there is something next to it`() {
        assertEquals(listOf("feeds"), body("""<outline text="feeds">${feed("a")}</outline>${feed("b")}""").categories)
        // Groups inside the wrapper are real ones
        val nested = body("""<outline text="Feeds"><outline text="News">${feed("a")}</outline>${feed("b")}</outline>""")
        assertEquals(listOf("News") to listOf("a" to "News", "b" to null), nested.categories to nested.placed)
    }

    @Test
    fun `an awkward file keeps every entry`() {
        val file = file("awkward.opml")
        assertEquals(listOf("Technology", "Phones", "Science and Nature", "Empty Group"), file.categories)
        assertEquals(
            listOf(
                "Pocket Computers" to "Phones", "In Both" to "Technology", "Only a Title" to "Technology", "In Both" to "Science and Nature",
                "" to "Science and Nature", "Small Letters" to "Science and Nature", "No Address" to "Science and Nature",
                "Bare Ampersand" to "Science and Nature", "Dead Server" to "Science and Nature", "Loose" to null
            ), file.placed
        )
        assertEquals("https://example.com/small.xml", file.podcasts.single { it.name == "Small Letters" }.address)
        assertEquals("https://example.com/amp.xml?a=1&b=2", file.podcasts.single { it.name == "Bare Ampersand" }.address)
        assertEquals(listOf("No Address"), file.podcasts.filter { it.address.isEmpty() }.map { it.name })
    }

    @Test
    fun `the categories of BeyondPod keep their order, and its folder for the rest is none`() {
        val file = file("beyondpod.opml")
        assertEquals(
            listOf("News", "Sports", "Entertainment", "Science and Technology", "Business and Finance", "Popular", "iTunes Subscribed Feeds", "History"),
            file.categories
        )
        assertEquals(listOf("Z 0", "A 0", "Z 1"), file.podcasts.take(3).map { it.name })
        assertEquals("http://example.com/0z", file.podcasts[0].address)
        assertEquals(null, body("""<outline text="Uncategorized">${feed("a")}</outline>""").podcasts.single().category)
    }

    @Test
    fun `a podcast without an address counts, between the others in a group also without a type`() {
        assertEquals(listOf("a" to "News", "b" to "News"), body("""<outline text="News">${feed("a")}<outline text="b"/></outline>""").placed)
        assertEquals(listOf("c" to null), body("""<outline type="rss" text="c"/>""").placed)
    }

    @Test
    fun `a file that is no podcast list is refused`() {
        listOf("", "hello", "<html><body>x</body></html>", "<rss><channel/></rss>", "<opml><body>").forEach {
            assertThrows(it, SAXException::class.java) { Opml.read(it) }
        }
    }

    @Test
    fun `what is written has the standard attributes and can be read back`() {
        fun entry(title: String, website: String = "", isSecondary: Boolean = false) = OpmlEntry(title, "https://example.com/?t=$title&x=1", website, isSecondary)
        val written = Opml.write(
            listOf(
                "Rock & \"Roll\"" to listOf(entry("<Z>", "https://example.com/z"), entry("Two", isSecondary = true)),
                "Empty" to emptyList(), "News" to listOf(entry("Two")), null to listOf(entry("Loose\u0001"))
            ), ZonedDateTime.of(2026, 12, 24, 9, 0, 0, 0, ZoneOffset.UTC)
        )
        assertTrue(written, "<dateCreated>Thu, 24 Dec 2026 09:00:00 GMT</dateCreated>" in written)
        assertTrue(written, """<outline text="&lt;Z&gt;" title="&lt;Z&gt;" type="rss" xmlUrl="https://example.com/?t=&lt;Z&gt;&amp;x=1" htmlUrl="https://example.com/z"/>""" in written)
        val read = Opml.read(written)
        assertEquals(listOf("Rock & \"Roll\"", "Empty", "News"), read.categories)
        assertEquals(listOf("<Z>" to "Rock & \"Roll\"", "Two" to "Rock & \"Roll\"", "Two" to "News", "Loose" to null), read.placed)
        assertEquals(listOf(false, true, false, false), read.podcasts.map { it.isSecondary })
        assertEquals("https://example.com/?t=<Z>&x=1", read.podcasts[0].address)
        assertFalse("wittrplayer:" in Opml.write(listOf(null to listOf(entry("a"))), ZonedDateTime.now()))
    }
}
