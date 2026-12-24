package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.backup.BackupArchive
import com.wittrplayer.app.data.backup.BackupFile
import com.wittrplayer.app.data.parser.XmlBytes
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/** The text of a podcast list that the user picked, or a reason that says what the file is instead. */
object OpmlSource {

    /** The message is for the user. */
    class WrongFileException(message: String) : IOException(message)

    const val OTHER_APP = "This is a backup from another app. Export an OPML file from that app and import that instead."
    const val OWN_BACKUP = "This is a full backup of ${BackupFile.APP_NAME}. You can restore it in Settings, under Backup & Restore."
    const val NOT_A_LIST = "This is not a podcast list (OPML)."

    /** Far more than any podcast list, and small enough to hold in memory. */
    private const val MAX_BYTES = 20 * 1024 * 1024
    private const val START = XmlBytes.START

    /** How the backups of podcast apps start: a ZIP file, a database (AntennaPod), a packed file. */
    private val BACKUPS = listOf(byteArrayOf(0x50, 0x4B, 0x03, 0x04), "SQLite format 3".toByteArray(), byteArrayOf(0x1F, 0x8B.toByte()))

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

        val bytes = ByteArrayOutputStream()
        val block = ByteArray(1 shl 16)
        while (true) {
            val read = input.read(block)
            if (read < 0) break
            bytes.write(block, 0, read)
            if (bytes.size() > MAX_BYTES) throw WrongFileException(NOT_A_LIST)
        }
        return bytes.toString(XmlBytes.charset(start).name())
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

    private fun ByteArray.startsWith(other: ByteArray) = size >= other.size && other.indices.all { this[it] == other[it] }
}
