package com.wittrplayer.app.widget

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.net.HttpURLConnection
import java.net.URL
import com.wittrplayer.app.data.network.USER_AGENT
import com.wittrplayer.app.service.AppLog

/**
 * Loads artwork for the widgets at a size that is safe to send to them.
 *
 * Android rejects a widget update whose bitmaps use more than about 1.5 screens of memory, and the exception used to
 * end the app. Podcast artwork is up to 3000 x 3000 pixels (36 MB), and the widgets show it at 40 to 48 dp.
 */
object WidgetArtwork {

    /** Longest side in pixels: 48 dp is 192 px on the densest screens. A square uses 256 KB. */
    const val MAX_SIZE_PX = 256

    /** Real artwork is far smaller. Stops an endless or mistaken response from filling the memory. */
    private const val MAX_DOWNLOAD_BYTES = 20 * 1024 * 1024

    /** The pictures that were shown last, shrunk, by address. Null for one that could not be loaded. */
    private val cache = object : LinkedHashMap<String, Bitmap?>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap?>?) = size > CACHED
    }
    private val failedAt = mutableMapOf<String, Long>()

    /** What [load] found for [url] before, without fetching anything. */
    @Synchronized fun cached(url: String): Bitmap? = cache[url]

    /**
     * Fetches and shrinks the image, once: a widget is updated at every play and pause. Returns null when that fails, so the
     * caller shows the app icon. A picture that failed is tried again after a few minutes.
     */
    fun load(url: String, timeoutMs: Int): Bitmap? {
        synchronized(this) {
            cache[url]?.let { return it }
            if (System.currentTimeMillis() - (failedAt[url] ?: 0L) < RETRY_AFTER_MS) return null
        }
        val picture = try {
            fetch(url, timeoutMs)?.let(::decode)
        } catch (e: Exception) {
            AppLog.w("WP.Widget", "No widget artwork", e)
            null
        }
        synchronized(this) {
            if (picture != null) cache[url] = picture else failedAt[url] = System.currentTimeMillis()
            if (failedAt.size > 4 * CACHED) failedAt.clear()
        }
        return picture
    }

    /** The bytes of the picture at [url]: on the web, or a cover that the app made for a folder. Null for anything else. */
    private fun fetch(url: String, timeoutMs: Int): ByteArray? {
        if (url.startsWith("file:")) return java.io.File(java.net.URI(url)).takeIf { it.length() in 1..MAX_DOWNLOAD_BYTES }?.readBytes()
        var address = url
        repeat(MAX_REDIRECTS) {
            if (!address.startsWith("http://", ignoreCase = true) && !address.startsWith("https://", ignoreCase = true)) return null
            val connection = URL(address).openConnection() as HttpURLConnection
            connection.connectTimeout = timeoutMs
            connection.readTimeout = timeoutMs
            connection.setRequestProperty("User-Agent", USER_AGENT)
            // Followed here: Android itself follows no redirect from http to https, which is the most common one
            connection.instanceFollowRedirects = false
            try {
                if (connection.responseCode in 300..399) {
                    address = URL(URL(address), connection.getHeaderField("Location") ?: return null).toString()
                    return@repeat
                }
                if (connection.responseCode != 200) return null
                return connection.inputStream.use { input ->
                    val buffer = java.io.ByteArrayOutputStream()
                    val chunk = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(chunk)
                        if (read < 0) break
                        buffer.write(chunk, 0, read)
                        if (buffer.size() > MAX_DOWNLOAD_BYTES) error("Artwork is over $MAX_DOWNLOAD_BYTES bytes")
                    }
                    buffer.toByteArray()
                }
            } finally {
                connection.disconnect()
            }
        }
        return null
    }

    private const val CACHED = 24
    private const val RETRY_AFTER_MS = 10 * 60_000L
    private const val MAX_REDIRECTS = 5

    /** Decodes [bytes] to at most [MAX_SIZE_PX] on the longest side, without ever decoding the full size. */
    fun decode(bytes: ByteArray): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null   // not an image

        options.inJustDecodeBounds = false
        options.inSampleSize = sampleSize(options.outWidth, options.outHeight)
        val sampled = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null

        val longest = maxOf(sampled.width, sampled.height)
        if (longest <= MAX_SIZE_PX) return sampled
        return Bitmap.createScaledBitmap(
            sampled,
            (sampled.width * MAX_SIZE_PX / longest).coerceAtLeast(1),
            (sampled.height * MAX_SIZE_PX / longest).coerceAtLeast(1),
            true
        )
    }

    /** The largest power of two that keeps the longest side at [MAX_SIZE_PX] or more. */
    fun sampleSize(width: Int, height: Int): Int {
        var size = 1
        while (maxOf(width, height) / (size * 2) >= MAX_SIZE_PX) size *= 2
        return size
    }
}
