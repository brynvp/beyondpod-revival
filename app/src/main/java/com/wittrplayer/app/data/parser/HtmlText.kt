package com.wittrplayer.app.data.parser

import android.text.Html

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
    private val EMPTY_LINES = Regex("[ \\t]*\\n([ \\t]*\\n){2,}")

    fun plain(text: String): String {
        if (!isHtml(text)) return text.trim()
        var result = read(text)
        if (TAG.containsMatchIn(result)) result = read(result)   // it was escaped twice
        return result.replace("\uFFFC", "").replace('\u00A0', ' ').replace(EMPTY_LINES, "\n\n").trim()   // U+FFFC stands for a picture
    }

    private fun isHtml(text: String) = TAG.containsMatchIn(text) || ENTITY.containsMatchIn(text)

    private fun read(text: String): String {
        val html = when {
            // Only entities: a < here is no tag
            !TAG.containsMatchIn(text) -> text.replace("<", "&lt;")
            else                       -> text.replace(INVISIBLE, "")
        }
        // HTML ignores line breaks. Without a single paragraph they are what divides the text.
        val withBreaks = if (BLOCK.containsMatchIn(html)) html else html.replace("\r\n", "\n").replace("\n", "<br>")
        return Html.fromHtml(withBreaks, Html.FROM_HTML_MODE_COMPACT).toString()
    }
}
