package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.EpisodeSortOrder
import com.wittrplayer.app.data.local.entity.EpisodeSummary
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.local.entity.toSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class FeedSortTest {

    private fun episode(id: Long, title: String = "E$id", pubDate: Long = id, path: String? = null) =
        EpisodeEntity(id = id, feedId = 1, guid = "g$id", title = title, url = "u$id", pubDate = pubDate, filePath = path, downloadState = DownloadStateEnum.DOWNLOADED).toSummary()

    private fun inOrder(vararg texts: String) = texts.toList().shuffled(kotlin.random.Random(1)).sortedBy { NaturalKey(it) }
    private fun List<EpisodeSummary>.ids() = map { it.id }

    @Test
    fun `numbers count as numbers`() {
        for (order in listOf(
            listOf("1", "2", "10", "11", "100"), listOf("Part 1", "Part 2", "part 10"), listOf("01 a", "2 b", "003 c", "10 d"),
            listOf("Chapter 1.2", "Chapter 1.10", "Chapter 2.1"), listOf("20261224093000999999999", "20261224093001000000000"), listOf("Éa", "eb", "Ec"), listOf("", "a", "a 1")
        )) assertEquals(order, inOrder(*order.toTypedArray()))
        assertEquals(0, NaturalKey("Part 01").compareTo(NaturalKey("part 1")))
    }

    @Test
    fun `files go by folder and then by name`() {
        val order = listOf("1.mp3", "2.mp3", "10.mp3", "Book 2/Part 1.mp3", "Book 2/Part 1 b.mp3", "Book 2/CD2/1.mp3", "Book 2/CD10/1.mp3", "Book 10/1.mp3")
        val episodes = order.mapIndexed { i, path -> episode(i + 1L, pubDate = (i * 7L) % 5, path = path) }
        assertEquals((1L..8L).toList(), FeedSort.sort(episodes.shuffled(kotlin.random.Random(3)), EpisodeSortOrder.FILE_NAME_ASC).ids())
    }

    @Test
    fun `each order, and the usual one is what the database gives`() {
        val newestFirst = listOf(episode(5, "Part 10", 50), episode(4, "part 2", 40), episode(3, "Alpha", 40), episode(2, "part 1", 10))
        assertEquals(newestFirst, FeedSort.sort(newestFirst, FeedSort.of(FeedEntity(url = "u", title = "F"))))
        assertEquals(listOf(2L, 3L, 4L, 5L), FeedSort.sort(newestFirst, EpisodeSortOrder.PUB_DATE_ASC).ids())
        assertEquals(listOf(3L, 2L, 4L, 5L), FeedSort.sort(newestFirst, EpisodeSortOrder.TITLE_ASC).ids())
    }

    @Test
    fun `folders start with the file name, podcasts with the newest, and a choice stays`() {
        val podcast = FeedEntity(url = "u", title = "F")
        val folder = podcast.copy(isVirtualFeed = true)
        assertEquals(EpisodeSortOrder.PUB_DATE_DESC, FeedSort.of(podcast))
        assertEquals(EpisodeSortOrder.FILE_NAME_ASC, FeedSort.of(folder))
        assertEquals(EpisodeSortOrder.PUB_DATE_DESC, FeedSort.of(folder.copy(episodeSortOrder = EpisodeSortOrder.PUB_DATE_DESC)))
        assertEquals(listOf("Newest first", "Oldest first", "Title A to Z"), FeedSort.options(isFolder = false).map(FeedSort::label))
        assertEquals(listOf("File name", "Newest first", "Oldest first", "Title A to Z"), FeedSort.options(isFolder = true).map(FeedSort::label))
        assertEquals(EpisodeSortOrder.PUB_DATE_DESC, FeedSort.of(podcast.copy(episodeSortOrder = EpisodeSortOrder.FILE_NAME_ASC)))
    }

    @Test
    fun `a book plays on as shown, to its last part, and skips files that are gone`() {
        val shown = (1L..40L).map { episode(it, path = "Part $it.mp3") }.map {
            when (it.id) {
                3L   -> it.copy(downloadState = DownloadStateEnum.DELETED)
                in 1L..4L -> it.copy(playState = PlayState.PLAYED)
                else -> it
            }
        }
        assertEquals(listOf(2L) + (4L..40L), FeedPlayOrder.folderFrom(2, shown))
        assertEquals((5L..40L).toList(), FeedPlayOrder.playFolder(shown))
        assertEquals(5L, FeedPlayOrder.nextInFolder(1, shown))
        assertEquals(null, FeedPlayOrder.nextInFolder(40, shown))
    }
}
