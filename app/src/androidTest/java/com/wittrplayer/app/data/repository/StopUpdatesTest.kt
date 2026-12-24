package com.wittrplayer.app.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wittrplayer.app.data.local.DuplicateMerger
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.domain.usecase.feed.StopFeedUpdatesUseCase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Protected episodes stay in the app until the user removes them, and a podcast can stay without updates. */
@RunWith(AndroidJUnit4::class)
class StopUpdatesTest {

    private val bed = DownloadTestBed().apply { feeds.fetcher.patienceMs = listOf(2_000) }
    private val feedDao = bed.db.feedDao()
    private val stopUpdates = StopFeedUpdatesUseCase(bed.feeds, bed.downloads)

    @After
    fun close() = bed.close()

    private suspend fun download(id: Long): File {
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        bed.awaitSystemDownload(bed.episode(id).downloadId!!)
        bed.finished.recordAll()
        return File(bed.episode(id).localFilePath!!)
    }

    private suspend fun isRefused(feedId: Long) = runCatching { bed.feeds.deleteFeed(feedId, deleteDownloads = true) }
        .exceptionOrNull().let { (it as? ProtectedEpisodesException)?.count }

    @Test
    fun aPodcastWithProtectedEpisodes_isOnlyRemovedWithTheUsersWord() = runBlocking {
        val feedId = bed.addFeed()
        val ids = (1..3).map { bed.addEpisode(feedId, it) }
        val files = ids.take(2).map { download(it) }
        bed.episodes.updateIsProtected(ids[0], true)
        bed.episodes.updateIsProtected(ids[2], true)   // not downloaded, but the user wants to keep it

        assertEquals(2, bed.feeds.countProtectedEpisodes(feedId))
        assertEquals(2, isRefused(feedId))
        assertNotNull(feedDao.getFeedById(feedId))
        assertEquals("nothing was touched", 3, bed.episodes.getEpisodesForFeedList(feedId).size)
        assertTrue(files.all { it.exists() })

        bed.feeds.deleteFeed(feedId, deleteDownloads = true, includingProtected = true)
        assertNull(feedDao.getFeedById(feedId))
        assertEquals("no file stays that the app does not know", listOf(false, false), files.map { it.exists() })
        assertFalse(File(bed.folder(feedId), ".kept").exists())
    }

    @Test
    fun withoutProtectedEpisodes_removingWorksAsBefore() = runBlocking {
        val feedId = bed.addFeed()
        val file = download(bed.addEpisode(feedId, 1))
        assertNull(isRefused(feedId))
        assertNull(feedDao.getFeedById(feedId))
        assertFalse(file.exists())
    }

    @Test
    fun stoppedUpdates_keepEverything_andStartNothing() = runBlocking {
        val feedId = bed.addFeed(FeedEntity(url = "https://example.com/feed", title = "Feed", downloadCount = 1, maxEpisodesToKeep = 1))
        val old = (1..3).map { bed.addEpisode(feedId, it) }
        val files = old.map { download(it) }
        bed.db.openHelper.writableDatabase.execSQL("UPDATE episodes SET isManualDownload = 0")
        bed.episodes.updateIsProtected(old[0], true)
        val automatic = bed.addEpisode(feedId, 4, "/silent4.mp3")
        bed.episodes.claimDownload(automatic, isManual = false)
        val manual = bed.addEpisode(feedId, 5, "/silent5.mp3")
        bed.downloads.enqueueDownload(manual, mobileAllowed = true)

        stopUpdates(feedId)

        assertTrue(feedDao.getFeedById(feedId)!!.isUpdateStopped)
        assertEquals(DownloadStateEnum.NOT_DOWNLOADED, bed.episode(automatic).downloadState)
        assertEquals("what the user asked for goes on", DownloadStateEnum.DOWNLOADING, bed.episode(manual).downloadState)

        val newest = bed.addEpisode(feedId, 6)
        bed.downloads.autoDownloadNewEpisodes(feedId, mobileAllowed = true)
        bed.downloads.autoDownloadNewEpisodes(feedId, isManualRefresh = true, mobileAllowed = true)
        assertEquals(DownloadStateEnum.NOT_DOWNLOADED, bed.episode(newest).downloadState)
        assertEquals(0, bed.downloads.runGlobalRetentionCleanup())
        assertEquals(6, bed.episodes.getEpisodesForFeedList(feedId).size)
        assertTrue("all files stay, not only the protected one", files.all { it.exists() })
        assertEquals(old.toSet(), bed.downloads.getDownloadedSummaries().first().map { it.id }.toSet())
    }

    @Test
    fun turningUpdatesOnAgain_bringsBackTheAutomaticDownloads() = runBlocking {
        val feedId = bed.addFeed()
        val id = bed.addEpisode(feedId, 1)
        stopUpdates(feedId)
        bed.feeds.setUpdatesStopped(feedId, false)
        assertNull("it follows the global setting again", feedDao.getFeedById(feedId)!!.autoUpdate)
        bed.downloads.autoDownloadNewEpisodes(feedId, mobileAllowed = true)
        assertEquals(DownloadStateEnum.DOWNLOADING, bed.episode(id).downloadState)
    }

    @Test
    fun aRefresh_doesNotTurnUpdatesOn() = runBlocking {
        bed.server.pages["/feed.rss"] = "<?xml version=\"1.0\"?><rss version=\"2.0\"><channel><title>Show</title></channel></rss>"
        val feedId = bed.addFeed(FeedEntity(url = bed.server.url("/feed.rss"), title = "Show"))
        stopUpdates(feedId)
        bed.feeds.refreshFeed(feedId).getOrThrow()
        assertTrue(feedDao.getFeedById(feedId)!!.isUpdateStopped)
    }

    @Test
    fun twoPodcastsThatBecomeOne_areStoppedOnlyWhenBothWere() = runBlocking {
        suspend fun merged(vararg stopped: Boolean): Boolean {
            val ids = stopped.mapIndexed { i, isStopped ->
                bed.addFeed(FeedEntity(url = "https://example.com/$i-${stopped.toList()}", title = "Feed", autoUpdate = if (isStopped) false else null))
            }
            val kept = DuplicateMerger(bed.db.openHelper.writableDatabase).mergeTwo(ids[0], ids[1], -1L)
            return bed.feeds.getFeedById(kept)!!.isUpdateStopped
        }
        assertTrue(merged(true, true))
        assertFalse(merged(true, false))
        assertFalse(merged(false, true))
    }
}
