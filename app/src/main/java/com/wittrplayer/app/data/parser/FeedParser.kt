package com.wittrplayer.app.data.parser

import com.wittrplayer.app.service.AppLog
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import java.io.Reader
import java.io.StringReader
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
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
                val iso = trimmed.replace(" ", "T")
                // Instant.parse takes an offset such as +02:00 only from Android 12. Without any zone it is UTC.
                return try { Instant.parse(iso).toEpochMilli() } catch (_: DateTimeParseException) {
                    try { OffsetDateTime.parse(iso).toInstant().toEpochMilli() } catch (_: DateTimeParseException) {
                        try { LocalDateTime.parse(iso).toInstant(ZoneOffset.UTC).toEpochMilli() } catch (e: Exception) {
                            AppLog.w(DATE_TAG, "parseDate: ISO8601 FAILED for '$trimmed': ${e.message}")
                            0L
                        }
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

        /** "1:02:03", "62:03" or seconds, in milliseconds. The seconds can have decimals. Zero for anything else. */
        fun parseDuration(raw: String): Long {
            val parts = raw.trim().split(":").map { it.trim() }
            if (parts.size > 3) return 0L
            val seconds = parts.last().toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 && it < MAX_DURATION_S } ?: return 0L
            val whole = parts.dropLast(1).map { it.toLongOrNull()?.takeIf { n -> n in 0 until MAX_DURATION_S } ?: return 0L }
            return whole.fold(0L) { total, part -> total * 60 + part } * 60_000L + (seconds * 1000).toLong()
        }

        private const val MAX_DURATION_S = 1_000_000L

        /** The text of one element, such as the show notes. What is longer is cut off. */
        private const val MAX_ELEMENT_CHARS = 2 * 1024 * 1024

        /** No feed of 64 MB has more text. A small document can grow without end by entities that refer to each other. */
        private const val MAX_TOTAL_CHARS = 256L * 1024 * 1024
    }

    // ── Public API ────────────────────────────────────────────────────────────

    fun parse(inputStream: InputStream): ParsedFeed = parse(InputSource(inputStream))

    /** For text whose encoding is known, see [XmlBytes]. */
    fun parse(reader: Reader): ParsedFeed = parse(InputSource(reader))

    private fun parse(source: InputSource): ParsedFeed {
        val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = true }
        val handler = FeedHandler()
        factory.newSAXParser().parse(source, handler)
        return handler.build()
    }

    // ── RSS/Atom SAX handler ──────────────────────────────────────────────────

    private class FeedHandler : DefaultHandler() {

        private var feedTitle = ""; private var feedDesc = ""; private var feedImageUrl: String? = null
        private var feedAuthor = ""; private var feedWebsite = ""; private var feedLanguage = ""
        private var newFeedUrl = ""
        private var funding: Funding? = null
        private var fundingUrl: String? = null   // of the podcast:funding element that is open

        private val episodes = mutableListOf<ParsedEpisode>()
        private var ep: EpisodeBuilder? = null

        private var inChannel = false; private var inItem = false; private var inAtomEntry = false
        private var inChannelImage = false
        private var inAuthor = false
        private val chars = StringBuilder()
        private var totalChars = 0L

        // Never fetches anything that the feed refers to
        override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader(""))

        override fun startElement(uri: String, localName: String, qName: String, attrs: Attributes) {
            chars.clear()
            when {
                qName == "channel" -> inChannel = true
                qName == "item" -> { ep = EpisodeBuilder(); inItem = true }
                qName == "entry" -> { ep = EpisodeBuilder(); inAtomEntry = true }

                qName == "image" && inChannel && !inItem && !inAtomEntry -> inChannelImage = true
                qName == "author" -> inAuthor = true   // Atom: the name is in an element of its own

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

                // Of the podcast, not of one episode. The words for the link are the text of the element
                (qName == "podcast:funding" || (uri == PODCAST_NS && localName == "funding")) && !inItem && !inAtomEntry ->
                    fundingUrl = attrs.getValue("url")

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
                        b.url = b.url.trim()
                        if (b.guid.isEmpty()) b.guid = b.url
                        // Only what the app can fetch. Never an address on the phone itself, such as file: or content:
                        if (isWebAddress(b.url)) episodes.add(b.build())
                    }
                    ep = null; inItem = false; inAtomEntry = false
                }
                qName == "image" && inChannelImage -> inChannelImage = false
                qName == "channel" -> inChannel = false

                inItem || inAtomEntry -> {
                    val b = ep ?: return
                    when {
                        isMediaTitle                                              -> { if (b.title.isEmpty()) b.title = text }
                        qName == "title"                                          -> b.title = text
                        localName == "title"                                      -> { if (b.title.isEmpty()) b.title = text }   // itunes:title
                        localName == "guid" || qName == "guid"                    -> b.guid = text
                        localName == "link" || qName == "link"                    -> { if (b.link.isEmpty()) b.link = text }
                        localName == "pubDate" || qName == "pubDate"              -> b.pubDate = parseDate(text)
                        localName == "published" || qName == "published"          -> { if (b.pubDate == 0L) b.pubDate = parseDate(text) }
                        localName == "updated" || qName == "updated"              -> { if (b.pubDate == 0L) b.pubDate = parseDate(text) }
                        qName == "dc:date"                                        -> { if (b.pubDate == 0L) b.pubDate = parseDate(text) }
                        localName == "duration" && uri == ITUNES_NS               -> b.duration = parseDuration(text)
                        qName == "itunes:duration"                                -> b.duration = parseDuration(text)
                        (localName == "author" && uri == ITUNES_NS) || qName == "itunes:author" -> b.author = text
                        localName == "author" && b.author.isEmpty()               -> { b.author = text; inAuthor = false }
                        qName == "author"                                         -> inAuthor = false
                        qName == "name" && inAuthor && b.author.isEmpty()         -> b.author = text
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
                    qName == "podcast:funding" || (uri == PODCAST_NS && localName == "funding") -> {
                        if (funding == null) funding = Funding.of(fundingUrl, text)   // the first one that can be shown
                        fundingUrl = null
                    }
                    isMediaTitle                                                             -> Unit
                    (localName == "title" || qName == "title") && feedTitle.isEmpty()       -> feedTitle = text
                    (localName == "description" || qName == "description") && feedDesc.isEmpty() -> feedDesc = text
                    qName == "itunes:summary" && feedDesc.isEmpty()                          -> feedDesc = text
                    (localName == "link" || qName == "link") && feedWebsite.isEmpty() && text.startsWith("http") ->
                        feedWebsite = text
                    localName == "new-feed-url" || qName == "itunes:new-feed-url"            -> newFeedUrl = text
                    localName == "language" || qName == "language"                           -> feedLanguage = text
                    qName == "itunes:author" || (localName == "author" && uri == ITUNES_NS)  -> feedAuthor = text
                    (localName == "author" || qName == "managingEditor") && feedAuthor.isEmpty() -> { feedAuthor = text; inAuthor = false }
                    qName == "author"                                                        -> inAuthor = false
                    qName == "name" && inAuthor && feedAuthor.isEmpty()                      -> feedAuthor = text
                    (localName == "url" || qName == "url") && inChannelImage && feedImageUrl == null ->
                        feedImageUrl = text
                }
            }
            chars.clear()
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            totalChars += length
            if (totalChars > MAX_TOTAL_CHARS) throw SAXException("The feed is too large")
            if (chars.length < MAX_ELEMENT_CHARS) chars.append(ch, start, minOf(length, MAX_ELEMENT_CHARS - chars.length))
        }

        private fun isWebAddress(url: String) = url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)

        fun build() = ParsedFeed(
            title = feedTitle, description = feedDesc, imageUrl = feedImageUrl,
            author = feedAuthor, website = feedWebsite, language = feedLanguage, newFeedUrl = newFeedUrl,
            funding = funding, episodes = episodes
        )
    }

    // ── OPML SAX handler ─────────────────────────────────────────────────────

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
