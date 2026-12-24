package com.wittrplayer.app.data.parser

import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.nio.charset.Charset

/**
 * Reads the bytes of an XML document as text. Android's parser knows only a few encodings and refuses a document with
 * white space before its declaration, which many feeds have. So the app decides the encoding itself.
 */
object XmlBytes {

    /** Enough of a document to find its declaration. */
    const val START = 512

    private val ENCODING = Regex("^\\s*<\\?xml[^>]*encoding\\s*=\\s*[\"']([A-Za-z0-9._-]+)")
    private val UTF8_MARK = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

    private fun hasUtf16Mark(start: ByteArray) =
        start.startsWith(byteArrayOf(0xFF.toByte(), 0xFE.toByte())) || start.startsWith(byteArrayOf(0xFE.toByte(), 0xFF.toByte()))

    /**
     * The encoding of a document that begins with [start]: its byte order mark, else its declaration, else [declaredElsewhere]
     * (by the server, for example), else UTF-8.
     */
    fun charset(start: ByteArray, declaredElsewhere: Charset? = null): Charset = when {
        hasUtf16Mark(start) -> Charsets.UTF_16
        else -> ENCODING.find(start.toString(Charsets.ISO_8859_1).removePrefix("\u00EF\u00BB\u00BF"))
            ?.let { runCatching { Charset.forName(it.groupValues[1]) }.getOrNull() }
            // The declaration was readable byte by byte, so the document is not really UTF-16
            ?.takeUnless { it.name().startsWith("UTF-16") }
            ?: declaredElsewhere?.takeUnless { it.name().startsWith("UTF-16") }
            ?: Charsets.UTF_8
    }

    /** How many bytes of [start] come before the document itself: a UTF-8 mark and white space. */
    fun leading(start: ByteArray): Int {
        if (hasUtf16Mark(start)) return 0   // the reader takes the mark
        var at = if (start.startsWith(UTF8_MARK)) UTF8_MARK.size else 0
        while (at < start.size && (start[at] == ' '.code.toByte() || start[at] in 9..13)) at++
        return at
    }

    /** True when [start] can be the beginning of an XML document. */
    fun startsAsXml(start: ByteArray): Boolean = hasUtf16Mark(start) || start.getOrNull(leading(start)) == '<'.code.toByte()

    /**
     * The text of [document], which begins with [start]. [document] must stand at its first byte.
     */
    fun reader(document: InputStream, start: ByteArray, declaredElsewhere: Charset? = null): Reader {
        var toSkip = leading(start).toLong()
        while (toSkip > 0) {
            val skipped = document.skip(toSkip)
            if (skipped <= 0) break
            toSkip -= skipped
        }
        return InputStreamReader(document, charset(start, declaredElsewhere))
    }

    private fun ByteArray.startsWith(other: ByteArray) = size >= other.size && other.indices.all { this[it] == other[it] }
}
