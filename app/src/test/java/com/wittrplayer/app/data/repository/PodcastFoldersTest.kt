package com.wittrplayer.app.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class PodcastFoldersTest {

    @get:Rule val temp = TemporaryFolder()

    private val dayAgo = System.currentTimeMillis() - 86_400_000L

    private fun folder(name: String, old: Boolean = true): File = temp.newFolder(name).also {
        File(it, "episode.mp3").writeText("audio")
        if (old) it.setLastModified(dayAgo - 1_000_000L)
    }

    private fun scrub(vararg known: Long, downloads: List<File> = emptyList()) =
        PodcastFolders.deleteOrphans(temp.root, known.toSet(), downloads, dayAgo).map { it.name }

    @Test
    fun `a folder with a download of another feed stays`() {
        val inUse = folder("2")
        folder("3")
        assertEquals(listOf("3"), scrub(1, downloads = listOf(File(inUse, "episode.mp3"))))
    }

    @Test
    fun `only old folders without a feed are deleted`() {
        folder("1"); folder("2"); folder("3", old = false)
        assertEquals(listOf("2"), scrub(1))
        assertEquals(setOf("1", "3"), temp.root.list()!!.toSet())
    }

    @Test
    fun `files kept on purpose survive every later cleanup`() {
        val kept = folder("2")
        PodcastFolders.keep(listOf(File(kept, "episode.mp3")))
        PodcastFolders.keep(listOf(File(kept, "episode.mp3")))
        kept.setLastModified(dayAgo - 1_000_000L)   // the marker itself made the folder look new
        assertEquals(emptyList<String>(), scrub())
        assertTrue(File(kept, "episode.mp3").exists())
    }

    @Test
    fun `nothing is marked for files that do not exist`() {
        val folder = folder("2")
        PodcastFolders.keep(listOf(File(folder, "gone.mp3"), File(temp.root, "99/gone.mp3")))
        folder.setLastModified(dayAgo - 1_000_000L)
        assertEquals(listOf("2"), scrub())
    }

    @Test
    fun `a marker that cannot be written is an error`() {
        val file = object : File(temp.root, "2/episode.mp3") {
            override fun exists() = true   // its folder does not exist, so writing into it fails
        }
        assertThrows(IOException::class.java) { PodcastFolders.keep(listOf(file)) }
    }

    @Test
    fun `folders the app did not create and stray files are left alone`() {
        folder("my backup"); temp.newFile("notes.txt")
        assertEquals(emptyList<String>(), scrub())
    }

    private fun file(folder: String, name: String, old: Boolean = true): File =
        File(File(temp.root, folder).apply { mkdirs() }, name).apply {
            writeText("audio")
            if (old) setLastModified(dayAgo - 1_000_000L)
        }

    private fun sweep(
        downloads: List<File> = emptyList(), busy: Set<Long> = emptySet(), protectedTitles: List<String> = emptyList(),
        folderFeeds: Set<Long> = emptySet()
    ) = PodcastFolders.deleteOrphanFiles(
        PodcastFolders.findOldFiles(temp.root, dayAgo), FilesInUse(downloads, busy, protectedTitles, folderFeeds)
    ).map { it.name }.toSet()

    @Test
    fun `only old files that no episode refers to are deleted`() {
        val inUse = file("1", PodcastFolders.fileName("In use", 10, "mp3"))
        file("1", PodcastFolders.fileName("Merged: away?", 11, "mp3"))
        file("1", "Failed_12-1.m4a")   // DownloadManager found a file with the first name
        file("1", PodcastFolders.fileName("New", 13, "mp3"), old = false)
        file("1", PodcastFolders.fileName("Downloading", 14, "mp3"))
        assertEquals(setOf("Merged_ away__11.mp3", "Failed_12-1.m4a"), sweep(listOf(inUse), busy = setOf(14)))
        assertEquals(setOf("In use_10.mp3", "New_13.mp3", "Downloading_14.mp3"), File(temp.root, "1").list()!!.toSet())
    }

    @Test
    fun `a download counts under every path it has`() {
        file("1", "Episode_10.mp3")
        assertEquals(emptySet<String>(), sweep(listOf(File("/sdcard/another/way/1/Episode_10.mp3"))))
        assertEquals(setOf("Episode_10.mp3"), sweep(listOf(File("/sdcard/another/way/2/Episode_10.mp3"))))
    }

    @Test
    fun `nothing protected is touched, nor the leftover copy of a merged protected episode`() {
        file("1", PodcastFolders.fileName("Dear: one", 10, "mp3"))
        file("1", PodcastFolders.fileName("Dear: one", 11, "mp3"))
        assertEquals(emptySet<String>(), sweep(busy = setOf(10), protectedTitles = listOf("Dear: one")))
    }

    @Test
    fun `folder feeds, kept files and files with other names stay`() {
        file("1", "Own_10.mp3")
        val kept = file("2", "Kept_20.mp3")
        PodcastFolders.keep(listOf(kept))
        file("3", "notes.txt"); file("3", "song.mp3")
        file("my backup", "Song_1.mp3")
        assertEquals(emptySet<String>(), sweep(folderFeeds = setOf(1)))
    }

    @Test
    fun `the extension comes from the name of the file, not from what follows it`() {
        for ((url, expected) in listOf(
            "https://cdn.example/show/ep1.mp3" to "mp3",
            "https://cdn.example/ep.m4a?sig=ab.def" to "m4a",
            "https://cdn.example/ep.M4A#t=1.5" to "m4a",
            "https://cdn.example/audio?v=1.0" to "mp3",
            "https://cdn.example/v1.2/episode" to "mp3",
            "https://cdn.example/ep.mp3?x=1" to "mp3",
            "https://cdn.example/ep.opus" to "opus",
            " https://cdn.example/ep.ogg " to "ogg",
            "https://cdn.example/ep.html5audio" to "mp3"
        )) assertEquals(url, expected, PodcastFolders.extensionOf(url))
        // What earlier versions made of it, to find the files they left
        assertEquals("def", PodcastFolders.earlierExtensionOf("https://cdn.example/ep.m4a?sig=ab.def"))
    }
}
