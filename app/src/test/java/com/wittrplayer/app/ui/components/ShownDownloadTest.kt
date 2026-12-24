package com.wittrplayer.app.ui.components

import com.wittrplayer.app.data.local.entity.DOWNLOAD_CANCELLED
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import org.junit.Assert.assertEquals
import org.junit.Test

/** The one download state of a row. */
class ShownDownloadTest {

    private fun shown(state: DownloadStateEnum, error: String? = null, isOwnFile: Boolean = false, isWaiting: Boolean = false) =
        ShownDownload.of(
            EpisodeEntity(feedId = 1, guid = "g", title = "T", url = "u", downloadState = state, downloadError = error),
            isOwnFile, isWaiting
        )

    @Test
    fun onlyADownloadThatRunsSpins() {
        assertEquals(ShownDownload.RUNNING, shown(DownloadStateEnum.DOWNLOADING))
        assertEquals(ShownDownload.WAITING, shown(DownloadStateEnum.DOWNLOADING, isWaiting = true))
        assertEquals(ShownDownload.STREAM, shown(DownloadStateEnum.QUEUED))
    }

    @Test
    fun aFailedDownloadCanBeRetried_andACancelledOneIsJustNotThere() {
        assertEquals(ShownDownload.FAILED, shown(DownloadStateEnum.FAILED, error = "the server is busy"))
        assertEquals(ShownDownload.AVAILABLE, shown(DownloadStateEnum.FAILED, error = DOWNLOAD_CANCELLED))
    }

    @Test
    fun aFolderFeedOffersNoDownload() {
        assertEquals(ShownDownload.DOWNLOADED, shown(DownloadStateEnum.DOWNLOADED, isOwnFile = true))
        assertEquals(ShownDownload.FILE_REMOVED, shown(DownloadStateEnum.DELETED, isOwnFile = true))
    }
}
