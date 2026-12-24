package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.FeedProblem
import com.wittrplayer.app.data.local.entity.ImportItemEntity
import com.wittrplayer.app.data.local.entity.ImportOutcome
import com.wittrplayer.app.data.local.entity.ImportOutcome.KNOWN
import com.wittrplayer.app.data.local.entity.ImportOutcome.MERGED
import com.wittrplayer.app.data.local.entity.ImportOutcome.NEW
import com.wittrplayer.app.data.local.entity.ImportOutcome.NO_ADDRESS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportProgressTest {

    private fun feed(id: Long, problem: FeedProblem? = null, error: String? = null, lastUpdated: Long = 0) =
        FeedEntity(id = id, url = "https://example.com/$id", title = "Show $id", problem = problem, lastUpdateError = error, lastUpdated = lastUpdated)
    private fun item(feedId: Long, outcome: ImportOutcome = NEW, title: String = "Show $feedId", hasMoved: Boolean = false) =
        ImportItemEntity(id = feedId, title = title, feedId = feedId, outcome = outcome, hasMoved = hasMoved)

    private fun ImportProgress.sum() = pending + ready + empty.size + attention.size + merged.size + known + noAddress.size + removed

    @Test
    fun `every podcast in the file is counted once`() {
        val feeds = listOf(
            feed(1, lastUpdated = 5), feed(2, lastUpdated = 5), feed(3, FeedProblem.NO_EPISODES, lastUpdated = 5), feed(4, FeedProblem.CLOSED),
            feed(5, FeedProblem.NOT_FOUND), feed(6, FeedProblem.REFUSED), feed(7, error = "the connection was lost. Try again"), feed(8, lastUpdated = 5)
        )
        val items = (1L..7L).map { item(it, hasMoved = it == 2L) } +
            listOf(item(8, KNOWN), item(2, MERGED, title = "Old name"), item(0, NO_ADDRESS, title = "Files"), item(99))
        val progress = ImportProgress.of(items, feeds)
        assertEquals(
            "2 ready, 1 with no episodes, 4 need attention, 1 duplicate, 1 already in your list, 1 without a web address in the file, 1 removed", progress.counts
        )
        assertEquals(items.size, progress.total)
        assertEquals(progress.total, progress.sum())
        assertTrue(progress.isFinished)
        assertEquals(listOf("Show 4", "Show 5", "Show 6", "Show 7", "Show 3"), progress.problems.map { it.feed.title })
        assertEquals("This podcast could not be loaded: the connection was lost. Try again.", progress.problems[3].reason)
        assertEquals(
            listOf(
                "There were 11 podcasts in the file.", "1 podcast has moved. Its new address was saved.",
                "“Old name” and “Show 2” are the same podcast, so it is in your list once, as “Show 2”.", "The file has no web address for “Files”."
            ), progress.notes
        )
    }

    @Test
    fun `an import is finished when every podcast has a result`() {
        val items = listOf(item(1), item(2))
        val busy = ImportProgress.of(items, listOf(feed(1, lastUpdated = 5), feed(2)))
        assertFalse(busy.isFinished)
        assertEquals("1 still loading, 1 ready", busy.counts)
        assertTrue(ImportProgress.of(items, listOf(feed(1, lastUpdated = 5), feed(2, FeedProblem.CLOSED))).isFinished)
    }

    @Test
    fun `a later update that fails does not change what the import brought`() =
        assertEquals("1 ready", ImportProgress.of(listOf(item(1)), listOf(feed(1, error = "x", lastUpdated = 5))).counts)

    @Test
    fun `a duplicate is explained`() {
        val feeds = listOf(feed(1, lastUpdated = 5))
        fun text(vararg items: ImportItemEntity) = ImportProgress.of(items.toList(), feeds).merged.single()
        assertEquals("“Show 1” was there twice, and is in your list once.", text(item(1), item(1, MERGED)))
        assertEquals("“Old name” is in your list as “Show 1”.", text(item(1, MERGED, title = "Old name")))
    }

    @Test
    fun `a podcast that the user kept without updates still counts, and says so`() {
        val progress = ImportProgress.of(listOf(item(1)), listOf(feed(1, FeedProblem.CLOSED).copy(autoUpdate = false)))
        assertEquals("1 needs attention", progress.counts)
        assertEquals("This podcast's feed has been closed by its publisher. Its updates are stopped.", progress.problems.single().reason)
    }
}
