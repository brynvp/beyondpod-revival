package com.wittrplayer.app.data.network

import com.wittrplayer.app.data.parser.FeedParser
import com.wittrplayer.app.data.parser.ParsedFeed
import com.wittrplayer.app.data.parser.XmlBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import java.io.IOException
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit

/** The server answered a feed request with an error status. */
class FeedHttpException(val code: Int) : IOException("The server answered with error $code")

/** There was no answer, or it broke off. See [LastHost] for the parameters. */
class FeedUnreachableException(val host: String?, val lookup: Lookup, override val cause: IOException) : IOException(cause.message, cause)

/** The address leads to something else than a feed. */
class NotAFeedException(val isWebPage: Boolean, cause: Throwable? = null) :
    Exception(if (isWebPage) "This address leads to a web page, not to a podcast feed." else "This address does not give a podcast feed.", cause)

/** Another podcast answers at the address that a podcast was redirected to for good. Nothing of it is stored. */
class FeedMovedElsewhereException : Exception("This address now leads to another podcast.")

/**
 * What a server said about the version of a feed that it sent (`ETag`, `Last-Modified`). Sent back with the next request, it
 * lets the server answer "nothing has changed" in place of the whole feed.
 */
data class FeedMark(val etag: String?, val lastModified: String?) {
    val isEmpty: Boolean get() = etag == null && lastModified == null

    companion object {
        /** Only what can be sent back as it is. */
        fun of(etag: String?, lastModified: String?): FeedMark? =
            FeedMark(etag?.takeIf(::isSendable), lastModified?.takeIf(::isSendable)).takeUnless { it.isEmpty }

        private fun isSendable(value: String) = value.isNotBlank() && value.length <= 500 && value.all { it in ' '..'~' }
    }
}

/**
 * A feed as it was fetched.
 *
 * @param address where the feed lives now: the address that was asked for, or the one it has moved to for good
 * @param foundAt where the answer came from, after every redirect
 * @param mark what the server said about this version, for the next request
 * @param isRedirected the server itself sent the app to [address] for good, so nothing but the answer says that it is the same podcast
 */
data class FetchedFeed(
    val parsed: ParsedFeed, val address: String, val foundAt: String, val mark: FeedMark? = null, val isRedirected: Boolean = false
)

/** Fetches feeds, tries again when a server fails to answer, and finds out where a feed has moved to. */
class FeedFetcher(private val client: OkHttpClient, private val parser: FeedParser) {

    /** How long each attempt waits for the server to say something. Shorter in tests. */
    internal var patienceMs = listOf(10_000L, 10_000L, 30_000L)

    /**
     * Fetches the feed at [url]. A feed that names a new address (`itunes:new-feed-url`) is followed there, when that is
     * the same podcast. A private feed is not: what is public lacks the episodes that the user pays for.
     */
    suspend fun fetch(url: String): FetchedFeed = checkNotNull(fetchIfChanged(url, known = null))

    /**
     * As [fetch], but with [known], the mark of the version that the app has, the server may answer that nothing has changed.
     * Then this returns null and almost no data was used.
     */
    suspend fun fetchIfChanged(url: String, known: FeedMark?): FetchedFeed? {
        var feed = load(url, known) ?: return null
        feed = feed.copy(isRedirected = FeedUrl.key(feed.address) != FeedUrl.key(url))
        val isPrivate = PrivateFeed.isPrivate(url)
        if (isPrivate && !PrivateFeed.isPrivate(feed.address)) feed = feed.copy(address = url)
        val seen = mutableSetOf(url, feed.address, feed.foundAt).mapTo(mutableSetOf(), FeedUrl::key)
        repeat(MAX_MOVES) {
            val next = feed.parsed.newFeedUrl.trim().takeIf(NetworkPolicy::isHttpUrl) ?: return feed
            if (isPrivate) return feed
            // The feed confirms where it was found, also when a redirect on the way there was only temporary
            if (FeedUrl.key(next) == FeedUrl.key(feed.foundAt)) return feed.copy(address = confirmed(feed.foundAt, next))
            if (!seen.add(FeedUrl.key(next))) return feed
            val moved = try {
                load(next, known = null)
            } catch (_: IOException) {
                return feed
            } catch (_: NotAFeedException) {
                return feed
            } ?: return feed
            if (!isSamePodcast(feed.parsed, moved.parsed)) return feed
            feed = moved.copy(isRedirected = feed.isRedirected)
        }
        return feed
    }

    /** One episode or the title in common is enough. A feed that is empty may only be there to give the new address. */
    private fun isSamePodcast(old: ParsedFeed, new: ParsedFeed): Boolean =
        isSamePodcast(old.title, old.episodes.flatMapTo(mutableSetOf()) { listOf(it.guid, it.url) }, new)

    /**
     * When many feeds are fetched at once, some servers take a request and never answer it, while the same request works
     * a moment later. So the first attempts are short.
     */
    private suspend fun load(url: String, known: FeedMark?): FetchedFeed? {
        patienceMs.forEachIndexed { attempt, patience ->
            try {
                return loadOnce(url, patience, known)
            } catch (e: IOException) {
                // A server that says "too many requests" is not asked again at once
                if (attempt == patienceMs.lastIndex || !isTemporary(e) || (e as? FeedHttpException)?.code == 429) throw e
            }
            delay(PAUSE_MS shl attempt)
        }
        error("unreachable")
    }

    private suspend fun loadOnce(url: String, patienceMs: Long, known: FeedMark?): FetchedFeed? = coroutineScope {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).apply {
            known?.etag?.let { header("If-None-Match", it) }
            known?.lastModified?.let { header("If-Modified-Since", it) }
        }.build()
        val host = LastHost()
        val call = client.newBuilder().readTimeout(patienceMs, TimeUnit.MILLISECONDS).callTimeout(CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .eventListener(host).build().newCall(request)
        // A blocked read does not notice that nobody waits for it any more
        val watcher = launch { try { awaitCancellation() } finally { call.cancel() } }
        try {
            withContext(Dispatchers.IO) { read(call, url, host, mayBeUnchanged = known != null) }
        } catch (e: IOException) {
            ensureActive()   // stopped by the watcher: that is no trouble with the server
            throw e
        } finally {
            watcher.cancel()
        }
    }

    /** @return null when the server says that the feed is the one the app has (304) */
    private fun read(call: Call, url: String, host: LastHost, mayBeUnchanged: Boolean): FetchedFeed? {
        val document = Buffer()
        val (start, declared, address, foundAt, mark) = try {
            call.execute().use { response ->
                if (response.code == 304 && mayBeUnchanged) return null
                if (!response.isSuccessful) throw FeedHttpException(response.code)
                val source = response.body.source()
                source.request(XmlBytes.START.toLong())
                val start = source.peek().readByteArray(minOf(source.buffer.size, XmlBytes.START.toLong()))
                // Before the rest is read: the address of an episode gives hundreds of megabytes
                if (startsAsWebPage(start)) throw NotAFeedException(isWebPage = true)
                if (start.isNotEmpty() && !XmlBytes.startsAsXml(start)) throw NotAFeedException(isWebPage = false)
                // Read everything before parsing: a slow reader holds up other feeds from the same server
                while (source.read(document, 1L shl 16) != -1L) if (document.size > MAX_BYTES) throw NotAFeedException(isWebPage = false)
                Answer(
                    start, response.body.contentType()?.charset(), permanentAddress(url, response), response.request.url.toString(),
                    FeedMark.of(response.header("ETag"), response.header("Last-Modified"))
                )
            }
        } catch (e: FeedHttpException) {
            throw e
        } catch (e: IOException) {
            throw FeedUnreachableException(host.name, host.lookup, e)
        }
        val parsed = try {
            parser.parse(XmlBytes.reader(document.inputStream(), start, declared))
        } catch (e: org.xml.sax.SAXException) {
            throw NotAFeedException(isWebPage = false, e)
        }
        // Any other XML document parses without an error and gives nothing
        if (parsed.title.isBlank() && parsed.episodes.isEmpty()) throw NotAFeedException(isWebPage = false)
        return FetchedFeed(parsed, address, foundAt, mark)
    }

    private data class Answer(val start: ByteArray, val declared: Charset?, val address: String, val foundAt: String, val mark: FeedMark?)

    /** Follows the chain up to the first redirect that is only temporary: the server may send the app elsewhere next time. */
    private fun permanentAddress(url: String, last: Response): String {
        val chain = generateSequence(last) { it.priorResponse }.toList().asReversed()
        val moves = chain.dropLast(1).takeWhile { it.code == 301 || it.code == 308 }.size
        return if (moves == 0) url else chain[moves].request.url.toString()
    }

    companion object {
        /**
         * The address to keep when a feed names [itself] as the one that was [foundAt]. The two can differ in what
         * [FeedUrl.key] ignores. Never from https back to http: many feeds still name their old http address.
         */
        fun confirmed(foundAt: String, itself: String): String {
            val isLessSafe = foundAt.startsWith("https://", ignoreCase = true) && !itself.startsWith("https://", ignoreCase = true)
            return if (isLessSafe) foundAt else itself
        }

        /**
         * Whether [new] is the podcast with the title [oldTitle] and the episodes with [oldIds], their GUIDs and addresses.
         * One episode or the title in common is enough. An old feed without episodes may only have been there to give the new
         * address. A new one without episodes proves nothing.
         */
        fun isSamePodcast(oldTitle: String, oldIds: Set<String>, new: ParsedFeed): Boolean {
            if (new.episodes.isEmpty()) return false
            if (oldIds.isEmpty() || oldTitle.trim().equals(new.title.trim(), ignoreCase = true)) return true
            return new.episodes.any { it.guid in oldIds || it.url in oldIds }
        }

        private const val PAUSE_MS = 500L
        private const val MAX_MOVES = 3

        /** Feeds with thousands of episodes and long show notes reach 20 MB. Whatever is larger is no feed. */
        private const val MAX_BYTES = 64L * 1024 * 1024

        /** For the whole answer. The time per read alone lets a server send a byte now and then for ever. */
        private const val CALL_TIMEOUT_MS = 5 * 60_000L

        /**
         * True for trouble that can pass: with the network, an overloaded server (5xx, 429), a timeout and a redirect that
         * leads nowhere. A missing or forbidden feed stays the same within an hour.
         */
        fun isTemporary(error: Throwable?): Boolean = when (error) {
            is FeedHttpException -> error.code >= 500 || error.code == 408 || error.code == 429 || error.code in 300..399
            else                 -> error is IOException
        }
    }
}
