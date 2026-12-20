package mobi.beyondpod.revival.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import mobi.beyondpod.revival.data.local.entity.DownloadStateEnum
import mobi.beyondpod.revival.data.local.entity.DownloadStrategy
import mobi.beyondpod.revival.data.local.entity.EpisodeEntity
import mobi.beyondpod.revival.data.local.entity.FeedEntity
import mobi.beyondpod.revival.data.local.entity.PlayState
import mobi.beyondpod.revival.service.DownloadErrors
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Nothing in the download or cleanup path may touch a folder feed (P2-10). The worst case: every setting asks for
 * cleanup, and the episodes point to plain files that the app could delete.
 */
@RunWith(AndroidJUnit4::class)
class FolderFeedTest {

    private val bed = DownloadTestBed()
    private val folder = File(bed.context.cacheDir, "own-files").apply { mkdirs() }
    private var feedId = 0L
    private lateinit var before: List<EpisodeEntity>

    @Before
    fun addFolderFeed() = runBlocking {
        feedId = bed.addFeed(FeedEntity(
            url = "content://folder", title = "Folder", isVirtualFeed = true, virtualFeedFolderPath = "content://folder",
            downloadStrategy = DownloadStrategy.DOWNLOAD_NEWEST, downloadCount = 5, maxEpisodesToKeep = 1,
            allowCleanupForManual = true
        ))
        bed.episodes.insertEpisodes((1..3).map { n ->
            val file = File(folder, "$n.mp3").apply { writeText("audio") }
            EpisodeEntity(
                feedId = feedId, guid = "g$n", title = "Test episode $n", url = bed.server.url("/$n.mp3"),
                pubDate = 1_000_000L * n, playState = PlayState.PLAYED,
                downloadState = DownloadStateEnum.DOWNLOADED, localFilePath = file.path
            )
        } + listOf(
            EpisodeEntity(feedId = feedId, guid = "g4", title = "Test episode 4", url = bed.server.url("/4.mp3")),
            EpisodeEntity(
                feedId = feedId, guid = "g5", title = "Test episode 5", url = "content://folder/5",
                downloadState = DownloadStateEnum.DOWNLOADED, localFilePath = "content://folder/5"
            )
        ))
        before = bed.episodes.getEpisodesForFeedList(feedId)
    }

    @After
    fun close() {
        folder.deleteRecursively()
        bed.close()
    }

    private suspend fun assertUntouched() {
        assertEquals(before, bed.episodes.getEpisodesForFeedList(feedId))
        assertEquals(3, folder.listFiles()!!.size)
        assertEquals(emptyList<String>(), bed.server.requests)
    }

    @Test
    fun updatesAndCleanup_leaveItAlone() = runBlocking {
        bed.downloads.recordFinishedDownloads()
        bed.downloads.autoDownloadNewEpisodes(feedId, isManualRefresh = true, mobileAllowed = true)
        assertEquals(0, bed.downloads.previewGlobalRetentionCleanup().downloads)
        assertEquals(0, bed.downloads.runGlobalRetentionCleanup())
        bed.downloads.cancelFeedDownloads(feedId)
        assertUntouched()
    }

    @Test
    fun downloading_isRefusedWithAMessage() = runBlocking {
        DownloadErrors.message.value = null
        val id = before.single { it.guid == "g4" }.id
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        assertTrue(DownloadErrors.message.value!!.contains("nothing to download"))
        assertEquals(false, bed.downloads.checkMobileDownloadBlocked(feedId))
        assertEquals(0, bed.systemDownloads(4).size)
        assertUntouched()
    }

    @Test
    fun deleting_isRefused() = runBlocking {
        for (episode in before) {
            assertTrue(bed.downloads.deleteDownload(episode.id).isFailure)
            assertTrue(bed.episodeRepository.deleteEpisodeFile(episode.id).isFailure)   // "Delete after played"
        }
        assertEquals(0, bed.downloads.batchDeleteDownloads(before.map { it.id }).getOrThrow())
        assertUntouched()
    }

    @Test
    fun unsubscribing_keepsTheUsersFiles() = runBlocking {
        bed.feeds.deleteFeed(feedId, deleteDownloads = true)
        assertEquals(0, bed.episodes.getEpisodesForFeedList(feedId).size)
        assertEquals(3, folder.listFiles()!!.size)
    }
}
