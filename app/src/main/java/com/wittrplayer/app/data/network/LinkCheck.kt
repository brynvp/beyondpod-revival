package com.wittrplayer.app.data.network

import android.content.Context
import com.wittrplayer.app.service.AppLog
import com.wittrplayer.app.service.FailureReasons
import dagger.hilt.android.qualifiers.ApplicationContext
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "WP.LinkCheck"

/** @param problem why the episode cannot be fetched from here, or null */
class CheckedLink(val url: String, val problem: String? = null)

/**
 * Follows the link of an episode to its end: before every download, and after a stream that did not connect. When a server
 * on the way cannot be reached, the reason names that one ([LastHost]).
 */
@Singleton
class LinkCheck @Inject constructor(@ApplicationContext private val context: Context, okHttpClient: OkHttpClient) {

    /** How long each of the two requests may take, for the whole chain. Shorter in tests. */
    internal var timeoutMs = 10_000L
    internal var hasInternet: () -> Boolean = { context.hasWorkingInternet() }

    /** Has its own dispatcher: the shared one runs five requests to a server at a time, and slow ones hold up the rest. */
    private val client by lazy {
        okHttpClient.newBuilder().dispatcher(Dispatcher().apply { maxRequestsPerHost = maxRequests }).build()
    }

    /**
     * Follow HTTP redirects via OkHttp and return the final resolved URL.
     *
     * Android's DownloadManager caps at 5 redirects. Many podcast feeds chain through
     * multiple tracking proxies (podtrac, podsights, chartable, etc.) — a single episode
     * URL can easily chain 5+ hops before reaching the actual MP3. Passing the raw RSS
     * URL to DownloadManager causes ERROR_TOO_MANY_REDIRECTS while ExoPlayer (no cap)
     * can stream the same URL without issue.
     *
     * Strategy:
     *   1. Try HEAD — fast, no data transfer. Some tracking proxies block HEAD (403/405).
     *   2. If HEAD returns 4xx/5xx or claims to be a web page, fall back to GET for the first few
     *      bytes — nearly zero data transferred, but tracking proxies that block HEAD allow GET. The
     *      final URL is read from response.request.url after OkHttp has followed all redirects.
     *      An episode that the server refuses, or that turns out to be a web page, is a problem: DownloadManager would
     *      try again for a quarter of an hour, or store the page as if it were the episode.
     *   3. A server that cannot be reached or does not answer is a problem too. Only without any connection does the
     *      original URL go to DownloadManager, which waits until there is one.
     */
    suspend fun follow(url: String): CheckedLink {
        val host = LastHost()
        val client = client.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).eventListener(host).build()
        val request = try {
            Request.Builder().url(url).addHeader("User-Agent", USER_AGENT)
        } catch (e: IllegalArgumentException) {
            AppLog.w(TAG, "not a valid address", e)
            return CheckedLink(url)
        }

        // 1. Try HEAD first
        try {
            val end = client.newCall(request.head().build()).awaitFinalUrl()
            if (end.status in 200..399 && !end.isWebPage) {
                return CheckedLink(end.url)
            }
            AppLog.d(TAG, "HEAD returned ${end.status}, web page=${end.isWebPage}, falling back to GET range")
        } catch (e: IOException) {
            AppLog.d(TAG, "HEAD failed (${e.javaClass.simpleName}), falling back to GET range")
        }

        // 2. Fallback: GET with Range header, which minimises transfer
        //    Most tracking proxies (podtrac, podsights, chartable, etc.) allow GET.
        return try {
            val end = client.newCall(request.get().addHeader("Range", "bytes=0-${SNIFF_BYTES - 1}").build()).awaitFinalUrl()
            val problem = when {
                FailureReasons.isRefusal(end.status) -> FailureReasons.forHttpStatus(end.status)
                end.status in 200..299 && end.isWebPage -> FailureReasons.WEB_PAGE
                else -> null   // DownloadManager may still succeed, and otherwise it reports the status
            }
            CheckedLink(end.url, problem)
        } catch (e: IOException) {
            AppLog.w(TAG, "both HEAD and GET failed", e)
            val problem = FailureReasons.forNoAnswer(e, host.name, host.lookup, hasInternet())
            CheckedLink(url, problem.takeIf { context.currentConnection() != Connection.NONE })
        }
    }
}
