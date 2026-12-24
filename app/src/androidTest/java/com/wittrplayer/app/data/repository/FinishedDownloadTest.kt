package com.wittrplayer.app.data.repository

import org.junit.Assert.assertArrayEquals
import com.wittrplayer.app.service.FailureReasons
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.FeedEntity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** What a finished download leaves behind, in the database and on the disk. */
@RunWith(AndroidJUnit4::class)
class FinishedDownloadTest {

    private val bed = DownloadTestBed()

    @After
    fun close() = bed.close()

    private suspend fun download(feedId: Long, n: Int = 1): Long {
        val id = bed.addEpisode(feedId, n)
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        bed.finishDownloads()
        return id
    }

    private suspend fun assertDownloaded(id: Long) {
        val episode = bed.episode(id)
        assertEquals(DownloadStateEnum.DOWNLOADED, episode.downloadState)
        assertArrayEquals(TestServer.AUDIO, File(episode.localFilePath!!).readBytes())
        assertEquals("no unfinished file is left", emptyList<PartFile>(), PartFile.all(bed.runner.partsFolder))
        assertEquals(65_536L, episode.fileSizeBytes)
        assertTrue(episode.downloadedAt != null && episode.isInMyEpisodes)
    }

    /** The app was killed right after the complete file moved to its place. */
    @Test
    fun aFileThatTheDatabaseDoesNotKnowYet_isRecordedAtTheNextStart() = runBlocking {
        val feedId = bed.addFeed()
        val id = bed.addEpisode(feedId, 1)
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        val part = PartFile(bed.runner.partsFolder, id)
        part.openAt(0).use { it.write(TestServer.AUDIO) }
        part.writeInfo(PartInfo("hash", total = 65_536, stored = 65_536))
        part.moveTo(File(bed.folder(feedId), "Test episode 1_$id.mp3"))
        bed.downloads.continueDownloads()
        assertDownloaded(id)
        assertEquals(emptyList<String>(), bed.server.requests)
    }

    @Test
    fun switchingToManual_orCancellingTooLate_keepsIt() = runBlocking {
        val feedId = bed.addFeed()
        val id = download(feedId)
        bed.downloads.cancelFeedDownloads(feedId)
        bed.downloads.cancelDownload(id)
        assertDownloaded(id)
    }

    @Test
    fun unfinishedFiles_goWhenNobodyWantsThem() = runBlocking {
        val feedId = bed.addFeed()
        val ids = (1..5).map { bed.addEpisode(feedId, it) }
        val (claimed, failed, old, dismissed) = ids
        bed.episodes.claimDownload(claimed, isManual = true)
        listOf(failed, old).forEach { bed.episodes.markDownloadFailed(it, FailureReasons.CONNECTION_LOST) }
        (ids + 987_654L).forEach { bed.part(it).apply { parentFile!!.mkdirs(); writeText("audio") } }
        bed.part(old).setLastModified(System.currentTimeMillis() - 8 * 86_400_000L)
        File(bed.runner.partsFolder, "$dismissed.info.new").writeText("half")   // the app was killed while writing it
        bed.runner.tidy()
        assertFalse(File(bed.runner.partsFolder, "$dismissed.info.new").exists())
        assertEquals(setOf(claimed, failed), PartFile.all(bed.runner.partsFolder).map { it.episodeId }.toSet())
        assertEquals(DownloadStateEnum.NOT_DOWNLOADED, bed.episode(dismissed).downloadState)
    }

    @Test
    fun unsubscribing_deletesItOnlyWhenAsked() = runBlocking {
        for (deleteDownloads in listOf(false, true)) {
            val feedId = bed.addFeed()
            download(feedId)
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
        val id = download(feedId)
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
        download(feedId)
        bed.folder(feedId).setLastModified(System.currentTimeMillis() - 3 * 86_400_000L)
        bed.downloads.runGlobalRetentionCleanup()
        assertEquals(1, bed.folder(feedId).listFiles()!!.size)
    }

    @Test
    fun aFileThatIsGone_canBeDownloadedAgain() = runBlocking {
        val feedId = bed.addFeed()
        val id = download(feedId)
        bed.folder(feedId).listFiles()!!.forEach { it.delete() }
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        bed.finishDownloads()
        assertDownloaded(id)
    }
}
