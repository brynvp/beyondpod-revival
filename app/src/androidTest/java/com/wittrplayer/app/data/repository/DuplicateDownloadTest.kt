package com.wittrplayer.app.data.repository

import org.junit.Assert.assertFalse
import kotlinx.coroutines.withTimeout
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.FeedEntity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** An episode is never downloaded twice (P2-13). "slow" addresses take 3 seconds to answer. */
@RunWith(AndroidJUnit4::class)
class DuplicateDownloadTest {

    private val bed = DownloadTestBed()

    @After
    fun close() = bed.close()

    private suspend fun awaitRequest() = withTimeout(10_000) { while (bed.server.requests.isEmpty()) delay(20) }

    @Test
    fun tappingRepeatedly_startsOneDownload() = runBlocking {
        val id = bed.addEpisode(bed.addFeed(), 1, "/slow1.mp3")
        val running = launch(Dispatchers.IO) { bed.runner.run() }
        (1..10).map { async(Dispatchers.IO) { bed.downloads.enqueueDownload(id, mobileAllowed = true) } }.awaitAll()
        bed.finishDownloads()
        running.cancelAndJoin()
        assertEquals("nothing is asked for in advance", listOf("GET /slow1.mp3 HTTP/1.1"), bed.server.requests)
        assertEquals(DownloadStateEnum.DOWNLOADED, bed.episode(id).downloadState)
    }

    @Test
    fun manualAndAutomatic_startOneDownload_thatCountsAsManual() = runBlocking {
        val feedId = bed.addFeed(FeedEntity(
            url = "https://example.com/auto", title = "Auto",
            downloadStrategy = DownloadStrategy.DOWNLOAD_NEWEST, downloadCount = 1
        ))
        val id = bed.addEpisode(feedId, 1, "/slow1.mp3")
        val running = launch(Dispatchers.IO) { bed.runner.run() }
        bed.downloads.autoDownloadNewEpisodes(feedId, mobileAllowed = true)
        awaitRequest()
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        bed.finishDownloads()
        running.cancelAndJoin()
        assertEquals(1, bed.server.requests.size)
        assertTrue(bed.episode(id).isManualDownload)
    }

    @Test
    fun aDownloadedEpisode_isNotFetchedAgain_unlessItsFileIsGone() = runBlocking {
        val feedId = bed.addFeed()
        val id = bed.addEpisode(feedId, 1)
        repeat(2) {
            bed.downloads.enqueueDownload(id, mobileAllowed = true)
            bed.finishDownloads()
        }
        assertEquals(1, bed.server.requests.size)

        bed.folder(feedId).listFiles()!!.single().delete()
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        bed.finishDownloads()
        assertEquals(DownloadStateEnum.DOWNLOADED, bed.episode(id).downloadState)
        assertEquals(2, bed.server.requests.size)
    }

    @Test
    fun aDownloadOfAnAppThatWasKilled_startsAtTheNextStart() = runBlocking {
        val id = bed.addEpisode(bed.addFeed(), 1)
        assertEquals(1, bed.episodes.claimDownload(id, isManual = true))
        assertEquals(0, bed.episodes.claimDownload(id, isManual = true))
        bed.downloads.continueDownloads()
        assertTrue("Android is asked to run it", bed.planned.get() > 0)
        assertEquals(DownloadStateEnum.DOWNLOADING, bed.episode(id).downloadState)
        bed.finishDownloads()
        assertEquals(DownloadStateEnum.DOWNLOADED, bed.episode(id).downloadState)
    }

    @Test
    fun switchingToManualWhileItRuns_leavesNothingBehind() = runBlocking {
        val feedId = bed.addFeed()   // downloads its newest episode by itself
        val id = bed.addEpisode(feedId, 1, "/drip1.mp3")
        val running = launch(Dispatchers.IO) { bed.runner.run() }
        bed.downloads.autoDownloadNewEpisodes(feedId, mobileAllowed = true)
        withTimeout(10_000) { while (!bed.part(id).exists()) delay(20) }
        bed.downloads.cancelFeedDownloads(feedId)
        assertEquals(DownloadStateEnum.NOT_DOWNLOADED, bed.episode(id).downloadState)
        assertFalse(bed.part(id).exists())
        assertFalse(bed.folder(feedId).exists())
        running.cancelAndJoin()
    }

    /** Android ended the job. */
    @Test
    fun runningOutOfTime_leavesTheEpisodeWaiting() = runBlocking {
        val id = bed.addEpisode(bed.addFeed(), 1, "/slow1.mp3")
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        val running = launch(Dispatchers.IO) { bed.runner.run() }
        awaitRequest()
        withTimeout(2_000) { running.cancelAndJoin() }
        assertEquals(DownloadProgress.Stage.WAITING, bed.downloads.getActiveDownloads().first().single().progress.stage)
        bed.finishDownloads()
        assertEquals(DownloadStateEnum.DOWNLOADED, bed.episode(id).downloadState)
    }
}
