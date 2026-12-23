package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.repository.DownloadProgress.Stage
import org.junit.Assert.assertEquals
import org.junit.Test

class StalledDownloadsTest {

    private val stalled = StalledDownloads(checks = 2)

    private fun check(stage: Stage, bytes: Long) = stalled.check(mapOf(7L to DownloadProgress(stage, bytes))).stalled.isNotEmpty()

    @Test
    fun noNewBytes_whileAndroidTriesAgain_isStalled() {
        assertEquals(listOf(false, false, true), listOf(check(Stage.RUNNING, 5), check(Stage.RETRYING, 5), check(Stage.RUNNING, 5)))
    }

    @Test
    fun anyNewByteStartsTheCountAgain() {
        assertEquals(listOf(false, false, false, false), listOf(5L, 5L, 6L, 6L).map { check(Stage.RUNNING, it) })
    }

    @Test
    fun withoutData_aDownloadGivesWay_onlyWhenAnotherOneWaits() {
        fun checksUntilItGivesWay(bytes: Long, stage: Stage, othersWait: Boolean, other: Stage = Stage.RUNNING): Int? {
            val rules = StalledDownloads(checks = 20, checksWhenOthersWait = 2)
            return (0..15).firstOrNull { n ->
                val progress = mapOf(7L to DownloadProgress(stage, bytes), 8L to DownloadProgress(other, n.toLong()))
                7L in rules.check(progress, othersWait).givesWay
            }
        }
        assertEquals(2, checksUntilItGivesWay(0, Stage.RUNNING, othersWait = true))
        assertEquals(2, checksUntilItGivesWay(0, Stage.RUNNING, othersWait = false, other = Stage.WAITING))
        assertEquals("halfway through the file", 8, checksUntilItGivesWay(5, Stage.RUNNING, othersWait = true))
        assertEquals(null, checksUntilItGivesWay(0, Stage.RUNNING, othersWait = false))
        assertEquals("takes no place", null, checksUntilItGivesWay(0, Stage.RETRYING, othersWait = true))
    }

    @Test
    fun aDownloadThatWaitsForWifiOrItsTurn_isNeverStalled() {
        for (stage in listOf(Stage.WAITING, Stage.WAITING_FOR_WIFI, Stage.WAITING_FOR_NETWORK)) {
            assertEquals(List(5) { false }, List(5) { check(stage, 0) })
        }
    }
}
