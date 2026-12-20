package mobi.beyondpod.revival.data.network

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Where a request ended up after all redirects, and the HTTP status there.
 *
 * @param isWebPage the answer is a web page. For a GET that is what it contains; for a HEAD only what the server claims.
 */
data class FinalUrl(val url: String, val status: Int, val isWebPage: Boolean)

/** Runs the call, discards the body and returns the final URL. Cancelling the coroutine cancels the request. */
suspend fun Call.awaitFinalUrl(): FinalUrl = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

        override fun onResponse(call: Call, response: Response) {
            val result = try {
                response.use {
                    val isWebPage = if (it.request.method == "HEAD") it.header("Content-Type").orEmpty().contains("text/html", ignoreCase = true)
                                    else startsAsWebPage(it.peekBody(SNIFF_BYTES).bytes())
                    FinalUrl(it.request.url.toString(), it.code, isWebPage)
                }
            } catch (e: IOException) {
                continuation.resumeWithException(e)
                return
            }
            continuation.resume(result)
        }
    })
}

/** How much of the file a GET has to ask for, see [FinalUrl.isWebPage]. */
const val SNIFF_BYTES = 512L

/** No audio or video file starts like this. The content type is no proof: some servers send audio as text/html. */
fun startsAsWebPage(start: ByteArray): Boolean {
    val text = start.toString(Charsets.ISO_8859_1).removePrefix("\u00EF\u00BB\u00BF").trimStart().lowercase()
    return text.startsWith("<!doctype html") || text.startsWith("<html")
}
