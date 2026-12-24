package com.wittrplayer.app.data.repository

import android.app.DownloadManager
import android.net.Uri
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** The first start after an update from a version that used Android's DownloadManager. */
class SystemDownloadsTest {

    private val bed = DownloadTestBed()
    private val manager = bed.context.getSystemService(DownloadManager::class.java)
    private val marker = File(bed.context.cacheDir, "own_downloads_test")
    private var feed = 0L

    @Before
    fun asBeforeTheUpdate() = runBlocking {
        // The app itself takes over at its first start, and would remove the downloads of this test
        withTimeout(30_000) { while (!File(bed.context.noBackupFilesDir, "own_downloads").exists()) delay(50) }
        marker.delete()
        bed.systemDownloads.marker = marker
        feed = bed.addFeed()
    }

    @After
    fun close() {
        all().let { if (it.isNotEmpty()) manager.remove(*it.keys.toLongArray()) }
        bed.folder(feed).deleteRecursively()
        marker.delete()
        bed.close()
    }

    /** The downloads of this test in the system, with their status. */
    private fun all(): Map<Long, Int> = manager.query(DownloadManager.Query()).use { c ->
        buildMap {
            while (c.moveToNext()) if (c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)).startsWith("Test episode"))
                put(c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)), c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)))
        }
    }

    /** What the old version did for each download. */
    private suspend fun enqueue(n: Int, path: String, isKnown: Boolean = true, existing: String? = null): Pair<Long, Long> {
        val id = bed.addEpisode(feed, n, path)
        val file = File(bed.folder(feed).apply { mkdirs() }, PodcastFolders.fileName("Test episode $n", id, "mp3"))
        existing?.let(file::writeText)
        val dmId = manager.enqueue(DownloadManager.Request(Uri.parse(bed.server.url(path) + "#wittrplayer-episode-$id"))
            .setTitle("Test episode $n").setDestinationUri(Uri.fromFile(file)))
        bed.db.openHelper.writableDatabase.execSQL(
            "UPDATE episodes SET downloadState = 'DOWNLOADING', isManualDownload = 1, downloadId = ${if (isKnown) dmId else "NULL"} WHERE id = $id"
        )
        return id to dmId
    }

    @Test
    fun finishedDownloadsStay_andUnfinishedOnesStartAgainOnce() = runBlocking {
        val (done, doneDm) = enqueue(1, "/1.mp3")
        withTimeout(60_000) { while (all()[doneDm] != DownloadManager.STATUS_SUCCESSFUL) delay(100) }
        val unfinished = listOf(enqueue(2, "/stall2.mp3").first, enqueue(3, "/3-slow.mp3").first, enqueue(4, "/slow4.mp3", isKnown = false).first)

        bed.downloads.continueDownloads()
        val file = File(bed.episode(done).localFilePath!!)
        assertEquals(DownloadStateEnum.DOWNLOADED, bed.episode(done).downloadState)
        assertArrayEquals(TestServer.AUDIO, file.readBytes())
        assertEquals("only the finished one is left there", setOf(doneDm), all().keys)
        assertEquals("no partial files", listOf(file.name), bed.folder(feed).list()!!.toList())
        for (id in unfinished) {
            assertEquals(DownloadStateEnum.DOWNLOADING, bed.episode(id).downloadState)
            assertNull(bed.episode(id).downloadId)
            bed.db.openHelper.writableDatabase.execSQL("UPDATE episodes SET url = '${bed.server.url("/again$id.mp3")}' WHERE id = $id")
        }

        repeat(2) { bed.downloads.continueDownloads() }   // later starts change nothing
        bed.finishDownloads()
        for (id in unfinished) {
            assertEquals(DownloadStateEnum.DOWNLOADED, bed.episode(id).downloadState)
            assertEquals(1, bed.requests("/again$id.mp3").size)
        }
        assertEquals("one file for each", 4, bed.folder(feed).list()!!.size)
        assertTrue(file.exists())
    }

    /** Android sometimes starts a download once more while it is being removed. That happened on CI, with Android 11. */
    @Test
    fun aFileThatAndroidCreatesAgain_isDeleted_butNeverTheFileOfAnEpisode() = runBlocking {
        val (again, againDm) = enqueue(1, "/stall1.mp3")
        val (stored, _) = enqueue(2, "/stall2.mp3", isKnown = false, existing = "complete")
        val folder = bed.folder(feed)
        val partial = File(folder, PodcastFolders.fileName("Test episode 1", again, "mp3"))
        val complete = File(folder, PodcastFolders.fileName("Test episode 2", stored, "mp3"))
        bed.db.openHelper.writableDatabase.execSQL("UPDATE episodes SET downloadState = 'DOWNLOADED', localFilePath = '${complete.path}' WHERE id = $stored")

        val android = launch(Dispatchers.IO) {
            while (againDm in all()) delay(1)
            delay(50)   // after Android deleted it
            partial.writeText("created again")
        }
        bed.downloads.continueDownloads()
        withTimeout(10_000) { android.join() }
        assertFalse("the partial file is gone", partial.exists())
        assertEquals("the file of an episode stays", "complete", complete.readText())
        assertEquals(DownloadStateEnum.DOWNLOADING, bed.episode(again).downloadState)
    }
}
