package com.wittrplayer.app.data.parser

import org.junit.Assert.assertEquals
import org.junit.Test

/** On a device, because Android's own HTML reader does the work. */
class HtmlTextTest {

    private fun check(expected: String, html: String) {
        assertEquals(expected, HtmlText.plain(html))
        assertEquals("a second time changes nothing", expected, HtmlText.plain(expected))
    }

    @Test
    fun paragraphs() {
        check("One\nTwo", "<p>One</p>\n<p class=\"x\">Two</p>")
        check("One\nTwo\nThree", "One<br>Two<br/>Three")
        check("One\nTwo", "<P>One</P><DIV>Two</DIV>")
        check("One\n\nTwo", "One\n\n<b>Two</b>")   // only inline tags: the line breaks count
    }

    @Test
    fun links() = check("Read the notes here.", "<p>Read <a href=\"https://example.com/?a=1&amp;b=2\">the notes</a> here.</p>")

    /** The words of each link with its address. */
    private fun links(html: String): List<Pair<String, String>> = HtmlText.linked(html).run {
        assertEquals("the same text as in a list", HtmlText.plain(html), text)
        links.map { text.substring(it.start, it.end) to it.address }
    }

    @Test
    fun linksKeepTheirPlace() {
        assertEquals(
            listOf("the notes" to "https://example.com/?a=1&b=2", "Mail us" to "mailto:us@example.com", "https://example.org/x" to "https://example.org/x"),
            links("<p>\n&nbsp;<img src=\"https://t.example/p.gif\">Read <a href=\"https://example.com/?a=1&amp;b=2\">the notes</a> here.</p><p></p><p>&nbsp;</p>" +
                "<p><br><br><br><a href='mailto:us@example.com'>Mail us</a> or see https://example.org/x.</p>")
        )
        assertEquals(listOf("here" to "https://example.com/"), links("&lt;p&gt;Look &lt;a href=\"https://example.com/\"&gt;here&lt;/a&gt;&lt;/p&gt;"))
        assertEquals(listOf("https://example.com/a" to "https://example.com/a"), links("One\n\nhttps://example.com/a\n"))
    }

    @Test
    fun unsafeLinksAreOnlyText() = assertEquals(
        emptyList<Any>(),
        links(listOf("javascript:alert(1)", "java&#10;script:alert(1)", "intent://x#Intent;end", "file:///sdcard/x", "content://x/y", "data:text/html,x", "/here", "")
            .joinToString("") { "<p><a href=\"$it\">Tap</a></p>" } + "<script>go('https://evil.example')</script><iframe src=\"https://evil.example\"></iframe>")
    )

    @Test
    fun entities() {
        check("Q&A \u2013 it\u2019s \u201Cgood\u201D \u00E9 \u2026", "Q&amp;A &ndash; it&rsquo;s &#8220;good&#x201D; &eacute; &hellip;")
        check("a b", "a&nbsp;b")
        check("One\nTwo & three", "One\nTwo &amp; three")
    }

    @Test
    fun htmlThatWasEscaped() = check("Hello world", "&lt;p&gt;Hello &lt;b&gt;world&lt;/b&gt;&lt;/p&gt;")

    @Test
    fun plainText() {
        for (text in listOf("One\n\nTwo", "1 < 2 and 3 > 2", "I <3 this", "Q&A with R&D; more", "Write to <me@example.com>", "https://example.com/?a=1&b=2", ""))
            check(text, text)
        check("1 < 2 & 3 > 2", "1 < 2 &amp; 3 > 2")
    }

    @Test
    fun whatIsNotText() = check("Text", "<style>p { color: red }</style><!-- note --><p><img src=\"x.png\">Text</p><script>go()</script>")

    /** Android reads a list as bare lines, so the items would run into the text around them. */
    @Test
    fun aList_keepsItsItems() {
        check("In this episode:\n\n\u2022 One\n\u2022 Two with a link\n\nAfter", "<p>In this episode:</p><ul><li>One</li><li>Two <a href=\"https://example.com\">with a link</a></li></ul><p>After</p>")
        check("\u2022 First\n\u2022 Second", "<ol>\n<li>First</li>\n<li>Second</li>\n</ol>")
        val linked = HtmlText.linked("<ul><li><a href=\"https://example.com/a\">Here</a></li></ul>")
        assertEquals("Here", linked.text.substring(linked.links.single().start, linked.links.single().end))
    }
}
