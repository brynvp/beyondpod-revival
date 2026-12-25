package com.wittrplayer.app.service

import com.wittrplayer.app.data.network.Connection
import com.wittrplayer.app.data.repository.DownloadProgress.Stage
import com.wittrplayer.app.data.repository.LineItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadJobsTest {

    private fun item(stage: Stage, isManual: Boolean = false, mayUseMobile: Boolean = false) = LineItem(1, stage, isManual, mayUseMobile, null)

    /** Behind an ad-blocking DNS server Android finds no internet, though downloads work. The job must still start there. */
    @Test
    fun `a job does not wait for Android's check while a download has not had its try on that network`() {
        assertTrue(DownloadJobs.needsUnprovenNetwork(hasInternet = false, Connection.UNMETERED, listOf(item(Stage.WAITING))))
        assertTrue(DownloadJobs.needsUnprovenNetwork(hasInternet = false, Connection.METERED, listOf(item(Stage.WAITING_FOR_NETWORK), item(Stage.WAITING))))
    }

    /** Or the app would be started every half minute on a network that really has no internet. */
    @Test
    fun `after that try the job waits for Android's check again`() {
        assertFalse(DownloadJobs.needsUnprovenNetwork(hasInternet = false, Connection.UNMETERED, listOf(item(Stage.WAITING_FOR_NETWORK))))
        assertFalse(DownloadJobs.needsUnprovenNetwork(hasInternet = false, Connection.METERED, listOf(item(Stage.WAITING_FOR_WIFI))))
        assertFalse(DownloadJobs.needsUnprovenNetwork(hasInternet = false, Connection.UNMETERED, emptyList()))
    }

    @Test
    fun `a checked network, or none at all, needs nothing special`() {
        assertFalse(DownloadJobs.needsUnprovenNetwork(hasInternet = true, Connection.UNMETERED, listOf(item(Stage.WAITING))))
        assertFalse(DownloadJobs.needsUnprovenNetwork(hasInternet = false, Connection.NONE, listOf(item(Stage.WAITING))))
    }

    /** Automatic downloads never count for the work that Android allows for what the user asked for. */
    @Test
    fun `the jobs for the user are for downloads of the user only`() {
        val automatic = item(Stage.WAITING, isManual = false, mayUseMobile = true)
        val own = item(Stage.WAITING, isManual = true, mayUseMobile = true)
        assertEquals(listOf(DownloadJobs.Kind.ANY), DownloadJobs.Kind.entries.filter { it.isFor(automatic) })
        assertEquals(listOf(DownloadJobs.Kind.ANY, DownloadJobs.Kind.USER), DownloadJobs.Kind.entries.filter { it.isFor(own) })
    }
}
