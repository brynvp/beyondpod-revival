package mobi.beyondpod.revival.service

import android.content.BroadcastReceiver
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Runs [block] and logs an exception instead of passing it on. For code that the system starts (receivers, services,
 * widgets, app launch), where an uncaught exception ends the app and nobody is there to see an error message.
 */
inline fun logErrors(tag: String, what: String, block: () -> Unit) {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(tag, "$what failed", e)
    }
}

/** Runs [block] in the background while the system keeps the app alive for this broadcast. Errors are logged. */
fun BroadcastReceiver.launchAsync(tag: String, what: String, block: suspend () -> Unit) {
    val pendingResult = goAsync()
    CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
        try {
            logErrors(tag, what) { block() }
        } finally {
            pendingResult.finish()
        }
    }
}
