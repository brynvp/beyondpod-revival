package com.wittrplayer.app.data.parser

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.xml.parsers.SAXParserFactory

/**
 * One podcast in a podcast list.
 *
 * @param address as written in the file, or empty without one
 * @param name empty when the file has none
 * @param category null when it is in no group
 * @param isSecondary this app wrote the podcast here for its second category
 */
data class OpmlPodcast(val address: String, val name: String, val category: String?, val isSecondary: Boolean = false)

/** A podcast list. Both lists are in the order of the file, and every podcast entry is there, also when it cannot be used. */
data class OpmlFile(val categories: List<String>, val podcasts: List<OpmlPodcast>)

/** One entry to write. */
data class OpmlEntry(val title: String, val address: String, val website: String, val isSecondary: Boolean = false)

/** Podcast lists (OPML) as this app, the original BeyondPod and other podcast apps write them. */
object Opml {

    private val SPACES = Regex("[\\s\\u00A0]+")
    private const val UNCATEGORIZED = "Uncategorized"
    private const val WRAPPER = "feeds"
    private const val NAMESPACE = "https://github.com/wittrplayer/wittrplayer"
    private const val SECONDARY = "wittrplayer:secondary"

    /** An "&" that starts no entity, which some apps write in addresses, and characters that XML does not allow. */
    private val BARE_AMPERSAND = Regex("&(?!(?:#\\d+|#[xX][0-9a-fA-F]+|amp|lt|gt|quot|apos);)")
    private val NOT_XML = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\uFFFE\\uFFFF]")

    /** The original BeyondPod writes a tab in some names. */
    fun cleanName(name: String): String = name.replace(SPACES, " ").trim()

    /** The same for names that are the same category. */
    fun nameKey(name: String): String = cleanName(name).lowercase(Locale.ROOT)

    // ── Reading ───────────────────────────────────────────────────────────────

    /** Throws [SAXException] when [xml] is not a podcast list. */
    fun read(xml: String): OpmlFile {
        val text = xml.trimStart { it == '\uFEFF' || it.isWhitespace() }
        val root = try {
            parse(text)
        } catch (_: SAXException) {
            parse(text.replace(NOT_XML, "").replace(BARE_AMPERSAND, "&amp;"))
        }
        // Pocket Casts puts everything into one group with this name, which is no category
        val only = root.children.singleOrNull()
        return Collector().apply { addAll(if (only != null && only.isGroup && only.name.equals(WRAPPER, ignoreCase = true)) only else root, null) }.result()
    }

    private class Outline(attrs: Attributes?) {
        private val values = buildMap { if (attrs != null) for (i in 0 until attrs.length) put(attrs.getQName(i).lowercase(Locale.ROOT), attrs.getValue(i)) }
        val children = mutableListOf<Outline>()
        val name = cleanName(values["text"]?.takeIf { it.isNotBlank() } ?: values["title"].orEmpty())
        val address = values["xmlurl"]?.trim().orEmpty()
        val isSecondary = values[SECONDARY] == "true"

        /** Without an address it can still be meant as a podcast, and then the import says that the address is missing. */
        val isPodcast = "xmlurl" in values || "htmlurl" in values || values["type"].equals("rss", ignoreCase = true)
        val isGroup get() = !isPodcast && children.isNotEmpty()
    }

    private fun parse(text: String): Outline {
        val root = Outline(null)
        var isOpml = false
        SAXParserFactory.newInstance().newSAXParser().parse(InputSource(StringReader(text)), object : DefaultHandler() {
            private val open = ArrayDeque(listOf(root))

            private fun isOutline(localName: String?, qName: String?) =
                (qName?.takeIf { it.isNotEmpty() } ?: localName.orEmpty()).equals("outline", ignoreCase = true)

            override fun startElement(uri: String?, localName: String?, qName: String?, attrs: Attributes) {
                if ((qName?.takeIf { it.isNotEmpty() } ?: localName).equals("opml", ignoreCase = true)) isOpml = true
                if (isOutline(localName, qName)) open.addLast(Outline(attrs).also { open.last().children += it })
            }

            override fun endElement(uri: String?, localName: String?, qName: String?) {
                if (isOutline(localName, qName)) open.removeLast()
            }

            // Never fetches anything that the file refers to
            override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader(""))
        })
        if (!isOpml) throw SAXException("Not a podcast list")
        return root
    }

    private class Collector {
        private val categories = LinkedHashSet<String>()
        private val podcasts = mutableListOf<OpmlPodcast>()

        fun result() = OpmlFile(categories.toList(), podcasts)

        /** A podcast in a group inside another group belongs to the inner one. */
        fun addAll(group: Outline, category: String?) {
            for (outline in group.children) when {
                outline.isGroup -> {
                    val name = if (outline.name.isEmpty()) category else outline.name.takeUnless { it.equals(UNCATEGORIZED, ignoreCase = true) }
                    // A group that only holds other groups has no podcasts of its own to show
                    if (name != null && outline.children.any { !it.isGroup }) categories += name
                    addAll(outline, name)
                }
                // Nothing but a name: an empty group. Between podcasts in a group it is one of them, without its address.
                !outline.isPodcast && category == null -> if (outline.name.isNotEmpty() && !outline.name.equals(UNCATEGORIZED, ignoreCase = true)) categories += outline.name
                else -> {
                    podcasts += OpmlPodcast(outline.address, outline.name, category, outline.isSecondary)
                    addAll(outline, category)
                }
            }
        }
    }

    // ── Writing ───────────────────────────────────────────────────────────────

    /** @param groups the podcasts of each category, in order. The ones without a category have null, and are not in a group. */
    fun write(groups: List<Pair<String?, List<OpmlEntry>>>, now: ZonedDateTime): String = buildString {
        val namespace = if (groups.any { (_, entries) -> entries.any { it.isSecondary } }) " xmlns:wittrplayer=\"$NAMESPACE\"" else ""
        appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        appendLine("""<opml version="2.0"$namespace>""")
        appendLine("  <head>")
        appendLine("    <title>WittrPlayer subscriptions</title>")
        appendLine("    <dateCreated>${DateTimeFormatter.RFC_1123_DATE_TIME.format(now)}</dateCreated>")
        appendLine("  </head>")
        appendLine("  <body>")
        for ((name, entries) in groups) {
            val indent = if (name == null) "    " else "      "
            if (name != null) append("    <outline text=\"${escape(name)}\" title=\"${escape(name)}\"").appendLine(if (entries.isEmpty()) "/>" else ">")
            for (entry in entries) {
                val title = escape(entry.title)
                append(indent).append("<outline text=\"$title\" title=\"$title\" type=\"rss\" xmlUrl=\"${escape(entry.address)}\"")
                if (entry.website.isNotBlank()) append(" htmlUrl=\"${escape(entry.website)}\"")
                if (entry.isSecondary) append(" $SECONDARY=\"true\"")
                appendLine("/>")
            }
            if (name != null && entries.isNotEmpty()) appendLine("    </outline>")
        }
        appendLine("  </body>")
        appendLine("</opml>")
    }

    private fun escape(text: String) = text.replace(NOT_XML, "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")
}
