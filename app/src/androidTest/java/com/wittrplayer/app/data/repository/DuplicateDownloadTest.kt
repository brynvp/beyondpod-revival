package com.wittrplayer.app.data.repository

import android.app.DownloadManager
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** An episode is never handed to DownloadManager twice (P2-13). "slow" addresses take 3 seconds to look up. */
@RunWith(AndroidJUnit4::class)
class DuplicateDownloadTest {

    private val bed = DownloadTestBed()

    @After
    fun close() = bed.close()

    /** As if the app was killed before it stored the system download ID. */
    private fun forgetSystemDownload(id: Long) = bed.db.openHelper.writableDatabase
        .execSQL("UPDATE episodes SET downloadState = 'DOWNLOADING', downloadId = NULL WHERE id = $id")

    @Test
    fun tappingRepeatedly_startsOneDownload() = runBlocking {
        val id = bed.addEpisode(bed.addFeed(), 1, "/slow1.mp3")
        (1..10).map { async(Dispatchers.IO) { bed.downloads.enqueueDownload(id, mobileAllowed = true) } }.awaitAll()
        assertEquals(listOf(bed.episode(id).downloadId), bed.systemDownloads(1))
    }

    @Test
    fun manualAndAutomatic_startOneDownload_thatCountsAsManual() = runBlocking {
        val feedId = bed.addFeed(FeedEntity(
            url = "https://example.com/auto", title = "Auto",
            downloadStrategy = DownloadStrategy.DOWNLOAD_NEWEST, downloadCount = 1
        ))
        val id = bed.addEpisode(feedId, 1, "/slow1.mp3")
        val automatic = launch(Dispatchers.IO) { bed.downloads.autoDownloadNewEpisodes(feedId, mobileAllowed = true) }
        while (bed.episode(id).downloadState != DownloadStateEnum.DOWNLOADING) delay(20)
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        bed.downloads.recordFinishedDownloads()   // must leave a download alone that is just starting
        automatic.join()
        assertEquals(listOf(bed.episode(id).downloadId), bed.systemDownloads(1))
        assertTrue(bed.episode(id).isManualDownload)
    }

    @Test
    fun aDownloadedEpisode_isNotFetchedAgain_unlessItsFileIsGone() = runBlocking {
        val feedId = bed.addFeed()
        val id = bed.addEpisode(feedId, 1)
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        bed.awaitSystemDownload(bed.episode(id).downloadId!!)
        bed.downloads.recordFinishedDownloads()
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        assertEquals(DownloadStateEnum.DOWNLOADED, bed.episode(id).downloadState)
        assertEquals(1, bed.systemDownloads(1).size)

        bed.folder(feedId).listFiles()!!.single().delete()
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        assertEquals(DownloadStateEnum.DOWNLOADING, bed.episode(id).downloadState)
        assertEquals(2, bed.systemDownloads(1).size)
    }

    @Test
    fun aDownloadTheDatabaseLostTrackOf_isFoundAgain() = runBlocking {
        val id = bed.addEpisode(bed.addFeed(), 1)
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        val dmId = bed.episode(id).downloadId!!

        forgetSystemDownload(id)
        bed.downloads.recordFinishedDownloads()
        assertEquals(dmId, bed.episode(id).downloadId)

        // The same when it is found by starting the download again, and when it has finished by then
        bed.awaitSystemDownload(dmId)
        forgetSystemDownload(id)
        bed.episodes.releaseDownload(id)
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        assertEquals(DownloadStateEnum.DOWNLOADED, bed.episode(id).downloadState)
        assertEquals(listOf(dmId), bed.systemDownloads(1))
    }

    @Test
    fun aDownloadThatNeverReachedTheSystem_startsAfterAll() = runBlocking {
        val id = bed.addEpisode(bed.addFeed(), 1)
        assertEquals(1, bed.episodes.claimDownload(id, isManual = true))
        assertEquals(0, bed.episodes.claimDownload(id, isManual = true))
        bed.downloads.recordFinishedDownloads()
        assertEquals(DownloadStateEnum.DOWNLOADING, bed.episode(id).downloadState)
        bed.downloads.startWaiting()   // as watchDownloads does at every app start
        assertEquals(listOf(bed.episode(id).downloadId), bed.systemDownloads(1))
    }

    @Test
    fun cancellingWhileItStarts_leavesNothingBehind() = runBlocking {
        val feedId = bed.addFeed()   // downloads its newest episode by itself
        val id = bed.addEpisode(feedId, 1, "/slow1.mp3")
        val start = launch(Dispatchers.IO) { bed.downloads.autoDownloadNewEpisodes(feedId, mobileAllowed = true) }
        while (bed.episode(id).downloadState != DownloadStateEnum.DOWNLOADING) delay(20)
        bed.downloads.cancelFeedDownloads(feedId)
        start.join()
        assertEquals(DownloadStateEnum.NOT_DOWNLOADED, bed.episode(id).downloadState)
        assertNull(bed.episode(id).downloadId)
        assertEquals(emptyList<Long>(), bed.systemDownloads(1))
    }

    /** The broadcast receiver stops after 25 seconds, which cancels the coroutine in the middle of the lookup. */
    @Test
    fun runningOutOfTime_leavesTheEpisodeWaiting() = runBlocking {
        val id = bed.addEpisode(bed.addFeed(), 1, "/slow1.mp3")
        val start = launch(Dispatchers.IO) { bed.downloads.enqueueDownload(id, mobileAllowed = true) }
        while (bed.episode(id).downloadState != DownloadStateEnum.DOWNLOADING) delay(20)
        start.cancelAndJoin()
        assertEquals(DownloadProgress.Stage.WAITING, bed.downloads.getActiveDownloads().first().single().progress.stage)
        bed.downloads.startWaiting()
        assertEquals(1, bed.systemDownloads(1).size)
    }

    @Test
    fun theMarkInTheAddress_isNotSentToTheServer() = runBlocking {
        val id = bed.addEpisode(bed.addFeed(), 1)
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        bed.awaitSystemDownload(bed.episode(id).downloadId!!)
        assertEquals(DownloadManager.STATUS_SUCCESSFUL, bed.status(bed.episode(id).downloadId!!))
        assertEquals(listOf("HEAD /1.mp3 HTTP/1.1", "GET /1.mp3 HTTP/1.1"), bed.server.requests)
    }
}
