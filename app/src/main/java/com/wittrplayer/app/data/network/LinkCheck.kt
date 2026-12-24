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
 * Follows the link of an episode to its end, after a stream that did not connect. When a server on the way cannot be
 * reached, the reason names that one ([LastHost]). Downloads find this out themselves, see [FileDownloader].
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
     * Episode links often lead through several tracking servers.
     *
     *   1. HEAD transfers nothing, but some of those servers refuse it.
     *   2. Then GET for the first few bytes. An episode that the server refuses, or that turns out to be a web page, is a problem.
     *   3. A server that cannot be reached or does not answer is a problem too, except without any connection.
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
                else -> null   // the player reports it
            }
            CheckedLink(end.url, problem)
        } catch (e: IOException) {
            AppLog.w(TAG, "both HEAD and GET failed", e)
            val problem = FailureReasons.forNoAnswer(e, host.name, host.lookup, hasInternet())
            CheckedLink(url, problem.takeIf { context.currentConnection() != Connection.NONE })
        }
    }
}
