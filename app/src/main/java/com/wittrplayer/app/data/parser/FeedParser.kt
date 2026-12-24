package com.wittrplayer.app.data.parser

import com.wittrplayer.app.service.AppLog
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import java.io.StringReader
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoField
import java.util.Locale
import javax.inject.Inject
import javax.xml.parsers.SAXParserFactory

/**
 * Custom SAX-based RSS 2.0 / Atom 1.0 parser. No third-party RSS library (CLAUDE.md rule).
 *
 * Handles:
 * - RSS 2.0 `<channel>` / `<item>` structure
 * - Atom 1.0 `<feed>` / `<entry>` structure
 * - iTunes namespace (`itunes:duration`, `itunes:image`, `itunes:author`, `itunes:summary`)
 * - Media namespace (`media:content`)
 * - Podcast namespace chapters/transcript attributes
 */
class FeedParser @Inject constructor() {

    companion object {
        // Namespace URIs
        const val ITUNES_NS  = "http://www.itunes.com/dtds/podcast-1.0.dtd"
        const val MEDIA_NS   = "http://search.yahoo.com/mrss/"
        const val PODCAST_NS = "https://podcastindex.org/namespace/1.0"
        const val CONTENT_NS = "http://purl.org/rss/1.0/modules/content/"

        // SimpleDateFormat fallback patterns — used only when RFC_1123_DATE_TIME fails.
        // SimpleDateFormat is NOT thread-safe, so we use ThreadLocal to give each thread
        // its own set of instances. RFC_1123_DATE_TIME (stateless) handles the vast majority
        // of feeds; these fallbacks cover genuinely malformed or unusual date strings.
        // Uppercase Z = numeric offset (+0000); lowercase z = named TZ ("GMT", "EST", etc.)
        private val THREAD_LOCAL_FORMATS = ThreadLocal.withInitial {
            listOf(
                SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z",  Locale.US),
                SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z",  Locale.US),
                SimpleDateFormat("dd MMM yyyy HH:mm:ss Z",        Locale.US),
                SimpleDateFormat("dd MMM yyyy HH:mm:ss z",        Locale.US),
                SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss",     Locale.US),
                SimpleDateFormat("yyyy-MM-dd",                     Locale.US)
            )
        }

        // Covers RFC 2822 with colon-separated offset: "Thu, 01 May 2026 11:00:00 +00:00"
        // RFC_1123_DATE_TIME uses +HHMM (no colon); this builder uses +HH:MM (with colon).
        private val RFC2822_COLON_OFFSET: DateTimeFormatter = DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .parseLenient()
            .optionalStart().appendText(ChronoField.DAY_OF_WEEK,
                mapOf(1L to "Mon", 2L to "Tue", 3L to "Wed", 4L to "Thu",
                      5L to "Fri", 6L to "Sat", 7L to "Sun"))
            .appendLiteral(", ").optionalEnd()
            .appendValue(ChronoField.DAY_OF_MONTH, 1, 2, java.time.format.SignStyle.NOT_NEGATIVE)
            .appendLiteral(' ')
            .appendText(ChronoField.MONTH_OF_YEAR,
                mapOf(1L to "Jan", 2L to "Feb", 3L to "Mar", 4L to "Apr",
                      5L to "May", 6L to "Jun", 7L to "Jul", 8L to "Aug",
                      9L to "Sep", 10L to "Oct", 11L to "Nov", 12L to "Dec"))
            .appendLiteral(' ')
            .appendValue(ChronoField.YEAR, 4)
            .appendLiteral(' ')
            .appendValue(ChronoField.HOUR_OF_DAY, 2)
            .appendLiteral(':').appendValue(ChronoField.MINUTE_OF_HOUR, 2)
            .optionalStart().appendLiteral(':').appendValue(ChronoField.SECOND_OF_MINUTE, 2).optionalEnd()
            .appendLiteral(' ')
            .appendOffsetId()          // accepts +00:00, +05:30, Z, etc.
            .toFormatter()
            .withResolverStyle(java.time.format.ResolverStyle.LENIENT)
            .withChronology(java.time.chrono.IsoChronology.INSTANCE)

        private const val DATE_TAG = "WP.FeedParser"

        fun parseDate(raw: String): Long {
            if (raw.isBlank()) return 0L
            val trimmed = raw.trim()

            // 1. ISO 8601 / Atom — starts with a numeric year digit AND contains 'T' separator.
            // IMPORTANT: Day-of-week abbreviations "Tue" and "Thu" also contain uppercase 'T'
            // but are RFC 1123 dates, not ISO 8601. ISO 8601 always starts with a digit (the year);
            // RFC 1123 always starts with a letter (the day abbreviation). Without the isDigit()
            // guard, every Tuesday and Thursday episode was trapped here, both Instant.parse()
            // calls failed, and 0L was returned — RFC_1123_DATE_TIME was never reached.
            if (trimmed.isNotEmpty() && trimmed[0].isDigit() && trimmed.contains('T')) {
                return try {
                    Instant.parse(trimmed).toEpochMilli()
                } catch (_: DateTimeParseException) {
                    try { Instant.parse(trimmed.replace(" ", "T")).toEpochMilli() }
                    catch (e: Exception) {
                        // Previously silent — now logged so we can catch feeds with 'T' in a
                        // non-ISO date string that was silently returning 0L without a FAILED log.
                        AppLog.w(DATE_TAG, "parseDate: ISO8601 FAILED for '$trimmed': ${e.message}")
                        0L
                    }
                }
            }

            // 2. RFC 1123 / 2822 — handles "GMT", +HHMM (no colon), optional day-of-week.
            try {
                return DateTimeFormatter.RFC_1123_DATE_TIME
                    .parse(trimmed, ZonedDateTime::from)
                    .toInstant().toEpochMilli()
            } catch (_: Exception) {}

            // 3. RFC 2822 with colon-separated offset (+00:00 / +05:30 / Z).
            //    Some modern RSS generators emit ISO 8601 offsets instead of RFC 2822 +HHMM.
            try {
                return RFC2822_COLON_OFFSET.parse(trimmed, OffsetDateTime::from)
                    .toInstant().toEpochMilli()
            } catch (_: Exception) {}

            // 4. SimpleDateFormat fallbacks — thread-local, safe under concurrent refresh
            val fmts = THREAD_LOCAL_FORMATS.get()!!
            for (fmt in fmts) {
                try { return fmt.parse(trimmed)?.time ?: continue } catch (_: Exception) {}
            }

            // 5. Last resort — replace named TZ with numeric offset and retry
            val normalized = trimmed.replace(Regex("\\s+(GMT|UTC|UT)\\s*$"), " +0000")
            if (normalized != trimmed) {
                for (fmt in fmts) {
                    try { return fmt.parse(normalized)?.time ?: continue } catch (_: Exception) {}
                }
            }

            // All parsers failed — log the raw string so we can see the exact format in logcat.
            AppLog.w(DATE_TAG, "parseDate: FAILED for '$trimmed' — add format to FeedParser")
            return 0L
        }

        fun parseDuration(raw: String): Long {
            if (raw.isBlank()) return 0L
            val parts = raw.trim().split(":")
            return when (parts.size) {
                3 -> {
                    val h = parts[0].toLongOrNull() ?: 0L
                    val m = parts[1].toLongOrNull() ?: 0L
                    val s = parts[2].toLongOrNull() ?: 0L
                    (h * 3600 + m * 60 + s) * 1000L
                }
                2 -> {
                    val m = parts[0].toLongOrNull() ?: 0L
                    val s = parts[1].toLongOrNull() ?: 0L
                    (m * 60 + s) * 1000L
                }
                else -> (raw.trim().toLongOrNull() ?: 0L) * 1000L
            }
        }
    }

    // ── Public API ────────────────────────────────────────────────────────────

    fun parse(inputStream: InputStream): ParsedFeed {
        val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = true }
        val handler = FeedHandler()
        factory.newSAXParser().parse(inputStream, handler)
        return handler.build()
    }

    /** Parse OPML 2.0 and return list of (xmlUrl, title, categoryTitle?) triples. */
    fun parseOpml(xml: String): List<Triple<String, String, String?>> {
        val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = true }
        val handler = OpmlHandler()
        factory.newSAXParser().parse(InputSource(StringReader(xml.removePrefix("\uFEFF"))), handler)
        return handler.results
    }

    // ── RSS/Atom SAX handler ──────────────────────────────────────────────────

    private class FeedHandler : DefaultHandler() {

        private var feedTitle = ""; private var feedDesc = ""; private var feedImageUrl: String? = null
        private var feedAuthor = ""; private var feedWebsite = ""; private var feedLanguage = ""
        private var newFeedUrl = ""

        private val episodes = mutableListOf<ParsedEpisode>()
        private var ep: EpisodeBuilder? = null

        private var inChannel = false; private var inItem = false; private var inAtomEntry = false
        private var inChannelImage = false
        private val chars = StringBuilder()

        override fun startElement(uri: String, localName: String, qName: String, attrs: Attributes) {
            chars.clear()
            when {
                qName == "channel" -> inChannel = true
                qName == "item" -> { ep = EpisodeBuilder(); inItem = true }
                qName == "entry" -> { ep = EpisodeBuilder(); inAtomEntry = true }

                qName == "image" && inChannel && !inItem && !inAtomEntry -> inChannelImage = true

                qName == "enclosure" -> ep?.let { b ->
                    b.url = attrs.getValue("url") ?: b.url
                    b.mimeType = attrs.getValue("type") ?: "audio/mpeg"
                    b.fileSizeBytes = attrs.getValue("length")?.toLongOrNull() ?: 0L
                }

                qName == "link" && attrs.getValue("href") != null -> {
                    val href = attrs.getValue("href")!!
                    val rel  = attrs.getValue("rel") ?: "alternate"
                    val type = attrs.getValue("type") ?: ""
                    when {
                        rel == "enclosure" -> ep?.let { b ->
                            b.url = href; b.mimeType = type.ifEmpty { "audio/mpeg" }
                            b.fileSizeBytes = attrs.getValue("length")?.toLongOrNull() ?: 0L
                        }
                        // Not "self": that is the address of the feed, which can hold a private token
                        rel == "alternate" -> {
                            if (inItem || inAtomEntry) { if (ep?.link.isNullOrEmpty()) ep?.link = href }
                            else if (feedWebsite.isEmpty()) feedWebsite = href
                        }
                    }
                }

                qName == "itunes:image" || (uri == ITUNES_NS && localName == "image") -> {
                    val href = attrs.getValue("href") ?: return
                    if (inItem || inAtomEntry) ep?.imageUrl = href
                    else if (feedImageUrl == null) feedImageUrl = href
                }

                qName == "media:content" || (uri == MEDIA_NS && localName == "content") -> {
                    val url    = attrs.getValue("url") ?: return
                    val medium = attrs.getValue("medium") ?: ""
                    val type   = attrs.getValue("type") ?: ""
                    if ((medium == "audio" || medium == "video" || type.startsWith("audio") || type.startsWith("video"))
                        && ep?.url.isNullOrEmpty()) {
                        ep?.url = url; ep?.mimeType = type.ifEmpty { "audio/mpeg" }
                        ep?.fileSizeBytes = attrs.getValue("fileSize")?.toLongOrNull() ?: 0L
                    }
                }

                qName == "podcast:chapters" || (uri == PODCAST_NS && localName == "chapters") ->
                    ep?.chapterUrl = attrs.getValue("url")

                qName == "podcast:transcript" || (uri == PODCAST_NS && localName == "transcript") ->
                    if (ep?.transcriptUrl == null) ep?.transcriptUrl = attrs.getValue("url")
            }
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            val text = chars.toString().trim()
            // The title of a picture or a file, which is often not the title of the episode
            val isMediaTitle = qName == "media:title" || (uri == MEDIA_NS && localName == "title")

            when {
                qName == "item" || (inAtomEntry && (qName == "entry" || localName == "entry")) -> {
                    ep?.let { b ->
                        if (b.guid.isEmpty()) b.guid = b.url
                        if (b.url.isNotEmpty()) episodes.add(b.build())
                    }
                    ep = null; inItem = false; inAtomEntry = false
                }
                qName == "image" && inChannelImage -> inChannelImage = false
                qName == "channel" -> inChannel = false

                inItem || inAtomEntry -> {
                    val b = ep ?: return
                    when {
                        isMediaTitle                                              -> { if (b.title.isEmpty()) b.title = text }
                        localName == "title" || qName == "title"                  -> b.title = text
                        localName == "guid" || qName == "guid"                    -> b.guid = text
                        localName == "link" || qName == "link"                    -> { if (b.link.isEmpty()) b.link = text }
                        localName == "pubDate" || qName == "pubDate"              -> b.pubDate = parseDate(text)
                        localName == "published" || qName == "published"          -> { if (b.pubDate == 0L) b.pubDate = parseDate(text) }
                        localName == "updated" || qName == "updated"              -> { if (b.pubDate == 0L) b.pubDate = parseDate(text) }
                        localName == "duration" && uri == ITUNES_NS               -> b.duration = parseDuration(text)
                        qName == "itunes:duration"                                -> b.duration = parseDuration(text)
                        (localName == "author" && uri == ITUNES_NS) || qName == "itunes:author" -> b.author = text
                        localName == "author" && b.author.isEmpty()               -> b.author = text
                        (localName == "summary" && uri == ITUNES_NS) || qName == "itunes:summary" ->
                            { if (b.description.isEmpty()) b.description = text }
                        (localName == "encoded" && uri == CONTENT_NS) || qName == "content:encoded" ->
                            b.description = text
                        (localName == "description" || qName == "description") && b.description.isEmpty() ->
                            b.description = text
                        localName == "content" && uri.contains("atom") && b.description.isEmpty() ->
                            b.description = text
                    }
                }

                else -> when {
                    isMediaTitle                                                             -> Unit
                    (localName == "title" || qName == "title") && feedTitle.isEmpty()       -> feedTitle = text
                    (localName == "description" || qName == "description") && feedDesc.isEmpty() -> feedDesc = text
                    qName == "itunes:summary" && feedDesc.isEmpty()                          -> feedDesc = text
                    (localName == "link" || qName == "link") && feedWebsite.isEmpty() && text.startsWith("http") ->
                        feedWebsite = text
                    localName == "new-feed-url" || qName == "itunes:new-feed-url"            -> newFeedUrl = text
                    localName == "language" || qName == "language"                           -> feedLanguage = text
                    qName == "itunes:author" || (localName == "author" && uri == ITUNES_NS)  -> feedAuthor = text
                    (localName == "author" || qName == "managingEditor") && feedAuthor.isEmpty() -> feedAuthor = text
                    (localName == "url" || qName == "url") && inChannelImage && feedImageUrl == null ->
                        feedImageUrl = text
                }
            }
            chars.clear()
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            chars.append(ch, start, length)
        }

        fun build() = ParsedFeed(
            title = feedTitle, description = feedDesc, imageUrl = feedImageUrl,
            author = feedAuthor, website = feedWebsite, language = feedLanguage, newFeedUrl = newFeedUrl,
            episodes = episodes
        )
    }

    // ── OPML SAX handler ─────────────────────────────────────────────────────

    private class OpmlHandler : DefaultHandler() {
        private val WHITESPACE = Regex("\\s+")
        val results = mutableListOf<Triple<String, String, String?>>()

        /**
         * Stack of outline "labels". Folder outlines push their text; feed outlines push a null
         * sentinel. Both are popped in endElement so the stack stays balanced with the XML depth.
         *
         * Why a stack and not a single var: SAX fires endElement for BOTH self-closing feed tags
         * (<outline type="rss" .../>) AND real folder-close tags (</outline>). A single var gets
         * wiped after the first feed in every category, sending all remaining feeds to Uncategorized.
         */
        private val stack = ArrayDeque<String?>()

        /** The active category name is the last non-null entry in the stack. */
        private val currentCategory: String?
            get() = stack.lastOrNull { it != null }

        override fun startElement(uri: String, localName: String, qName: String, attrs: Attributes) {
            if (qName != "outline" && localName != "outline") return
            val xmlUrl = attrs.getValue("xmlUrl")
            val text   = attrs.getValue("text") ?: attrs.getValue("title") ?: ""
            // A podcast without an address counts too, so that the import can say so
            if (xmlUrl != null || attrs.getValue("type").equals("rss", ignoreCase = true)) {
                results.add(Triple(xmlUrl.orEmpty(), text, currentCategory))
                stack.addLast(null)                    // sentinel: balanced pop on endElement
            } else {
                // Folder outline: the name drives the category. The original BeyondPod writes a tab in some names, and
                // exports podcasts without a category in a folder of their own.
                val name = text.replace(WHITESPACE, " ").trim()
                stack.addLast(name.takeUnless { it.isEmpty() || it.equals("Uncategorized", ignoreCase = true) })
            }
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            if ((qName == "outline" || localName == "outline") && stack.isNotEmpty()) {
                stack.removeLast()
            }
        }
    }

    // ── Episode builder ───────────────────────────────────────────────────────

    private class EpisodeBuilder {
        var title = ""; var description = ""; var guid = ""; var url = ""
        var mimeType = "audio/mpeg"; var fileSizeBytes = 0L; var pubDate = 0L
        var duration = 0L; var imageUrl: String? = null; var author = ""
        var chapterUrl: String? = null; var transcriptUrl: String? = null
        var link = ""

        fun build() = ParsedEpisode(
            title = title, description = description, guid = guid, url = url,
            mimeType = mimeType, fileSizeBytes = fileSizeBytes, pubDate = pubDate,
            duration = duration, imageUrl = imageUrl, author = author,
            chapterUrl = chapterUrl, transcriptUrl = transcriptUrl, link = link
        )
    }
}
