package com.wittrplayer.app.ui.components

import com.wittrplayer.app.data.local.entity.DOWNLOAD_CANCELLED
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.local.entity.shownDownloadState
import com.wittrplayer.app.ui.components.EpisodeAction.*
import org.junit.Assert.assertEquals
import org.junit.Test

class EpisodeActionTest {

    private val episode = EpisodeEntity(id = 1, feedId = 1, guid = "g", title = "Episode", url = "https://example.com/1.mp3")

    private fun offered(episode: EpisodeEntity, among: Set<EpisodeAction>, isOwnFile: Boolean = false) =
        EpisodeAction.of(episode, isOwnFile).filter { it in among }

    @Test
    fun `an episode can be marked as what it is not`() {
        val marks = setOf(MARK_PLAYED, MARK_UNPLAYED)
        assertEquals(listOf(MARK_PLAYED), offered(episode, marks))
        assertEquals(listOf(MARK_PLAYED, MARK_UNPLAYED), offered(episode.copy(playState = PlayState.IN_PROGRESS), marks))
        assertEquals(listOf(MARK_UNPLAYED), offered(episode.copy(playState = PlayState.PLAYED), marks))
        val waitsForReplay = episode.copy(playState = PlayState.PLAYED, replayPending = true)
        assertEquals(listOf(MARK_PLAYED, MARK_UNPLAYED), offered(waitsForReplay, marks))
    }

    @Test
    fun `there is exactly one download action, and it fits the state`() {
        val downloads = setOf(DOWNLOAD, CANCEL_DOWNLOAD, DELETE_DOWNLOAD)
        for (state in DownloadStateEnum.entries) {
            val expected = when (state) {
                DownloadStateEnum.QUEUED, DownloadStateEnum.DOWNLOADING -> CANCEL_DOWNLOAD
                DownloadStateEnum.DOWNLOADED -> DELETE_DOWNLOAD
                else -> DOWNLOAD
            }
            assertEquals("$state", listOf(expected), offered(episode.copy(downloadState = state, downloadId = 5), downloads))
        }
        val waitsToBeStreamed = episode.copy(downloadState = DownloadStateEnum.QUEUED, downloadId = null)
        assertEquals(listOf(DOWNLOAD), offered(waitsToBeStreamed, downloads))
    }

    @Test
    fun `the user's own files are never downloaded, deleted or protected`() {
        val fileActions = setOf(DOWNLOAD, CANCEL_DOWNLOAD, DELETE_DOWNLOAD, PROTECT, UNPROTECT)
        for (state in DownloadStateEnum.entries) {
            assertEquals(emptyList<EpisodeAction>(), offered(episode.copy(downloadState = state), fileActions, isOwnFile = true))
        }
    }

    @Test
    fun `protection and favourite are separate`() {
        val flags = setOf(PROTECT, UNPROTECT, ADD_FAVOURITE, REMOVE_FAVOURITE)
        assertEquals(listOf(UNPROTECT, ADD_FAVOURITE), offered(episode.copy(isProtected = true), flags))
        assertEquals(listOf(PROTECT, REMOVE_FAVOURITE), offered(episode.copy(isStarred = true), flags))
    }

    @Test
    fun `a cancelled download shows as not downloaded, a failed one as failed`() {
        val failed = episode.copy(downloadState = DownloadStateEnum.FAILED, downloadError = "the server does not answer")
        assertEquals(DownloadStateEnum.FAILED, failed.shownDownloadState)
        assertEquals(DownloadStateEnum.NOT_DOWNLOADED, failed.copy(downloadError = DOWNLOAD_CANCELLED).shownDownloadState)
    }
}
