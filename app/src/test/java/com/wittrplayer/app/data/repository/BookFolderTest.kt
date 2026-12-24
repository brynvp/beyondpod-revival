package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.BookProgress
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.toSummary
import com.wittrplayer.app.ui.components.progressText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BookFolderTest {

    private val entry = FeedEntity(id = 1, url = "root", title = "Books", isVirtualFeed = true, pathInFolder = "")
    private fun book(id: Long, path: String, playedAt: Long? = null) =
        FeedEntity(id = id, url = "u$id", title = path.substringAfterLast('/'), isVirtualFeed = true, inFolder = 1, pathInFolder = path, lastPlayedAt = playedAt)

    private fun progress(id: Long, finished: Int, started: Int = 0) = BookProgress(id, 4, finished, started, 4_000, finished * 1_000L + started * 500L)

    @Test
    fun `a level shows its folders in natural order, and names with a shared start apart`() {
        val books = listOf(book(2, "B 10"), book(3, "B 2"), book(4, "A/x"), book(5, "A/y/z"), book(6, "AB"))
        fun names(path: String) = BookFolder.levelOf(entry, books, emptyMap(), path).rows.map { it.name to it.booksBelow }
        assertEquals(listOf("A" to 2, "AB" to 0, "B 2" to 0, "B 10" to 0), names(""))
        assertEquals(listOf("x" to 0, "y" to 1), names("A"))
        assertEquals(emptyList<Any>(), names("AB"))
    }

    @Test
    fun `the book played last is continued, as long as it is not finished`() {
        val books = listOf(book(2, "A", playedAt = 10), book(3, "B", playedAt = 30), book(4, "C", playedAt = 20), book(5, "D"))
        val all = mapOf(2L to progress(2, 1), 3L to progress(3, 4), 4L to progress(4, 0, 1), 5L to progress(5, 2))
        assertEquals(4L, BookFolder.lastPlayed(books, all)?.book?.id)
        assertEquals("without a time", 5L, BookFolder.lastPlayed(books.drop(3), all)?.book?.id)
        assertNull(BookFolder.lastPlayed(books, all.mapValues { progress(it.key, 0) }.minus(listOf(2L, 3L, 4L))))
    }

    @Test
    fun `progress goes by time, or by files when the length is not known`() {
        assertEquals("37%, less than 1 min left", progressText(progress(2, 1, 1)))
        assertEquals("4 files, less than 1 min", progressText(progress(2, 0)))
        assertEquals("Finished", progressText(progress(2, 4)))
        assertEquals(0.25f, BookProgress(2, 4, 1, 0, 0, 0).fraction)
        assertEquals("1 of 4 files finished", progressText(BookProgress(2, 4, 1, 0, 0, 0)))
        assertEquals("50%, 5 h 0 min left", progressText(BookProgress(2, 2, 1, 0, 36_000_000, 18_000_000)))
    }

    @Test
    fun `play goes on from the part that was played last`() {
        val shown = (1L..4L).map { EpisodeEntity(id = it, feedId = 1, guid = "$it", title = "$it", url = "u", pubDate = 0, localFilePath = "f").toSummary() }
        fun with(vararg states: Pair<Long, PlayState>) = shown.map { part -> part.copy(playState = states.toMap()[part.id] ?: part.playState) }
        assertEquals(listOf(1L, 2, 3, 4), FeedPlayOrder.continueFolder(shown, null))
        assertEquals(listOf(3L, 4), FeedPlayOrder.continueFolder(shown, 3))
        assertEquals(listOf(4L), FeedPlayOrder.continueFolder(with(3L to PlayState.PLAYED), 3))
        assertEquals(listOf(2L, 3, 4), FeedPlayOrder.continueFolder(with(2L to PlayState.IN_PROGRESS), 99))
        assertEquals("from the start when only earlier parts are left. Automatic advance skips finished ones", listOf(1L, 2, 3, 4), FeedPlayOrder.continueFolder(with(4L to PlayState.PLAYED), 4))
        assertEquals(emptyList<Long>(), FeedPlayOrder.continueFolder(with(*(1L..4L).map { it to PlayState.PLAYED }.toTypedArray()), 2))
    }

    @Test
    fun `the cover is the image with the usual name, never a hidden or empty one`() {
        fun image(name: String, size: Long = 9, type: String = "image/jpeg") = FolderFile(name, name, type, size, 0)
        val all = listOf(image("1.mp3", type = "audio/mpeg"), image(".cover.jpg"), image("back.jpg"), image("My cover.png"), image("Folder.JPG"), image("cover.jpg", size = 0))
        assertEquals("Folder.JPG", BookCovers.best(all)?.name)
        assertEquals("My cover.png", BookCovers.best(all - all[4])?.name)
        assertEquals("back.jpg", BookCovers.best(all.take(3))?.name)
        assertNull(BookCovers.best(all.take(2)))
    }
}
