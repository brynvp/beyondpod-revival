package com.wittrplayer.app.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.FeedEntity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Downloads that finished while the app missed the system's broadcast (P2-12). */
@RunWith(AndroidJUnit4::class)
class MissedDownloadTest {

    private val bed = DownloadTestBed()

    @After
    fun close() = bed.close()

    /** Downloads an episode. The database still says DOWNLOADING afterwards. */
    private suspend fun finishUnnoticed(feedId: Long, n: Int = 1): Long {
        val id = bed.addEpisode(feedId, n)
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        bed.awaitSystemDownload(bed.episode(id).downloadId!!)
        assertEquals(DownloadStateEnum.DOWNLOADING, bed.episode(id).downloadState)
        return id
    }

    private suspend fun assertDownloaded(id: Long) {
        val episode = bed.episode(id)
        assertEquals(DownloadStateEnum.DOWNLOADED, episode.downloadState)
        assertEquals(65_536L, File(episode.localFilePath!!).length())
        assertEquals(65_536L, episode.fileSizeBytes)
        assertTrue(episode.downloadedAt != null && episode.isInMyEpisodes)
    }

    @Test
    fun appStart_recordsIt() = runBlocking {
        val id = finishUnnoticed(bed.addFeed())
        bed.downloads.recordFinishedDownloads()
        assertDownloaded(id)
    }

    @Test
    fun feedUpdate_recordsIt() = runBlocking {
        val feedId = bed.addFeed()
        val id = finishUnnoticed(feedId)
        bed.downloads.autoDownloadNewEpisodes(feedId)
        assertDownloaded(id)
    }

    @Test
    fun cleanup_recordsItFirst() = runBlocking {
        val id = finishUnnoticed(bed.addFeed())
        assertEquals(0, bed.downloads.runGlobalRetentionCleanup())
        assertDownloaded(id)
    }

    @Test
    fun switchingToManual_keepsIt() = runBlocking {
        val feedId = bed.addFeed()
        val id = finishUnnoticed(feedId)
        bed.downloads.cancelFeedDownloads(feedId)
        assertDownloaded(id)
    }

    @Test
    fun cancellingTooLate_keepsIt() = runBlocking {
        val id = finishUnnoticed(bed.addFeed())
        bed.downloads.cancelDownload(id)
        assertDownloaded(id)
    }

    @Test
    fun unsubscribing_deletesItOnlyWhenAsked() = runBlocking {
        for (deleteDownloads in listOf(false, true)) {
            val feedId = bed.addFeed()
            finishUnnoticed(feedId)
            val file = bed.folder(feedId).listFiles()!!.single()
            bed.feeds.deleteFeed(feedId, deleteDownloads)
            assertNull(bed.db.feedDao().getFeedById(feedId))
            assertEquals(!deleteDownloads, file.exists())
            // Kept files also survive the cleanup of folders without a feed (P3-5)
            bed.folder(feedId).setLastModified(System.currentTimeMillis() - 3 * 86_400_000L)
            bed.downloads.runGlobalRetentionCleanup()
            assertEquals(!deleteDownloads, file.exists())
            assertEquals(!deleteDownloads, bed.folder(feedId).exists())
            bed.folder(feedId).deleteRecursively()
        }
    }

    @Test
    fun cleanup_deletesOldFilesWithoutAnEpisode() = runBlocking {
        val feedId = bed.addFeed()
        val id = finishUnnoticed(feedId)
        val downloaded = bed.folder(feedId).listFiles()!!.single()
        val leftover = File(bed.folder(feedId), "Merged away_987654.mp3").apply { writeText("audio") }
        val new = File(bed.folder(feedId), "Just now_987655.mp3").apply { writeText("audio") }
        listOf(downloaded, leftover).forEach { it.setLastModified(System.currentTimeMillis() - 3 * 86_400_000L) }

        bed.downloads.runGlobalRetentionCleanup()
        assertDownloaded(id)
        assertEquals(setOf(downloaded.name, new.name), bed.folder(feedId).list()!!.toSet())
    }

    @Test
    fun hiddenFeeds_keepTheirDownloads() = runBlocking {
        val feedId = bed.addFeed(FeedEntity(url = "https://example.com/hidden", title = "Hidden", isHidden = true))
        finishUnnoticed(feedId)
        bed.folder(feedId).setLastModified(System.currentTimeMillis() - 3 * 86_400_000L)
        bed.downloads.runGlobalRetentionCleanup()
        assertEquals(1, bed.folder(feedId).listFiles()!!.size)
    }

    @Test
    fun aFileThatIsGone_canBeDownloadedAgain() = runBlocking {
        val feedId = bed.addFeed()
        val id = finishUnnoticed(feedId)
        bed.folder(feedId).listFiles()!!.forEach { it.delete() }
        bed.downloads.recordFinishedDownloads()
        assertEquals(DownloadStateEnum.DOWNLOADING, bed.episode(id).downloadState)
        bed.downloads.cancelDownload(id)
        assertEquals(DownloadStateEnum.FAILED, bed.episode(id).downloadState)
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        bed.awaitSystemDownload(bed.episode(id).downloadId!!)
        bed.downloads.recordFinishedDownloads()
        assertDownloaded(id)
    }
}
