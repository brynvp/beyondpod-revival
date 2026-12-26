package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.QueueSnapshotEntity
import com.wittrplayer.app.data.local.entity.QueueSnapshotItemEntity
import com.wittrplayer.app.service.FailureReasons
import androidx.datastore.preferences.core.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.settings.AppSettings
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** "Downloads to keep per podcast" and "Delete episodes older than" together, with real downloads: a download has to be within both. */
@RunWith(AndroidJUnit4::class)
class DownloadLimitsTest {

    private val bed = DownloadTestBed()
    private var feedId = 0L

    /** How old each episode is, in days. Episode 1 is the first of these. */
    private val ages = listOf(1, 20, 40, 60, 80, 100, 200, 300)

    @Before
    fun fill() = runBlocking {
        bed.settings.edit { it[AppSettings.GLOBAL_MAX_KEEP] = 20; it[AppSettings.GLOBAL_DELETE_OLDER_THAN_DAYS] = 90; it[AppSettings.GLOBAL_DOWNLOAD_COUNT] = 20 }
        feedId = bed.addFeed()
        bed.episodes.insertEpisodes(ages.mapIndexed { i, days ->
            EpisodeEntity(
                feedId = feedId, guid = "g${i + 1}", title = "Test episode ${i + 1}", url = bed.server.url("/${i + 1}.mp3"),
                pubDate = System.currentTimeMillis() - days * 86_400_000L
            )
        })
        Unit
    }

    @After
    fun close() {
        bed.folder(feedId).deleteRecursively()
        bed.close()
    }

    private suspend fun all() = bed.episodes.getEpisodesForFeedList(feedId).sortedBy { it.guid }
    private suspend fun downloaded() = all().filter { it.downloadState == DownloadStateEnum.DOWNLOADED }.map { it.guid }
    private fun fetched() = bed.server.requests.filter { it.startsWith("GET") }.map { "g" + it.substringAfter("/").substringBefore(".mp3") }.distinct().sorted()

    /** What happens with a feed update and after each download, until nothing is left to do. */
    private suspend fun updateUntilDone() {
        repeat(ages.size) {
            bed.downloads.autoDownloadNewEpisodes(feedId, mobileAllowed = true)
            if (all().none { it.downloadState == DownloadStateEnum.DOWNLOADING }) return
            bed.finishDownloads()
        }
        error("Still downloading after ${ages.size} rounds")
    }

    private suspend fun store(n: Int, isProtected: Boolean = false): File {
        val file = File(bed.folder(feedId).apply { mkdirs() }, "$n.mp3").apply { writeText("audio") }
        bed.episodes.upsertEpisode(all()[n - 1].copy(downloadState = DownloadStateEnum.DOWNLOADED, localFilePath = file.path, isProtected = isProtected))
        return file
    }

    @Test
    fun ageWins_andWhatIsTooOldIsNeverFetched() = runBlocking {
        val old = store(6)
        val protected = store(8, isProtected = true)
        updateUntilDone()
        val expected = listOf("g1", "g2", "g3", "g4", "g5")
        assertEquals(expected + "g8", downloaded())   // fewer than 20
        assertEquals(expected, fetched())
        assertFalse(old.exists())
        assertTrue(protected.exists())

        val requests = bed.server.requests.size
        repeat(3) { updateUntilDone(); bed.downloads.runGlobalRetentionCleanup() }
        assertEquals(requests, bed.server.requests.size)
        assertEquals(expected + "g8", downloaded())
    }

    @Test
    fun theKeepLimitOfAFeed_worksTogetherWithTheGlobalAgeLimit_andTheOtherWayRound() = runBlocking {
        val feed = bed.db.feedDao().getFeedById(feedId)!!
        bed.db.feedDao().writeFeed(feed.copy(maxEpisodesToKeep = 2))
        updateUntilDone()
        assertEquals(listOf("g1", "g2"), downloaded())

        bed.db.feedDao().writeFeed(feed.copy(maxTrackAgeDays = 30, maxEpisodesToKeep = null))
        store(3)
        updateUntilDone()
        assertEquals(listOf("g1", "g2"), downloaded())
        assertEquals(DownloadStateEnum.DELETED, all()[2].downloadState)
    }

    /** "Keep at most 5" for a podcast whose feed lists only its latest 3 episodes: the two older downloads are within the limit. */
    @Test
    fun aShortFeed_keepsAsManyDownloadsAsTheLimitSays() = runBlocking {
        bed.settings.edit { it[AppSettings.GLOBAL_MAX_KEEP] = 5 }
        (1..5).forEach { store(it) }
        all().drop(3).forEach { bed.episodes.upsertEpisode(it.copy(isArchived = true)) }   // the feed has 1, 2 and 3 now
        updateUntilDone()
        assertEquals(listOf("g1", "g2", "g3", "g4", "g5"), downloaded())

        bed.settings.edit { it[AppSettings.GLOBAL_MAX_KEEP] = 4 }
        updateUntilDone()
        assertEquals("the oldest goes first", listOf("g1", "g2", "g3", "g4"), downloaded())
        assertEquals("and nothing was fetched for it", emptyList<String>(), fetched())
    }

    /** While the phone had no Wi-Fi, two newer episodes came. The two that waited are no longer wanted. */
    @Test
    fun anAutomaticDownloadThatStillWaits_isGivenUpWhenNewerEpisodesTakeItsPlace() = runBlocking {
        bed.settings.edit { it[AppSettings.GLOBAL_DOWNLOAD_COUNT] = 2 }
        bed.downloads.autoDownloadNewEpisodes(feedId, mobileAllowed = true)
        val waiting = all().take(2)
        assertTrue(waiting.all { it.downloadState == DownloadStateEnum.DOWNLOADING })
        bed.episodes.insertEpisodes(listOf(91, 92).map { n ->
            EpisodeEntity(feedId = feedId, guid = "g$n", title = "Test episode $n", url = bed.server.url("/$n.mp3"), pubDate = System.currentTimeMillis() - n)
        })
        updateUntilDone()
        assertEquals(listOf("g91", "g92"), downloaded())
        assertEquals(listOf("g91", "g92"), fetched())
        assertTrue(waiting.all { bed.episode(it.id).run { downloadState == DownloadStateEnum.NOT_DOWNLOADED && downloadError == null } })
    }

    /** What the user asked for is never given up for being old, and stays theirs. */
    @Test
    fun aDownloadOfTheUserThatWaits_isNotGivenUp() = runBlocking {
        bed.settings.edit { it[AppSettings.GLOBAL_DOWNLOAD_COUNT] = 1 }
        val old = all()[4].id
        bed.downloads.enqueueDownload(old, mobileAllowed = true)
        updateUntilDone()
        assertEquals(listOf("g1", "g5"), downloaded())
    }

    /** An episode that waits in Up next stays on the phone while it is there, also beyond a limit. That is not isProtected. */
    @Test
    fun anEpisodeThatWaitsInUpNext_isNotCleanedUp_untilItLeaves() = runBlocking {
        bed.settings.edit { it[AppSettings.GLOBAL_MAX_KEEP] = 2; it[AppSettings.GLOBAL_DOWNLOAD_COUNT] = 2 }
        val files = (1..4).map { store(it) }
        val ids = all().map { it.id }
        val queue = bed.db.queueSnapshotDao()
        // 4 plays now (as far as the queue knows), 3 comes after it
        queue.replaceActiveSnapshot(QueueSnapshotEntity(), listOf(ids[3], ids[2]).mapIndexed { i, id -> QueueSnapshotItemEntity(snapshotId = 0, episodeId = id, position = i) })
        assertEquals("the question before a cleanup counts the same", 1, bed.downloads.previewGlobalRetentionCleanup().downloads)
        updateUntilDone()
        assertEquals(listOf("g1", "g2", "g3"), downloaded())
        assertTrue(files[2].exists())
        assertFalse("not protected by the user, so nothing else changes for it", bed.episode(ids[2]).isProtected)
        bed.downloads.runGlobalRetentionCleanup()
        assertEquals(listOf("g1", "g2", "g3"), downloaded())

        queue.removeAfterCurrent()
        updateUntilDone()
        assertEquals(listOf("g1", "g2"), downloaded())
        assertFalse(files[2].exists())
    }

    /** A server that is gone for good is not asked at every update, for ever. */
    @Test
    fun aFailedDownloadOfTheUser_isTriedAgainAtTenUpdates_andThenLeftToTheUser() = runBlocking {
        bed.settings.edit { it[AppSettings.GLOBAL_DOWNLOAD_COUNT] = 0 }
        val id = bed.episodes.insertEpisodes(listOf(
            EpisodeEntity(feedId = feedId, guid = "g99", title = "Test episode 99", url = bed.server.url("/busy99.mp3"), pubDate = 1)
        )).single()
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        bed.finishDownloads()
        assertEquals(DownloadStateEnum.FAILED, bed.episode(id).downloadState)
        val perTry = bed.requests("/busy99.mp3").size
        repeat(13) {
            bed.downloads.autoDownloadNewEpisodes(feedId)
            bed.finishDownloads()
        }
        assertEquals(11 * perTry, bed.requests("/busy99.mp3").size)
        assertEquals(DownloadStateEnum.FAILED, bed.episode(id).downloadState)
        assertTrue("the reason stays", FailureReasons.isTemporary(bed.episode(id).downloadError))

        // The user asks again: that counts from the beginning
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        bed.finishDownloads()
        bed.downloads.autoDownloadNewEpisodes(feedId)
        bed.finishDownloads()
        assertEquals(13 * perTry, bed.requests("/busy99.mp3").size)
    }

    @Test
    fun cleanupRunsBeforeTheDownloads() = runBlocking {
        store(6)
        store(7)
        val sql = bed.db.openHelper.writableDatabase
        sql.execSQL("CREATE TABLE state_log (id INTEGER PRIMARY KEY, state TEXT)")
        sql.execSQL("CREATE TRIGGER log_state AFTER UPDATE OF downloadState ON episodes BEGIN INSERT INTO state_log (state) VALUES (NEW.downloadState); END")
        bed.downloads.autoDownloadNewEpisodes(feedId, mobileAllowed = true)
        val states = sql.query("SELECT state FROM state_log ORDER BY id").use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
        assertEquals(listOf("DELETED", "DELETED", "DOWNLOADING"), states.take(3))
        assertEquals(2, states.count { it == "DELETED" })
    }
}
