package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.backup.BackupArchive
import com.wittrplayer.app.data.backup.BackupFile
import java.io.IOException
import java.io.InputStream
import java.nio.charset.Charset

/** The text of a podcast list that the user picked, or a reason that says what the file is instead. */
object OpmlSource {

    /** The message is for the user. */
    class WrongFileException(message: String) : IOException(message)

    const val OTHER_APP = "This is a backup from another app. Export an OPML file from that app and import that instead."
    const val OWN_BACKUP = "This is a full backup of ${BackupFile.APP_NAME}. You can restore it in Settings, under Backup & Restore."
    const val NOT_A_LIST = "This is not a podcast list (OPML)."

    /** Far more than any podcast list, and small enough to hold in memory. */
    private const val MAX_BYTES = 20 * 1024 * 1024
    private const val START = 512

    /** How the backups of podcast apps start: a ZIP file, a database (AntennaPod), a packed file. */
    private val BACKUPS = listOf(byteArrayOf(0x50, 0x4B, 0x03, 0x04), "SQLite format 3".toByteArray(), byteArrayOf(0x1F, 0x8B.toByte()))
    private val ENCODING = Regex("^\\s*<\\?xml[^>]*encoding\\s*=\\s*[\"']([A-Za-z0-9._-]+)")

    fun read(source: InputStream): String {
        val input = source.buffered(1 shl 16)
        input.mark(START)
        val start = ByteArray(START).let { it.copyOf(readFully(input, it)) }
        input.reset()
        if (BACKUPS.any { start.startsWith(it) }) {
            val isOwn = runCatching { BackupArchive.describe(input) }.getOrNull() != null
            throw WrongFileException(if (isOwn) OWN_BACKUP else OTHER_APP)
        }
        // Some apps write their backup as JSON
        val firstLetter = start.toString(Charsets.UTF_8).trimStart { it.isWhitespace() || it == '\uFEFF' }.firstOrNull()
        if (firstLetter == '{' || firstLetter == '[') throw WrongFileException(OTHER_APP)

        val bytes = ByteArray(MAX_BYTES + 1).let { it.copyOf(readFully(input, it)) }
        if (bytes.size > MAX_BYTES) throw WrongFileException(NOT_A_LIST)
        return bytes.toString(charset(start))
    }

    private fun readFully(input: InputStream, buffer: ByteArray): Int {
        var size = 0
        while (size < buffer.size) {
            val read = input.read(buffer, size, buffer.size - size)
            if (read < 0) break
            size += read
        }
        return size
    }

    private fun charset(start: ByteArray): Charset = when {
        start.startsWith(byteArrayOf(0xFF.toByte(), 0xFE.toByte())) || start.startsWith(byteArrayOf(0xFE.toByte(), 0xFF.toByte())) -> Charsets.UTF_16
        else -> ENCODING.find(start.toString(Charsets.ISO_8859_1).removePrefix("\u00EF\u00BB\u00BF"))
            ?.let { runCatching { Charset.forName(it.groupValues[1]) }.getOrNull() }
            // The declaration was readable byte by byte, so the file is not really UTF-16
            ?.takeUnless { it.name().startsWith("UTF-16") } ?: Charsets.UTF_8
    }

    private fun ByteArray.startsWith(other: ByteArray) = size >= other.size && other.indices.all { this[it] == other[it] }
}
