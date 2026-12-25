package com.wittrplayer.app.data.parser

import android.text.Html
import android.text.SpannableStringBuilder
import android.text.style.URLSpan

/**
 * Turns a description into plain text. Feeds send plain text, HTML, or HTML that was escaped twice, and do not say which.
 * The text of a link stays, its address goes. Text without HTML comes back as it is, so this can run again on its own result.
 */
object HtmlText {

    private const val NAMES = "p|br|div|span|a|b|i|u|s|em|strong|small|font|ul|ol|li|h[1-6]|hr|img|figure|figcaption|blockquote|pre|code|" +
        "table|thead|tbody|tr|td|th|sup|sub|del|center|section|article|iframe|video|audio|script|style"
    private val TAG = Regex("</?($NAMES)(\\s[^<>]*)?/?>|<!--", RegexOption.IGNORE_CASE)
    private val BLOCK = Regex("<(p|br|div|li|h[1-6]|tr|blockquote)(\\s[^<>]*)?/?>", RegexOption.IGNORE_CASE)
    private val ENTITY = Regex("&(#\\d{1,7}|#[xX][0-9a-fA-F]{1,6}|[A-Za-z][A-Za-z0-9]{1,30});")
    private val INVISIBLE = Regex("<(script|style)\\b.*?</\\1\\s*>|<!--.*?-->", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val LIST = Regex("<(ul|ol)(\\s[^<>]*)?>", RegexOption.IGNORE_CASE)
    private val LIST_END = Regex("</(ul|ol)\\s*>", RegexOption.IGNORE_CASE)
    private val ITEM = Regex("\\s*<li(\\s[^<>]*)?>\\s*", RegexOption.IGNORE_CASE)
    private val ITEM_END = Regex("</li\\s*>", RegexOption.IGNORE_CASE)
    private val EMPTY_LINES = Regex("[ \\t]*\\n([ \\t]*\\n){2,}")

    fun plain(text: String): String {
        return if (isHtml(text)) clean(text).toString() else text.trim()
    }

    /** The same text as [plain], with its links. Pictures and scripts are gone, and nothing is fetched. */
    fun linked(text: String): LinkedText {
        if (!isHtml(text)) return LinkedText.create(text.trim(), emptyList())
        val result = clean(text)
        val links = result.getSpans(0, result.length, URLSpan::class.java).map { TextLink(result.getSpanStart(it), result.getSpanEnd(it), it.url.orEmpty()) }
        return LinkedText.create(result.toString(), links)
    }

    /** Changes the text in place, so that the links stay where they belong. */
    private fun clean(text: String): SpannableStringBuilder {
        var result = read(text)
        if (TAG.containsMatchIn(result)) result = read(result.toString())   // it was escaped twice
        for (i in result.indices.reversed()) when (result[i]) {
            '\uFFFC' -> result.delete(i, i + 1)   // stands for a picture
            '\u00A0' -> result.replace(i, i + 1, " ")
        }
        EMPTY_LINES.findAll(result.toString()).toList().asReversed().forEach { result.replace(it.range.first, it.range.last + 1, "\n\n") }
        result.delete(result.trimEnd().length, result.length)
        result.delete(0, result.length - result.trimStart().length)
        return result
    }

    private fun isHtml(text: String) = TAG.containsMatchIn(text) || ENTITY.containsMatchIn(text)

    private fun read(text: String): SpannableStringBuilder {
        val html = when {
            // Only entities: a < here is no tag
            !TAG.containsMatchIn(text) -> text.replace("<", "&lt;")
            else                       -> text.replace(INVISIBLE, "")
        }
        // HTML ignores line breaks. Without a single paragraph they are what divides the text.
        val withBreaks = if (BLOCK.containsMatchIn(html)) html else html.replace("\r\n", "\n").replace("\n", "<br>")
        // Android reads a list as lines without a mark, so each item gets one here
        val withItems = withBreaks.replace(LIST, "<br>").replace(LIST_END, "<br><br>").replace(ITEM_END, "").replace(ITEM, "<br>\u2022 ")
        return SpannableStringBuilder(Html.fromHtml(withItems, Html.FROM_HTML_MODE_COMPACT))
    }
}
