package com.wittrplayer.app.data.repository

import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.cancelAndJoin
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.local.entity.isDownloadCancelled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** What the menu of an episode does. */
@RunWith(AndroidJUnit4::class)
class EpisodeActionsTest {

    private val bed = DownloadTestBed()

    @After
    fun close() = bed.close()

    private suspend fun addAutoFeed() = bed.addFeed(FeedEntity(
        url = "https://example.com/auto", title = "Auto", downloadStrategy = DownloadStrategy.DOWNLOAD_NEWEST, downloadCount = 1
    ))

    @Test
    fun markUnplayed_startsFromTheBeginning_andKeepsTheHistory() = runBlocking {
        val id = bed.addEpisode(bed.addFeed(), 1)
        bed.episodes.updatePlayPositionAndFraction(id, 5_000, 0.95f)
        bed.episodeRepository.finishPlaying(id)
        bed.episodeRepository.markUnplayed(id)
        val episode = bed.episode(id)
        assertEquals(PlayState.NEW, episode.playState)
        assertEquals(0L, episode.playPosition)
        assertEquals(0f, episode.playedFraction)
        assertEquals(1, episode.playCount)
    }

    @Test
    fun aFavouriteIsProtected_andTheProtectionStaysUntilItIsRemoved() = runBlocking {
        val id = bed.addEpisode(bed.addFeed(), 1)
        bed.episodeRepository.setFavourite(id, true)
        assertTrue(bed.episode(id).isStarred && bed.episode(id).isProtected)
        bed.episodeRepository.setFavourite(id, false)
        assertTrue(!bed.episode(id).isStarred && bed.episode(id).isProtected)
        bed.episodeRepository.setProtected(id, false)
        assertFalse(bed.episode(id).isProtected)
    }

    @Test
    fun aCancelledDownload_isNotStartedAgainByTheApp_butCanBeByTheUser() = runBlocking {
        val feedId = addAutoFeed()
        val id = bed.addEpisode(feedId, 1, "/slow1.mp3")
        bed.downloads.autoDownloadNewEpisodes(feedId, mobileAllowed = true)
        val running = launch(Dispatchers.IO) { bed.runner.run() }
        withTimeout(10_000) { while (bed.server.requests.isEmpty()) delay(20) }
        bed.downloads.cancelDownload(id)
        assertTrue(bed.episode(id).isDownloadCancelled)
        assertFalse(bed.part(id).exists())
        running.cancelAndJoin()

        bed.downloads.autoDownloadNewEpisodes(feedId, mobileAllowed = true)
        bed.finishDownloads()
        assertTrue(bed.episode(id).isDownloadCancelled)
        assertEquals(1, bed.server.requests.size)

        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        bed.finishDownloads()
        assertEquals(DownloadStateEnum.DOWNLOADED, bed.episode(id).downloadState)
        assertEquals(2, bed.server.requests.size)
    }

    @Test
    fun aDownloadThatIsStillStarting_canBeCancelled() = runBlocking {
        val id = bed.addEpisode(bed.addFeed(), 1, "/slow1.mp3")
        val running = launch(Dispatchers.IO) { bed.runner.run() }
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        withTimeout(10_000) { while (bed.server.requests.isEmpty()) delay(20) }   // the server says nothing for 3 seconds
        withTimeout(2_000) { bed.downloads.cancelDownload(id) }
        assertTrue(bed.episode(id).isDownloadCancelled)
        running.cancelAndJoin()
        assertEquals(DownloadStateEnum.FAILED, bed.episode(id).downloadState)
    }

    @Test
    fun theDownloadQueue_showsWhatRunsAndWaits_andCancelsAll() = runBlocking {
        val feedId = bed.addFeed()
        val ids = (1..4).map { bed.addEpisode(feedId, it, "/slow$it.mp3") }
        bed.episodes.updateDownloadState(ids[3], DownloadStateEnum.QUEUED, null)   // only waits to be streamed
        ids.take(3).map { launch(Dispatchers.IO) { bed.downloads.enqueueDownload(it, mobileAllowed = true) } }.joinAll()
        assertEquals(ids.take(3).toSet(), bed.downloads.getActiveDownloads().first().map { it.episode.id }.toSet())

        bed.downloads.cancelAllDownloads()
        assertEquals(emptyList<ActiveDownload>(), bed.downloads.getActiveDownloads().first())
        // One of them can have finished just before
        assertTrue(ids.take(3).all { bed.episode(it).isDownloadCancelled || bed.episode(it).downloadState == DownloadStateEnum.DOWNLOADED })
        assertEquals(DownloadStateEnum.QUEUED, bed.episode(ids[3]).downloadState)
    }

    @Test
    fun cancelling_leavesAnEpisodeAloneThatWaitsToBeStreamed() = runBlocking {
        val id = bed.addEpisode(bed.addFeed(), 1)
        bed.episodes.updateDownloadState(id, DownloadStateEnum.QUEUED, null)
        bed.downloads.cancelDownload(id)
        assertEquals(DownloadStateEnum.QUEUED, bed.episode(id).downloadState)
    }

    @Test
    fun aProtectedDownload_isNotDeleted() = runBlocking {
        val id = bed.addEpisode(bed.addFeed(), 1)
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        bed.finishDownloads()
        bed.episodeRepository.setProtected(id, true)
        assertTrue(bed.downloads.deleteDownload(id).isFailure)
        assertEquals(DownloadStateEnum.DOWNLOADED, bed.episode(id).downloadState)
    }

    @Test
    fun aDismissedFailure_comesBackWithItsReason() = runBlocking {
        val id = bed.addEpisode(bed.addFeed(), 1)
        bed.episodes.markDownloadFailed(id, "the server is down")
        bed.downloads.dismissFailedDownload(id)
        assertTrue(bed.episode(id).isDownloadCancelled)
        bed.downloads.showFailedDownloadAgain(id, "the server is down")
        assertEquals("the server is down", bed.episode(id).downloadError)

        bed.episodes.updateDownloadState(id, DownloadStateEnum.NOT_DOWNLOADED, null)   // no longer failed, so nothing to bring back
        bed.downloads.showFailedDownloadAgain(id, "something else")
        assertFalse(bed.episode(id).downloadError == "something else")
    }
}
