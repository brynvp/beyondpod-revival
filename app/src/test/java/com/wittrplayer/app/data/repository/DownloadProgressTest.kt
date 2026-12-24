package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.repository.DownloadProgress.Stage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class DownloadProgressTest {

    @Test
    fun `shows a size only when it is known`() {
        Locale.setDefault(Locale.UK)
        val half = DownloadProgress(Stage.RUNNING, 20_000_000, 40_000_000)
        assertEquals(0.5f, half.fraction)
        assertEquals("Downloading, 20.0 of 40.0 MB", half.text)
        val unknown = DownloadProgress(Stage.RUNNING, 20_000_000)
        assertNull(unknown.fraction)
        assertEquals("Downloading, 20.0 MB", unknown.text)
        assertEquals("Downloading", DownloadProgress(Stage.RUNNING).text)
    }
}
