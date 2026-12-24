package com.wittrplayer.app.service

import android.util.Log
import com.wittrplayer.app.BuildConfig

/**
 * The only way this app writes to the log. `AppLogTest` checks that nothing else uses [Log].
 *
 * Addresses of feeds and episodes can hold a private token, in the query but also in the path, and any app with log
 * access can read them. So an address is logged as its host only, also inside an exception. Release builds log
 * warnings and errors only.
 */
object AppLog {

    internal var isDebug = BuildConfig.DEBUG

    fun d(tag: String, message: String) {
        if (isDebug) Log.d(tag, redact(message))
    }

    fun i(tag: String, message: String) {
        if (isDebug) Log.i(tag, redact(message))
    }

    fun w(tag: String, message: String, error: Throwable? = null) {
        if (error == null) Log.w(tag, redact(message)) else Log.w(tag, redact(message), redact(error))
    }

    fun e(tag: String, message: String, error: Throwable? = null) {
        if (error == null) Log.e(tag, redact(message)) else Log.e(tag, redact(message), redact(error))
    }

    /** Media3 logs by itself, including playback errors. */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun redactMedia3() = androidx.media3.common.util.Log.setLogger(object : androidx.media3.common.util.Log.Logger {
        override fun d(tag: String, message: String, throwable: Throwable?) = AppLog.d(tag, message)
        override fun i(tag: String, message: String, throwable: Throwable?) = AppLog.i(tag, message)
        override fun w(tag: String, message: String, throwable: Throwable?) = AppLog.w(tag, message, throwable)
        override fun e(tag: String, message: String, throwable: Throwable?) = AppLog.e(tag, message, throwable)
    })

    /** A quote or a space ends an address. Any other character may be part of it. */
    private val ADDRESS = Regex("""([A-Za-z][A-Za-z0-9+.-]*)://([^\s"<>]*)""")
    private val QUERY = Regex("""\?[^\s"<>]*=[^\s"<>]*""")
    private val CREDENTIALS = Regex("""[^\s"<>/:@]+:[^\s"<>@]+@""")

    /**
     * A place in the storage of the phone, as Android's file apps name it in their errors: "primary:Books/Dune" or
     * "/storage/emulated/0/Books/Dune". Names of folders have spaces, so everything up to the end of the line goes.
     */
    private val STORAGE_PATH = Regex("""(?:/(?:storage|sdcard|mnt)/|\b(?:primary|[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}):)[^\n]*""")

    fun redact(text: String): String = text
        .replace(ADDRESS) { match ->
            val (scheme, rest) = match.destructured
            val host = rest.substringBefore('/').substringBefore('?').substringBefore('#').substringBefore('\\')
            "$scheme://${host.substringAfterLast('@')}/…"
        }
        .replace(QUERY, "?…")
        .replace(CREDENTIALS, "…@")
        .replace(STORAGE_PATH, "(a place in storage)")

    /** A copy of [error] with the same stack trace and causes, without addresses in the messages. */
    fun redact(error: Throwable): Throwable = redact(error, depth = 0)

    private fun redact(error: Throwable, depth: Int): Throwable {
        val cause = error.cause?.takeIf { depth < MAX_CAUSES }?.let { redact(it, depth + 1) }
        return RedactedException(redact(error.toString()), cause).apply { stackTrace = error.stackTrace }
    }

    private const val MAX_CAUSES = 10

    private class RedactedException(val text: String, cause: Throwable?) : Exception(text, cause) {
        override fun toString() = text
    }
}
