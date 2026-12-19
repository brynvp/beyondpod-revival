package mobi.beyondpod.revival.data.network

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Where a request ended up after all redirects, and the HTTP status there. */
data class FinalUrl(val url: String, val status: Int)

/** Runs the call, discards the body and returns the final URL. Cancelling the coroutine cancels the request. */
suspend fun Call.awaitFinalUrl(): FinalUrl = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

        override fun onResponse(call: Call, response: Response) {
            val result = response.use { FinalUrl(it.request.url.toString(), it.code) }
            continuation.resume(result)
        }
    })
}
