package mobi.beyondpod.revival.widget

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.net.HttpURLConnection
import java.net.URL
import mobi.beyondpod.revival.service.AppLog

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

    /** Downloads and shrinks the image. Returns null when that fails, so the caller shows the app icon. */
    fun load(url: String, timeoutMs: Int): Bitmap? = try {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = timeoutMs
        connection.readTimeout = timeoutMs
        try {
            val bytes = connection.inputStream.use { input ->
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
            decode(bytes)
        } finally {
            connection.disconnect()
        }
    } catch (e: Exception) {
        AppLog.w("BP.Widget", "No widget artwork", e)
        null
    }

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
