package mobi.beyondpod.revival.service

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import mobi.beyondpod.revival.BeyondPodApp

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
        AppLog.e(tag, "$what failed", e)
    }
}

/**
 * False while Android backs up or restores the app's data. Android then runs the app with a plain [Application] instead of
 * [BeyondPodApp], and a broadcast can still arrive. A receiver that asks Hilt for something then crashes, and Android
 * gives up on the restore. So no receiver may be an `@AndroidEntryPoint`, and each must check this first.
 */
val Context.canUseHilt: Boolean get() = applicationContext is BeyondPodApp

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
