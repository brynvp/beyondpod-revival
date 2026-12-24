package com.wittrplayer.app.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioBooksTest {

    private val root = FolderNode("root", "Hitchhiker's")

    /** Files by path, as FolderReader finds them. */
    private fun found(vararg paths: String): List<FoundFile> {
        val folders = mutableMapOf("" to root)
        fun folder(path: String): FolderNode = folders.getOrPut(path) { FolderNode("root/$path", path.substringAfterLast('/'), folder(path.substringBeforeLast('/', ""))) }
        return paths.map { FoundFile(FolderFile("root/$it", it.substringAfterLast('/'), "audio/mpeg", 1, 1), folder(it.substringBeforeLast('/', ""))) }
    }

    private fun separate(vararg paths: String) = AudioBooks.separate(found(*paths)).map { book -> book.title to book.files.map { it.path } }

    @Test
    fun `each folder with audio is a book, also the top one and at every level`() {
        assertEquals(
            listOf("Hitchhiker's" to listOf("intro.mp3"), "Book 2" to listOf("1.mp3"), "Book 10" to listOf("1.mp3", "2.mp3"), "Extras" to listOf("a.mp3")),
            separate("Book 10/1.mp3", "Book 10/2.mp3", "Book 10/More/Extras/a.mp3", "intro.mp3", "Book 2/1.mp3")
        )
    }

    @Test
    fun `parts belong to the book above`() {
        assertEquals(
            listOf("Dune" to listOf("CD1/1.mp3", "CD 2/1.mp3", "end.mp3"), "Emma" to listOf("Part 1/Disc 1/1.mp3")),
            separate("Dune/CD1/1.mp3", "Dune/CD 2/1.mp3", "Dune/end.mp3", "Emma/Part 1/Disc 1/1.mp3")
        )
        assertEquals(listOf("Hitchhiker's" to listOf("CD1/1.mp3", "Disc 2/1.mp3")), separate("CD1/1.mp3", "Disc 2/1.mp3"))
    }

    @Test
    fun `which folders are parts`() {
        listOf("CD1", "cd 2", "CD-03", "Disc 1", "DISK_2", "Disc 1 of 3", "CD1 - The Shire", "Part 2", "part 1 of 2").forEach { assertTrue(it, AudioBooks.isPart(it)) }
        listOf("Book 1", "CD", "Disco 1", "Part 1 - The Fellowship", "Partners 2", "My CD1", "2001", "Discworld 5").forEach { assertFalse(it, AudioBooks.isPart(it)) }
    }

    @Test
    fun `a picked part is a book itself, and equal names say where they are`() {
        val disc = FolderNode("x", "CD1")
        assertEquals("CD1", AudioBooks.separate(listOf(FoundFile(FolderFile("x/1", "1.mp3", "audio/mpeg", 1, 1), disc))).single().title)
        assertEquals(listOf("mp3 (A)", "mp3 (B)"), separate("A/mp3/1.mp3", "B/mp3/1.mp3").map { it.first })
    }

    @Test
    fun `as one keeps the folders`() {
        val files = found("1.mp3", "A/CD1/2.mp3")
        assertEquals(listOf("1.mp3", "A/CD1/2.mp3"), AudioBooks.asOne(root, files).files.map { it.path })
    }

    @Test
    fun `only folders that are no part need the question`() {
        assertFalse(FolderPlan(root, found("1.mp3", "CD1/1.mp3"), null).needsChoice)
        val plan = FolderPlan(root, found("A/1.mp3", "A/CD1/1.mp3", "A/CD2/1.mp3", "1.mp3"), null)
        assertTrue(plan.needsChoice)
        assertEquals(4, plan.folderCount)
        assertEquals(2, plan.books.size)
        assertTrue("separate books can still go in a folder", FolderPlan(root, plan.files, FolderChoice.SEPARATE_BOOKS).needsChoice)
        for (choice in listOf(FolderChoice.EVERYTHING_AS_ONE, FolderChoice.AS_FOLDER)) assertFalse(FolderPlan(root, plan.files, choice).needsChoice)
    }

    @Test
    fun `a file has one key, whichever folder leads to it`() {
        val picked = "content://docs/tree/primary%3ABooks/document/primary%3ABooks%2FDune%2F1.mp3"
        val below = "content://docs/tree/primary%3ABooks%2FDune/document/primary%3ABooks%2FDune%2F1.mp3"
        assertEquals(FolderReader.documentKey(picked), FolderReader.documentKey(below))
        assertEquals(FolderReader.documentKey("content://docs/tree/primary%3ABooks"), FolderReader.documentKey("content://docs/tree/x/document/primary%3ABooks"))
        assertEquals("content://docs/tree/primary%3ABooks", FolderReader.treeOf(picked))
    }
}
