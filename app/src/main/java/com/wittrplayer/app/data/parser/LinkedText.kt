package com.wittrplayer.app.data.parser

import java.net.URLDecoder

/** A link in a text, from [start] until [end]. */
data class TextLink(val start: Int, val end: Int, val address: String)

/** Plain text with the links in it. Every address went through [safeAddress]. */
data class LinkedText(val text: String, val links: List<TextLink>) {

    /** The links whose address is not in the text itself, for the database. Null when there are none. */
    val encodedLinks: String?
        get() = links.filter { text.substring(it.start, it.end) != it.address }
            .joinToString("\n") { "${it.start} ${it.end} ${it.address}" }.ifEmpty { null }

    companion object {
        private val ADDRESS = Regex("""\bhttps?://[^\s<>"“”]+""", RegexOption.IGNORE_CASE)
        private val WEB = Regex("""^https?://[^/?#\s]+.*""", RegexOption.IGNORE_CASE)
        private val MAIL = Regex("""^mailto:([^?\s]+@[^?\s]+)(?:\?(.*))?$""", RegexOption.IGNORE_CASE)
        private val MAIL_FIELDS = setOf("subject", "body", "cc")

        /** Stored show notes: [text] is plain already, [encoded] comes from [encodedLinks]. */
        fun of(text: String, encoded: String?): LinkedText {
            val stored = encoded.orEmpty().lines().mapNotNull { line ->
                val (start, end, address) = line.split(" ", limit = 3).takeIf { it.size == 3 } ?: return@mapNotNull null
                TextLink(start.toIntOrNull() ?: return@mapNotNull null, end.toIntOrNull() ?: return@mapNotNull null, address)
            }
            return create(text, stored)
        }

        /** Leaves out what is unsafe, overlaps or is not in [text], and adds the addresses that are written out in it. */
        fun create(text: String, links: List<TextLink>): LinkedText {
            val result = mutableListOf<TextLink>()
            fun add(link: TextLink) {
                val address = safeAddress(link.address) ?: return
                if (link.start < 0 || link.end > text.length || link.start >= link.end) return
                if (result.none { link.start < it.end && it.start < link.end }) result += link.copy(address = address)
            }
            links.forEach(::add)
            ADDRESS.findAll(text).forEach { match ->
                val address = withoutPunctuation(match.value)
                add(TextLink(match.range.first, match.range.first + address.length, address))
            }
            return LinkedText(text, result.sortedBy { it.start })
        }

        private fun withoutPunctuation(address: String): String {
            var end = address.length
            while (end > 0 && (address[end - 1] in ".,;:!?'’*]}" || address[end - 1] == ')' && address.take(end).count { it == ')' } > address.take(end).count { it == '(' })) end--
            return address.take(end)
        }

        /** [address] when it is a web or mail address, else null: scripts, files and other apps are never opened from a text. */
        fun safeAddress(address: String): String? {
            // Browsers ignore line breaks in an address, so "java<break>script:" would be one
            val clean = address.filterNot { it.isISOControl() }.trim().replace(" ", "%20")
            if (WEB.matches(clean)) return clean
            val (to, query) = MAIL.matchEntire(clean)?.destructured ?: return null
            // No attachments, and nobody whom the user does not see
            val fields = query.replace("&amp;", "&").split("&").filter { field ->
                runCatching { URLDecoder.decode(field.substringBefore('='), "UTF-8") }.getOrNull()?.lowercase() in MAIL_FIELDS
            }
            return "mailto:$to" + if (fields.isEmpty()) "" else fields.joinToString("&", "?")
        }
    }
}
