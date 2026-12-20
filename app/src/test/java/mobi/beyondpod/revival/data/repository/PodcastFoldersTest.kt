package mobi.beyondpod.revival.data.repository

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
}
