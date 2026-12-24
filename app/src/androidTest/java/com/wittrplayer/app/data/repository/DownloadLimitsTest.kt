package com.wittrplayer.app.data.repository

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

/** "Keep at most" and "Delete episodes older than" together, with real downloads: a download has to be within both. */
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
            val running = all().filter { it.downloadState == DownloadStateEnum.DOWNLOADING }.mapNotNull { it.downloadId }
            if (running.isEmpty()) return
            running.forEach { bed.awaitSystemDownload(it) }
            bed.downloads.recordFinishedDownloads()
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
