package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.repository.DownloadProgress.Stage
import org.junit.Assert.assertEquals
import org.junit.Test

class StalledDownloadsTest {

    private val stalled = StalledDownloads(checks = 2)

    private fun check(stage: Stage, bytes: Long) = stalled.check(mapOf(7L to DownloadProgress(stage, bytes))).isNotEmpty()

    @Test
    fun noNewBytes_whileAndroidTriesAgain_isStalled() {
        assertEquals(listOf(false, false, true), listOf(check(Stage.RUNNING, 5), check(Stage.RETRYING, 5), check(Stage.RUNNING, 5)))
    }

    @Test
    fun anyNewByteStartsTheCountAgain() {
        assertEquals(listOf(false, false, false, false), listOf(5L, 5L, 6L, 6L).map { check(Stage.RUNNING, it) })
    }

    @Test
    fun aDownloadThatWaitsForWifiOrItsTurn_isNeverStalled() {
        for (stage in listOf(Stage.WAITING, Stage.WAITING_FOR_WIFI, Stage.WAITING_FOR_NETWORK)) {
            assertEquals(List(5) { false }, List(5) { check(stage, 0) })
        }
    }
}
