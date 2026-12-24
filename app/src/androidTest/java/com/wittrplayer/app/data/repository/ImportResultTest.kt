package com.wittrplayer.app.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.FeedProblem
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.service.FailureReasons
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Podcasts that are dead, empty or moved, from the import until the user removes them. */
@RunWith(AndroidJUnit4::class)
class ImportResultTest {

    private val bed = DownloadTestBed().apply { feeds.fetcher.patienceMs = listOf(1_000) }
    private val feedDao = bed.db.feedDao()

    @After
    fun close() = bed.close()

    private fun url(path: String) = bed.server.url(path)

    private fun serve(path: String, vararg episodes: String) {
        bed.server.pages[path] = episodes.joinToString("", "<?xml version=\"1.0\"?><rss version=\"2.0\"><channel><title>Title of $path</title>", "</channel></rss>") {
            "<item><title>Test episode $it</title><guid>$it</guid><enclosure url=\"${url("/$it.mp3")}\" type=\"audio/mpeg\"/></item>"
        }
    }

    private suspend fun add(path: String) = feedDao.upsertFeed(FeedEntity(url = url(path), title = "Imported $path"))

    /** What FeedUpdateWorker does with a feed. */
    private suspend fun update(id: Long, isByHand: Boolean = false, now: Long = System.currentTimeMillis()): FeedEntity? {
        val feed = feedDao.getFeedById(id) ?: return null
        bed.feeds.refreshFeed(id).onFailure {
            val failure = FeedHealth.afterFailure(feed, it, FailureReasons.forFeed(it), true, isByHand, now)
            feedDao.recordFailure(id, feed.url, feed.lastUpdated, failure.problem, failure.failingSince, failure.problemCheckedAt, failure.error)
        }
        return feedDao.getFeedById(id)
    }

    /** As after the app was closed: only the database and the settings are left. */
    private suspend fun progress() = ImportStatus(bed.db.importDao(), feedDao, bed.settings).progress.first()

    private fun opml(vararg paths: String) = paths.joinToString("", "<opml version=\"2.0\"><body>", "</body></opml>") {
        "<outline type=\"rss\" text=\"Imported $it\" xmlUrl=\"${if (it.isEmpty()) "" else url(it)}\"/>"
    }

    @Test
    fun aMixedImport_accountsForEveryPodcast() = runBlocking {
        serve("/good", "1"); serve("/known", "2"); serve("/empty"); serve("/new", "3"); serve("/target", "4")
        bed.server.redirects["/moved"] = 301 to url("/new")
        bed.server.redirects["/same"] = 301 to url("/target")
        update(add("/known"))
        val result = bed.feeds.importFromOpml(
            opml("/good", "/known", "/empty", "/moved", "/same", "/target", "/good", "/closed", "/missing", "/webpage", "/refused", "/busy", "")
        ).getOrThrow()
        assertEquals(OpmlResult(total = 13, added = 10), result)
        assertEquals("10 still loading, 1 duplicate, 1 already in your list, 1 without a web address in the file", progress()!!.counts)

        feedDao.getAllFeedsList().filter { it.lastUpdated == 0L }.forEach { update(it.id) }

        val progress = progress()!!
        assertTrue(progress.isFinished)
        assertEquals(
            "3 ready, 1 with no episodes, 5 need attention, 2 duplicates, 1 already in your list, 1 without a web address in the file", progress.counts
        )
        assertEquals(13, progress.run { ready + empty.size + attention.size + merged.size + known + noAddress.size + removed })
        assertEquals(1, progress.moved)
        assertEquals(
            listOf("closed" to FeedProblem.CLOSED, "missing" to FeedProblem.NOT_FOUND, "webpage" to FeedProblem.NOT_FOUND, "refused" to FeedProblem.REFUSED, "busy" to null).toSet(),
            progress.attention.map { it.feed.url.substringAfterLast('/') to it.feed.problem }.toSet()
        )
        assertEquals("the same podcast is there once", 1, feedDao.getAllFeedsList().count { it.url == url("/target") })
        progress.merged.forEach { assertTrue(it, "Imported" in it) }
        (progress.notes + progress.problems.map { it.reason }).forEach { assertFalse(it, "127.0.0.1:" in it || "http" in it) }

        // A podcast that comes back, and one that the user removes
        bed.feeds.deleteFeed(progress.attention.single { it.feed.problem == FeedProblem.CLOSED }.feed.id, deleteDownloads = true)
        serve("/empty", "9")
        update(progress.empty.single().feed.id)
        assertEquals("4 ready, 4 need attention, 2 duplicates, 1 already in your list, 1 without a web address in the file, 1 removed", progress()!!.counts)
    }

    @Test
    fun theResult_waitsForTheUserAndCanBeOpenedAgain() = runBlocking {
        fun status() = ImportStatus(bed.db.importDao(), feedDao, bed.settings)
        assertNull(status().progress.first())
        bed.feeds.importFromOpml(opml("/closed")).getOrThrow()
        status().set(ImportNotice.NEW)
        update(feedDao.getAllFeedsList().single().id)
        assertEquals(ImportNotice.NEW to "1 needs attention", status().notice.first() to status().progress.first()!!.counts)
        status().markSeen()
        assertEquals(ImportNotice.SEEN, status().notice.first())
        status().set(ImportNotice.CLOSED)
        status().markSeen()
        assertEquals(ImportNotice.CLOSED, status().notice.first())
        assertEquals("1 needs attention", status().progress.first()!!.counts)
        // A file with nothing new does not replace it
        bed.feeds.importFromOpml(opml("/closed")).getOrThrow()
        assertEquals("1 needs attention", status().progress.first()!!.counts)
    }

    @Test
    fun aPodcastThatWorked_isGoneAfterAWeekAndComesBack() = runBlocking {
        val day = 86_400_000L
        val now = System.currentTimeMillis()
        serve("/webpage", "1")
        val id = add("/webpage")
        assertNull(update(id)!!.problem)
        bed.server.pages.remove("/webpage")
        assertNull(update(id, now = now)!!.problem)
        assertNull(update(id, now = now + 6 * day)!!.problem)
        assertEquals(FeedProblem.NOT_FOUND, update(id, now = now + 7 * day)!!.problem)
        serve("/webpage", "1", "2")
        update(id)!!.run { assertEquals(listOf(null, null, null, null), listOf(problem, failingSince, problemCheckedAt, lastUpdateError)) }
        bed.server.pages.remove("/webpage")
        assertEquals("by hand", FeedProblem.NOT_FOUND, update(id, isByHand = true)!!.problem)
        serve("/webpage")
        assertEquals(FeedProblem.NO_EPISODES, update(id)!!.problem)
        assertEquals("the episodes stay", 2, bed.episodes.getEpisodesForFeedList(id).size)
    }

    @Test
    fun aDeadPodcast_keepsItsDownloads_andRemovingItKeepsTheProtectedOnes() = runBlocking {
        val feedId = bed.addFeed(FeedEntity(url = url("/closed"), title = "Show", lastUpdated = 1))
        val ids = (1..3).map { n -> bed.addEpisode(feedId, n) }
        ids.forEach {
            bed.downloads.enqueueDownload(it, mobileAllowed = true)
            bed.awaitSystemDownload(bed.episode(it).downloadId!!)
        }
        bed.downloads.recordFinishedDownloads()
        bed.db.openHelper.writableDatabase.execSQL("UPDATE episodes SET isProtected = 1 WHERE id = ${ids[0]}")
        bed.db.openHelper.writableDatabase.execSQL("UPDATE episodes SET isManualDownload = 0")
        bed.settings.edit { it[AppSettings.GLOBAL_MAX_KEEP] = 1 }

        assertEquals(FeedProblem.CLOSED, update(feedId)!!.problem)
        assertEquals("cleanup leaves them alone", 0, bed.downloads.runGlobalRetentionCleanup())
        val files = ids.map { File(bed.episode(it).localFilePath!!) }
        ids.forEach { assertEquals(DownloadStateEnum.DOWNLOADED, bed.episode(it).downloadState) }
        assertTrue(files.all { it.exists() })

        assertEquals(1, bed.feeds.countProtectedDownloads(feedId))
        bed.feeds.deleteFeed(feedId, deleteDownloads = true)
        assertNull(feedDao.getFeedById(feedId))
        assertEquals(listOf(true, false, false), files.map { it.exists() })
        bed.folder(feedId).setLastModified(System.currentTimeMillis() - 3 * 86_400_000L)
        bed.downloads.runGlobalRetentionCleanup()
        assertTrue("the protected file stays for good", files[0].exists())
        assertTrue(bed.folder(feedId).deleteRecursively())
    }
}
