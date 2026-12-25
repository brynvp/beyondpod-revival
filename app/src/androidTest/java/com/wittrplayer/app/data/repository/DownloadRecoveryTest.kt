package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.network.Connection
import com.wittrplayer.app.data.repository.DownloadProgress.Stage
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.service.FailureReasons
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Downloads go on after the connection was gone, the phone changed networks or the app was ended. */
class DownloadRecoveryTest {

    private val bed = DownloadTestBed()

    @After
    fun close() = bed.close()

    private suspend fun stage() = bed.downloads.getActiveDownloads().first().singleOrNull()?.progress?.stage

    private suspend fun awaitStage(stage: Stage) = withTimeout(10_000) { while (stage() != stage) delay(20) }

    private suspend fun awaitBytes(path: String, count: Int) = withTimeout(15_000) { while ((bed.server.sent[path] ?: 0) < count) delay(10) }

    private suspend fun awaitDownloaded(id: Long) = withTimeout(30_000) {
        while (bed.episode(id).downloadState != DownloadStateEnum.DOWNLOADED) {
            assertEquals(null, bed.episode(id).downloadError)
            delay(20)
        }
        assertArrayEquals(TestServer.AUDIO, File(bed.episode(id).localFilePath!!).readBytes())
        assertFalse(bed.part(id).exists())
    }

    /** Runs the downloads during [block]. */
    private fun running(block: suspend CoroutineScope.() -> Unit) = runBlocking {
        val run = launch(Dispatchers.IO) { bed.runner.run() }
        block()
        run.cancelAndJoin()
    }

    private suspend fun start(path: String, mobileAllowed: Boolean = false): Long {
        val id = bed.addEpisode(bed.addFeed(), 1, path)
        bed.downloads.enqueueDownload(id, mobileAllowed)
        return id
    }

    @Test
    fun whenTheInternetComesBack_itGoesOnWhereItWas_orStartsAgainCleanly() {
        for (mark in listOf("\"v1\"", null)) running {
            val path = "/drip-$mark.mp3".replace("\"", "")
            if (mark != null) bed.server.marks[path] = mark
            val isManual = mark != null
            val feed = bed.addFeed()
            val id = bed.addEpisode(feed, if (isManual) 1 else 2, path)   // the newest one, in case it is the same podcast
            if (isManual) bed.downloads.enqueueDownload(id) else bed.downloads.autoDownloadNewEpisodes(feed)
            awaitBytes(path, 20_000)
            bed.networks.become(Connection.UNMETERED, hasInternet = false)   // the router is still there
            bed.server.isDown = true
            awaitStage(Stage.WAITING_FOR_NETWORK)
            delay(2_000)
            assertEquals("waiting is no failure", DownloadStateEnum.DOWNLOADING, bed.episode(id).downloadState)
            // Android can be wrong about the internet, so every download gets one try on such a network. The app does nothing more by itself.
            val tries = 2
            assertEquals(tries, bed.requests(path).size)
            assertEquals(0, bed.episode(id).downloadAttempts)
            assertNull(bed.episode(id).localFilePath)

            bed.server.isDown = false
            bed.networks.become(Connection.UNMETERED)
            awaitDownloaded(id)
            assertEquals(tries + 1, bed.requests(path).size)
            val sent = bed.server.sent[path]!!
            if (mark != null) assertTrue("$sent", sent < 75_000) else assertTrue("$sent", sent > 80_000)
        }
    }

    @Test
    fun aConnectionThatBreaksOnce_isTriedAgainSoon() = running {
        bed.runner.firstRetryMs = 1_500
        bed.server.marks["/cutonce.mp3"] = "\"v1\""
        val id = start("/cutonce.mp3")
        awaitStage(Stage.RETRYING)
        assertEquals(1, bed.episode(id).downloadAttempts)
        awaitDownloaded(id)
        assertEquals("only the rest came the second time", 65_536, bed.server.sent["/cutonce.mp3"])
    }

    @Test
    fun aServerThatAlwaysCutsTheFileShort_failsInTheEnd_andIsLeftAlone() = running {
        bed.runner.firstRetryMs = 50
        val id = start("/cut.mp3")
        withTimeout(20_000) { while (bed.episode(id).downloadState != DownloadStateEnum.FAILED) delay(20) }
        assertEquals(FailureReasons.CONNECTION_LOST, bed.episode(id).downloadError)
        assertEquals(5, bed.server.requests.size)
        assertFalse(bed.folder(bed.episode(id).feedId).exists())
        delay(2_000)
        assertEquals(5, bed.server.requests.size)
        // The next update of the podcast tries it once more, and says nothing new
        bed.downloads.autoDownloadNewEpisodes(bed.episode(id).feedId)
        assertEquals(DownloadStateEnum.DOWNLOADING, bed.episode(id).downloadState)
    }

    @Test
    fun fromWifiToMobile_withWifiOnly_itPausesAndGoesOnLater() = running {
        bed.server.marks["/drip1.mp3"] = "\"v1\""
        val id = start("/drip1.mp3")
        awaitBytes("/drip1.mp3", 10_000)
        bed.networks.become(Connection.METERED)
        awaitStage(Stage.WAITING_FOR_WIFI)
        val sent = bed.server.sent["/drip1.mp3"]!!
        delay(1_500)
        assertTrue("nothing comes over mobile data", bed.server.sent["/drip1.mp3"]!! <= sent + 2_048)
        assertEquals(1, bed.server.requests.size)
        bed.networks.become(Connection.UNMETERED)
        awaitDownloaded(id)
    }

    @Test
    fun fromWifiToMobile_withoutWifiOnly_orWithTheUsersWord_itGoesOn() {
        for (isApproved in listOf(false, true)) running {
            bed.settings.edit { it[AppSettings.DOWNLOAD_ON_WIFI_ONLY] = isApproved }
            val path = "/drip-$isApproved.mp3"
            val id = bed.addEpisode(bed.addFeed(), if (isApproved) 1 else 2, path)
            bed.downloads.enqueueDownload(id, mobileAllowed = isApproved)
            awaitBytes(path, 10_000)
            bed.networks.become(Connection.METERED)
            awaitDownloaded(id)
            bed.networks.become(Connection.UNMETERED)
        }
    }

    /** The word of the user is in the database, so it also counts after a restart. */
    @Test
    fun afterARestartOfTheApp_itGoesOn_alsoOverMobileData() = runBlocking {
        bed.server.marks["/drip1.mp3"] = "\"v1\""
        bed.networks.become(Connection.METERED)
        val id = start("/drip1.mp3", mobileAllowed = true)
        val first = launch(Dispatchers.IO) { bed.runner.run() }
        awaitBytes("/drip1.mp3", 20_000)
        withTimeout(3_000) { first.cancelAndJoin() }
        assertEquals("a pause is no failure", DownloadStateEnum.DOWNLOADING, bed.episode(id).downloadState)
        assertTrue(bed.part(id).length() > 10_000)

        val next = bed.newRunner()
        next.tidy()
        withTimeout(20_000) { next.runUntil { !it.isBusy } }
        awaitDownloaded(id)
        assertEquals(2, bed.server.requests.size)
        assertTrue(bed.server.sent["/drip1.mp3"]!! < 75_000)
    }

    /**
     * Many podcasts put other advertisements in every download, so the second answer can be another file. The rest of it must
     * never be added to what was there: the episode would break in the middle.
     */
    @Test
    fun afterARestart_aFileThatChangedOnTheServer_isFetchedAgainFromTheStart() = runBlocking {
        val other = kotlin.random.Random(2).nextBytes(70_000)
        bed.server.marks["/drip1.mp3"] = "\"v1\""
        val id = start("/drip1.mp3")
        val first = launch(Dispatchers.IO) { bed.runner.run() }
        awaitBytes("/drip1.mp3", 20_000)
        withTimeout(3_000) { first.cancelAndJoin() }
        assertTrue(bed.part(id).length() > 10_000)
        delay(1_000)   // the server notices a little later that nobody listens
        val sentBefore = bed.server.sent["/drip1.mp3"]!!

        bed.server.audio["/drip1.mp3"] = other
        bed.server.marks["/drip1.mp3"] = "\"v2\""
        val next = bed.newRunner()
        withTimeout(30_000) { next.runUntil { !it.isBusy } }
        assertEquals(DownloadStateEnum.DOWNLOADED, bed.episode(id).downloadState)
        assertArrayEquals("the new file, whole, and nothing of the old one", other, File(bed.episode(id).localFilePath!!).readBytes())
        assertEquals("all of it was sent again", sentBefore + other.size, bed.server.sent["/drip1.mp3"])
        assertTrue("the app asked for the rest, and only if it is the same file", bed.server.ifRanges.contains("\"v1\""))
        assertFalse(bed.part(id).exists())
    }

    /** The same without any mark from the server: nothing says that it is the same file. */
    @Test
    fun afterARestart_withoutAMarkFromTheServer_itStartsAgain() = runBlocking {
        val id = start("/drip2.mp3")
        val first = launch(Dispatchers.IO) { bed.runner.run() }
        awaitBytes("/drip2.mp3", 20_000)
        withTimeout(3_000) { first.cancelAndJoin() }
        delay(1_000)
        val sentBefore = bed.server.sent["/drip2.mp3"]!!
        val next = bed.newRunner()
        withTimeout(30_000) { next.runUntil { !it.isBusy } }
        awaitDownloaded(id)
        assertEquals(sentBefore + TestServer.AUDIO.size, bed.server.sent["/drip2.mp3"])
        assertTrue("no rest was asked for", bed.server.ranges.isEmpty())
    }

    /** A network that Android could not check, behind an ad-blocking DNS server for example, can work all the same. */
    @Test
    fun onANetworkThatAndroidCouldNotCheck_anAutomaticDownloadIsTriedOnce() = running {
        bed.networks.become(Connection.UNMETERED, hasInternet = false)
        val feed = bed.addFeed()
        val id = bed.addEpisode(feed, 1)
        bed.downloads.autoDownloadNewEpisodes(feed)
        awaitDownloaded(id)

        // And where it does not work, once and no more
        bed.server.isDown = true
        val second = bed.addEpisode(feed, 2)
        bed.downloads.autoDownloadNewEpisodes(feed)
        awaitStage(Stage.WAITING_FOR_NETWORK)
        delay(2_000)
        assertEquals(1, bed.requests("/2.mp3").size)
        assertEquals(DownloadStateEnum.DOWNLOADING, bed.episode(second).downloadState)
    }

    @Test
    fun withoutRoomForOne_theOthersGoOn() = runBlocking {
        val feed = bed.addFeed()
        val huge = bed.addEpisode(feed, 1, "/huge.mp3")
        val small = bed.addEpisode(feed, 2)
        listOf(huge, small).forEach { bed.downloads.enqueueDownload(it) }
        bed.finishDownloads()
        assertEquals(FailureReasons.NO_SPACE, bed.episode(huge).downloadError)
        assertFalse(bed.part(huge).exists())
        assertEquals(DownloadStateEnum.DOWNLOADED, bed.episode(small).downloadState)
    }

    @Test
    fun aPauseAndACancelledDownload_doNotMixUp() = running {
        val id = start("/drip1.mp3")
        awaitBytes("/drip1.mp3", 5_000)
        bed.networks.become(Connection.METERED)
        awaitStage(Stage.WAITING_FOR_WIFI)
        bed.downloads.cancelDownload(id)
        bed.networks.become(Connection.UNMETERED)
        delay(1_000)
        assertEquals(1, bed.server.requests.size)
        assertEquals(emptyList<ActiveDownload>(), bed.downloads.getActiveDownloads().first())
        assertFalse(bed.part(id).exists())
    }
}
