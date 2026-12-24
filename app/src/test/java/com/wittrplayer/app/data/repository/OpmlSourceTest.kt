package com.wittrplayer.app.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** What the user gets to read when the file is not a podcast list. */
class OpmlSourceTest {

    private fun reason(bytes: ByteArray) = assertThrows(OpmlSource.WrongFileException::class.java) { OpmlSource.read(bytes.inputStream()) }.message

    private fun zip(name: String, content: String) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { it.putNextEntry(ZipEntry(name)); it.write(content.toByteArray()) }
    }.toByteArray()

    @Test
    fun `the full backup of another app is named as such`() {
        val expected = "This is a backup from another app. Export an OPML file from that app and import that instead."
        val packed = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(1) } }.toByteArray()
        listOf(zip("prefs.xml", "x"), "SQLite format 3\u0000...".toByteArray(), packed, "\uFEFF {\"feeds\":[]}".toByteArray(), "[1]".toByteArray())
            .forEach { assertEquals(expected, reason(it)) }
    }

    @Test
    fun `a backup of this app points to the right place`() {
        assertEquals(OpmlSource.OWN_BACKUP, reason(zip("BackupManifest.txt", "BackupFormatVersion=2\nBackupDate=5\n")))
    }

    @Test
    fun `the text comes in the encoding of the file`() {
        val text = "<opml>Café</opml>"
        assertEquals(text, OpmlSource.read(text.byteInputStream()))
        assertEquals(text, OpmlSource.read(text.toByteArray(Charsets.UTF_16).inputStream()))
        val latin = "<?xml version='1.0' encoding='ISO-8859-1'?>$text"
        assertEquals(latin, OpmlSource.read(latin.toByteArray(Charsets.ISO_8859_1).inputStream()))
        val unknown = "<?xml version='1.0' encoding='nonsense'?>$text"
        assertEquals(unknown, OpmlSource.read(unknown.byteInputStream()))
        assertEquals("", OpmlSource.read(ByteArray(0).inputStream()))
    }
}
