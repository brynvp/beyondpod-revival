package mobi.beyondpod.revival.data.repository

import kotlinx.coroutines.runBlocking
import mobi.beyondpod.revival.data.local.entity.DownloadStateEnum
import mobi.beyondpod.revival.service.DownloadErrors
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A failed download stores why, and an episode that is only marked for streaming can be downloaded. */
class DownloadFailureTest {

    private val bed = DownloadTestBed()

    @Before
    fun clearMessage() { DownloadErrors.message.value = null }

    @After
    fun close() = bed.close()

    @Test
    fun aDeadLinkFailsWithTheReason_andNeverReachesTheSystem() = runBlocking {
        val id = bed.addEpisode(bed.addFeed(), 1, path = "/missing.mp3")
        bed.downloads.enqueueDownload(id)
        val episode = bed.episode(id)
        assertEquals(DownloadStateEnum.FAILED, episode.downloadState)
        assertTrue(episode.downloadError, "error 404" in episode.downloadError!!)
        assertTrue("error 404" in DownloadErrors.message.value!!)
        assertEquals(emptyList<Long>(), bed.systemDownloads(1))
    }

    @Test
    fun aWebPageIsNotStoredAsAnEpisode() = runBlocking {
        val id = bed.addEpisode(bed.addFeed(), 2, path = "/webpage.mp3")
        bed.downloads.enqueueDownload(id)
        assertEquals(DownloadStateEnum.FAILED, bed.episode(id).downloadState)
        assertTrue("web page" in bed.episode(id).downloadError!!)
    }

    @Test
    fun aRetryThatSucceedsClearsTheReason() = runBlocking {
        val id = bed.addEpisode(bed.addFeed(), 3)
        bed.episodes.markDownloadFailed(id, "the connection was lost")
        bed.downloads.enqueueDownload(id)
        bed.awaitSystemDownload(bed.episode(id).downloadId!!)
        bed.downloads.recordFinishedDownloads()
        assertEquals(DownloadStateEnum.DOWNLOADED, bed.episode(id).downloadState)
        assertNull(bed.episode(id).downloadError)
    }

    @Test
    fun onlyTheUserCanDownloadAnEpisodeThatWaitsToBeStreamed() = runBlocking {
        val id = bed.addEpisode(bed.addFeed(), 4)
        bed.episodes.updateDownloadState(id, DownloadStateEnum.QUEUED, null)
        assertEquals(0, bed.episodes.claimDownload(id, isManual = false))
        bed.downloads.enqueueDownload(id)
        assertNotNull(bed.episode(id).downloadId)
    }
}
