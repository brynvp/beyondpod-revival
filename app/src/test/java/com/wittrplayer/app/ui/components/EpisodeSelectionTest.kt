package com.wittrplayer.app.ui.components

import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.EpisodeFilter
import com.wittrplayer.app.data.local.entity.EpisodeSummary
import com.wittrplayer.app.data.local.entity.PlayState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Selecting several episodes: what is ticked, what each action does something for, and what the question before deleting says. */
class EpisodeSelectionTest {

    private val episode = EpisodeEntity(id = 1, feedId = 1, guid = "g", title = "t", url = "https://example.com/1.mp3")
    private val downloaded = episode.copy(downloadState = DownloadStateEnum.DOWNLOADED)

    private fun BulkAction.does(episode: EpisodeEntity, isOwnFile: Boolean = false, isInUpNext: Boolean = false) = appliesTo(episode, isOwnFile, isInUpNext)

    @Test
    fun `the first tick starts selecting, and stop ends it`() {
        val selection = EpisodeSelection()
        assertFalse(selection.isSelecting)
        selection.toggle(3)
        assertTrue(selection.isSelecting && selection.isSelected(3))
        selection.toggle(5)
        selection.toggle(3)
        assertEquals(setOf(5L), selection.ids)
        selection.selectAll(listOf(1, 2, 3))
        assertEquals(3, selection.count)
        selection.stop()
        assertNull(selection.ids)
        assertEquals(0, selection.count)
    }

    @Test
    fun `the actions are the seven that were asked for, in that order`() {
        assertEquals(
            listOf("Download", "Delete download", "Mark played", "Mark unplayed", "Add to My Episodes", "Remove from My Episodes", "Add to Up next"),
            BulkAction.entries.map { it.label }
        )
    }

    @Test
    fun `a protected episode is never deleted`() {
        assertTrue(BulkAction.DELETE_DOWNLOAD.does(downloaded))
        assertFalse(BulkAction.DELETE_DOWNLOAD.does(downloaded.copy(isProtected = true)))
        assertFalse(BulkAction.DELETE_DOWNLOAD.does(episode))
        // Nor a file of the user's own, in a folder on the phone
        assertFalse(BulkAction.DELETE_DOWNLOAD.does(downloaded, isOwnFile = true))
    }

    @Test
    fun `each action leaves out the episodes it would do nothing for`() {
        assertTrue(BulkAction.DOWNLOAD.does(episode))
        assertTrue(BulkAction.DOWNLOAD.does(episode.copy(downloadState = DownloadStateEnum.FAILED)))
        assertFalse(BulkAction.DOWNLOAD.does(downloaded))
        assertFalse(BulkAction.DOWNLOAD.does(episode.copy(downloadState = DownloadStateEnum.DOWNLOADING)))
        assertFalse(BulkAction.DOWNLOAD.does(episode, isOwnFile = true))

        assertTrue(BulkAction.MARK_PLAYED.does(episode))
        assertFalse(BulkAction.MARK_PLAYED.does(episode.copy(playState = PlayState.PLAYED)))
        assertTrue(BulkAction.MARK_PLAYED.does(episode.copy(playState = PlayState.PLAYED, replayPending = true)))
        assertFalse(BulkAction.MARK_UNPLAYED.does(episode))
        assertTrue(BulkAction.MARK_UNPLAYED.does(episode.copy(playState = PlayState.IN_PROGRESS)))

        assertTrue(BulkAction.ADD_TO_MY_EPISODES.does(episode) && !BulkAction.REMOVE_FROM_MY_EPISODES.does(episode))
        val listed = episode.copy(isInMyEpisodes = true)
        assertTrue(!BulkAction.ADD_TO_MY_EPISODES.does(listed) && BulkAction.REMOVE_FROM_MY_EPISODES.does(listed))

        assertTrue(BulkAction.ADD_TO_UP_NEXT.does(episode))
        assertFalse(BulkAction.ADD_TO_UP_NEXT.does(episode, isInUpNext = true))
    }

    @Test
    fun `the question before deleting says how many, and how many protected ones stay`() {
        assertEquals("Delete 1 download?", BulkDelete(listOf(downloaded), 0).question)
        assertEquals("Delete 3 downloads?", BulkDelete(List(3) { downloaded.copy(id = it + 1L) }, 0).question)
        assertEquals("The file of 1 episode is deleted from this phone. What you played is kept.", BulkDelete(listOf(downloaded), 0).explanation)
        assertEquals(
            "The files of 2 episodes are deleted from this phone. What you played is kept. 1 protected episode is kept.",
            BulkDelete(List(2) { downloaded.copy(id = it + 1L) }, 1).explanation
        )
        assertTrue(BulkDelete(listOf(downloaded), 4).explanation.endsWith("4 protected episodes are kept."))
    }

    @Test
    fun `Select is in the menu only where a list can be selected from`() {
        assertFalse(EpisodeAction.SELECT in EpisodeAction.of(episode, isOwnFile = false))
        assertTrue(EpisodeAction.SELECT in EpisodeAction.of(episode, isOwnFile = false, canSelect = true))
        assertTrue(EpisodeAction.SELECT in EpisodeAction.of(episode, isOwnFile = true, canSelect = true))
    }

    private fun summary(id: Long, playState: PlayState = PlayState.NEW, downloadState: DownloadStateEnum = DownloadStateEnum.NOT_DOWNLOADED, replay: Boolean = false) =
        EpisodeSummary(
            id = id, feedId = 1, title = "t$id", pubDate = id, mimeType = "audio/mpeg", duration = 0, playState = playState, playedFraction = 0f, playCount = 0,
            lastPlayed = null, isStarred = false, isProtected = false, isArchived = false, downloadState = downloadState, localFilePath = null,
            downloadedAt = null, replayPending = replay, isInMyEpisodes = false
        )

    @Test
    fun `the filter of a podcast keeps the order and lets through what its name says`() {
        val all = listOf(
            summary(1), summary(2, PlayState.PLAYED), summary(3, PlayState.IN_PROGRESS, DownloadStateEnum.DOWNLOADED),
            summary(4, PlayState.PLAYED, DownloadStateEnum.DOWNLOADED), summary(5, PlayState.PLAYED, replay = true), summary(6, downloadState = DownloadStateEnum.FAILED)
        )
        assertEquals(all, EpisodeFilter.apply(all, null))
        assertEquals(listOf(1L, 3L, 5L, 6L), EpisodeFilter.apply(all, EpisodeFilter.UNPLAYED).map { it.id })
        assertEquals(listOf(3L, 4L), EpisodeFilter.apply(all, EpisodeFilter.DOWNLOADED).map { it.id })
        assertEquals(listOf("Show all", "Unplayed only", "Downloaded only"), (listOf(null) + EpisodeFilter.entries).map(EpisodeFilter::title))
        // Stored by name
        assertEquals(listOf("UNPLAYED", "DOWNLOADED"), EpisodeFilter.entries.map { it.name })
    }
}
