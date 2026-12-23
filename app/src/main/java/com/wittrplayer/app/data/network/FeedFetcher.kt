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

/** The address leads to something else than a feed. */
class NotAFeedException(val isWebPage: Boolean, cause: Throwable? = null) :
    Exception(if (isWebPage) "This address leads to a web page, not to a podcast feed." else "This address does not give a podcast feed.", cause)

/**
 * A feed as it was fetched.
 *
 * @param address where the answer came from, after every redirect
 */
data class FetchedFeed(val parsed: ParsedFeed, val address: String)

/** Fetches feeds and tries again when a server fails to answer. */
class FeedFetcher(private val client: OkHttpClient, private val parser: FeedParser) {

    /** How long each attempt waits for the server to say something. Shorter in tests. */
    internal var patienceMs = listOf(10_000L, 10_000L, 30_000L)

    /**
     * When many feeds are fetched at once, some servers take a request and never answer it, while the same request works
     * a moment later. So the first attempts are short.
     */
    suspend fun fetch(url: String): FetchedFeed {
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
        val (bytes, address) = client.newBuilder().readTimeout(patienceMs, TimeUnit.MILLISECONDS).build()
            .newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw FeedHttpException(response.code)
                // Read everything before parsing: a slow reader holds up other feeds from the same server
                response.body.bytes() to response.request.url.toString()
            }
        if (startsAsWebPage(bytes.copyOf(minOf(bytes.size, SNIFF_BYTES.toInt())))) throw NotAFeedException(isWebPage = true)
        val parsed = try { parser.parse(bytes.inputStream()) } catch (e: org.xml.sax.SAXException) { throw NotAFeedException(isWebPage = false, e) }
        // Any other XML document parses without an error and gives nothing
        if (parsed.title.isBlank() && parsed.episodes.isEmpty()) throw NotAFeedException(isWebPage = false)
        FetchedFeed(parsed, address)
    }

    companion object {
        private const val PAUSE_MS = 500L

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
