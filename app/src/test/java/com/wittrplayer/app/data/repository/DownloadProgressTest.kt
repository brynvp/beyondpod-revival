package com.wittrplayer.app.data.repository

import android.app.DownloadManager
import com.wittrplayer.app.data.repository.DownloadProgress.Stage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class DownloadProgressTest {

    private fun stage(status: Int, reason: Int = 0) = DownloadProgress.of(status, reason, 0, -1).stage

    @Test
    fun `says what a paused download waits for`() {
        assertEquals(Stage.WAITING, stage(DownloadManager.STATUS_PENDING))
        assertEquals(Stage.RUNNING, stage(DownloadManager.STATUS_RUNNING))
        assertEquals(Stage.WAITING_FOR_WIFI, stage(DownloadManager.STATUS_PAUSED, DownloadManager.PAUSED_QUEUED_FOR_WIFI))
        assertEquals(Stage.WAITING_FOR_NETWORK, stage(DownloadManager.STATUS_PAUSED, DownloadManager.PAUSED_WAITING_FOR_NETWORK))
        assertEquals(Stage.RETRYING, stage(DownloadManager.STATUS_PAUSED, DownloadManager.PAUSED_WAITING_TO_RETRY))
        assertEquals(Stage.FINISHING, stage(DownloadManager.STATUS_SUCCESSFUL))
    }

    @Test
    fun `shows a size only when it is known`() {
        Locale.setDefault(Locale.UK)
        val running = DownloadManager.STATUS_RUNNING
        val half = DownloadProgress.of(running, 0, 20_000_000, 40_000_000)
        assertEquals(0.5f, half.fraction)
        assertEquals("Downloading, 20.0 of 40.0 MB", half.text)
        val unknown = DownloadProgress.of(running, 0, 20_000_000, -1)
        assertNull(unknown.fraction)
        assertEquals("Downloading, 20.0 MB", unknown.text)
        assertEquals("Downloading", DownloadProgress.of(running, 0, 0, -1).text)
    }
}
