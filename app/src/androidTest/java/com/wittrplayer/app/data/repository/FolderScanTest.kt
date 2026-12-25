package com.wittrplayer.app.data.repository

import org.junit.Assert.assertFalse
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.PlayState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/** A folder feed follows the files in its folder. */
@RunWith(AndroidJUnit4::class)
class FolderScanTest {

    private val bed = DownloadTestBed()
    private val folder = File(bed.context.cacheDir, "scanned").apply { deleteRecursively(); mkdirs() }
    private var feedId = 0L

    @Before
    fun addFeed() = runBlocking {
        feedId = bed.addFeed(FeedEntity(url = "content://folder", title = "Folder", isVirtualFeed = true, virtualFeedFolderPath = "content://folder"))
        listOf("a", "b").forEach { File(folder, "$it.wav").writeBytes(silence(seconds = 2)) }
        bed.folderFiles = {
            folder.listFiles()!!.map { FolderFile(Uri.fromFile(it).toString(), it.name, "audio/wav", it.length(), 1_000L) }
        }
    }

    @After
    fun close() {
        folder.deleteRecursively()
        bed.close()
    }

    private suspend fun scan(readTagsAgain: Boolean = false) = bed.feeds.scanFolderFeed(feedId, readTagsAgain).getOrThrow()
    private suspend fun episodes(): Map<String, EpisodeEntity> = bed.episodes.getEpisodesForFeedList(feedId).associateBy { it.guid.substringAfterLast('/') }

    @Test
    fun aRemovedFile_isMarkedDeleted_andComesBackWithItsHistory() = runBlocking {
        assertEquals(FolderScan(added = 2), scan())
        val id = episodes().getValue("a.wav").id
        bed.episodeRepository.batchMarkPlayed(listOf(id))
        val content = File(folder, "a.wav").readBytes()
        File(folder, "a.wav").delete()

        assertEquals(FolderScan(removed = 1), scan())
        assertEquals(DownloadStateEnum.DELETED, bed.episode(id).downloadState)
        assertEquals(DownloadStateEnum.DOWNLOADED, episodes().getValue("b.wav").downloadState)
        assertEquals(FolderScan(), scan())   // counted once

        File(folder, "a.wav").writeBytes(content)
        assertEquals(FolderScan(added = 1), scan())
        val back = bed.episode(id)
        assertEquals(DownloadStateEnum.DOWNLOADED, back.downloadState)
        assertEquals(back.guid, back.localFilePath)
        assertEquals(PlayState.PLAYED, back.playState)
    }

    /** An update looks through a folder once a day, and "Rescan folder" whenever the user asks. The entry keeps when it was. */
    @Test
    fun aScan_recordsWhenItWas_soTheNextUpdateCanLeaveTheFolderAlone() = runBlocking {
        val before = bed.db.feedDao().getFeedById(feedId)!!
        assertTrue(FeedFetchPolicy.isFolderScanDue(before.copy(lastUpdated = System.currentTimeMillis() - 25 * 3_600_000L), System.currentTimeMillis()))
        scan()
        val after = bed.db.feedDao().getFeedById(feedId)!!
        assertTrue(after.lastUpdated >= before.lastUpdated && System.currentTimeMillis() - after.lastUpdated < 60_000)
        assertFalse(FeedFetchPolicy.isFolderScanDue(after, System.currentTimeMillis() + 3_600_000L))
        assertFalse("nor when the user opens it a moment later", FeedFetchPolicy.isFolderScanDueOnOpen(after, System.currentTimeMillis() + 1_000))
        assertTrue(FeedFetchPolicy.isFolderScanDueOnOpen(after, System.currentTimeMillis() + 120_000))
    }

    @Test
    fun aFolderThatCannotBeRead_changesNothing() = runBlocking {
        scan()
        val before = episodes()
        bed.folderFiles = { throw IOException("the memory card is out") }
        assertTrue(bed.feeds.scanFolderFeed(feedId).isFailure)
        assertEquals(before, episodes())
    }

    @Test
    fun aRealFolderThatIsGone_isNotAnEmptyOne() {
        val gone = "content://com.android.externalstorage.documents/tree/primary%3Anot-there"
        assertEquals(FolderUnavailableException.NO_ACCESS, runCatching { FolderReader(bed.context).list(gone) }.exceptionOrNull()?.message)
    }

    @Test
    fun rescanning_fillsInMissingTags_andKeepsTheRest() = runBlocking {
        scan()
        val id = episodes().getValue("a.wav").id
        // As Android 8 and 9 stored it before the tags could be read there
        bed.episodes.updateTags(id, "a.wav", "", 0L)
        bed.episodes.updatePlayPositionAndFraction(id, 500L, 0.25f)
        assertEquals(FolderScan(), scan())
        assertEquals(0L, bed.episode(id).duration)

        assertEquals(FolderScan(updated = 1), scan(readTagsAgain = true))
        assertEquals(2_000L, bed.episode(id).duration)
        assertEquals("a.wav", bed.episode(id).title)
        assertEquals(500L, bed.episode(id).playPosition)
        assertEquals(FolderScan(), scan(readTagsAgain = true))
    }
}
