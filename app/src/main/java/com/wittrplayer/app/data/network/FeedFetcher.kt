package com.wittrplayer.app.data.network

import com.wittrplayer.app.data.parser.FeedParser
import com.wittrplayer.app.data.parser.ParsedFeed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/** The server answered a feed request with an error status. */
class FeedHttpException(val code: Int) : IOException("The server answered with error $code")

/** There was no answer, or it broke off. See [LastHost] for the parameters. */
class FeedUnreachableException(val host: String?, val isUnknown: Boolean, override val cause: IOException) : IOException(cause.message, cause)

/** The address leads to something else than a feed. */
class NotAFeedException(val isWebPage: Boolean, cause: Throwable? = null) :
    Exception(if (isWebPage) "This address leads to a web page, not to a podcast feed." else "This address does not give a podcast feed.", cause)

/**
 * A feed as it was fetched.
 *
 * @param address where the feed lives now: the address that was asked for, or the one it has moved to for good
 * @param foundAt where the answer came from, after every redirect
 */
data class FetchedFeed(val parsed: ParsedFeed, val address: String, val foundAt: String)

/** Fetches feeds, tries again when a server fails to answer, and finds out where a feed has moved to. */
class FeedFetcher(private val client: OkHttpClient, private val parser: FeedParser) {

    /** How long each attempt waits for the server to say something. Shorter in tests. */
    internal var patienceMs = listOf(10_000L, 10_000L, 30_000L)

    /**
     * Fetches the feed at [url]. A feed that names a new address (`itunes:new-feed-url`) is followed there, when that is
     * the same podcast. A private feed is not: what is public lacks the episodes that the user pays for.
     */
    suspend fun fetch(url: String): FetchedFeed {
        var feed = load(url)
        val isPrivate = PrivateFeed.isPrivate(url)
        if (isPrivate && !PrivateFeed.isPrivate(feed.address)) feed = feed.copy(address = url)
        val seen = mutableSetOf(url, feed.address, feed.foundAt).mapTo(mutableSetOf(), FeedUrl::key)
        repeat(MAX_MOVES) {
            val next = feed.parsed.newFeedUrl.trim().takeIf(NetworkPolicy::isHttpUrl) ?: return feed
            if (isPrivate) return feed
            // The feed confirms where it was found, also when a redirect on the way there was only temporary
            if (FeedUrl.key(next) == FeedUrl.key(feed.foundAt)) return feed.copy(address = next)
            if (!seen.add(FeedUrl.key(next))) return feed
            val moved = try {
                load(next)
            } catch (_: IOException) {
                return feed
            } catch (_: NotAFeedException) {
                return feed
            }
            if (!isSamePodcast(feed.parsed, moved.parsed)) return feed
            feed = moved
        }
        return feed
    }

    /** One episode or the title in common is enough. A feed that is empty may only be there to give the new address. */
    private fun isSamePodcast(old: ParsedFeed, new: ParsedFeed): Boolean {
        if (new.episodes.isEmpty()) return false
        if (old.episodes.isEmpty() || old.title.trim().equals(new.title.trim(), ignoreCase = true)) return true
        val known = old.episodes.flatMapTo(mutableSetOf()) { listOf(it.guid, it.url) }
        return new.episodes.any { it.guid in known || it.url in known }
    }

    /**
     * When many feeds are fetched at once, some servers take a request and never answer it, while the same request works
     * a moment later. So the first attempts are short.
     */
    private suspend fun load(url: String): FetchedFeed {
        patienceMs.forEachIndexed { attempt, patience ->
            try {
                return loadOnce(url, patience)
            } catch (e: IOException) {
                if (attempt == patienceMs.lastIndex || !isTemporary(e)) throw e
            }
            delay(PAUSE_MS shl attempt)
        }
        error("unreachable")
    }

    private suspend fun loadOnce(url: String, patienceMs: Long): FetchedFeed = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        val host = LastHost()
        val (bytes, address, foundAt) = try {
            client.newBuilder().readTimeout(patienceMs, TimeUnit.MILLISECONDS).eventListener(host).build()
                .newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw FeedHttpException(response.code)
                    // Read everything before parsing: a slow reader holds up other feeds from the same server
                    Triple(response.body.bytes(), permanentAddress(url, response), response.request.url.toString())
                }
        } catch (e: FeedHttpException) {
            throw e
        } catch (e: IOException) {
            throw FeedUnreachableException(host.name, host.isUnknown, e)
        }
        if (startsAsWebPage(bytes.copyOf(minOf(bytes.size, SNIFF_BYTES.toInt())))) throw NotAFeedException(isWebPage = true)
        val parsed = try { parser.parse(bytes.inputStream()) } catch (e: org.xml.sax.SAXException) { throw NotAFeedException(isWebPage = false, e) }
        // Any other XML document parses without an error and gives nothing
        if (parsed.title.isBlank() && parsed.episodes.isEmpty()) throw NotAFeedException(isWebPage = false)
        FetchedFeed(parsed, address, foundAt)
    }

    /** Follows the chain up to the first redirect that is only temporary: the server may send the app elsewhere next time. */
    private fun permanentAddress(url: String, last: Response): String {
        val chain = generateSequence(last) { it.priorResponse }.toList().asReversed()
        val moves = chain.dropLast(1).takeWhile { it.code == 301 || it.code == 308 }.size
        return if (moves == 0) url else chain[moves].request.url.toString()
    }

    companion object {
        private const val PAUSE_MS = 500L
        private const val MAX_MOVES = 3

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
