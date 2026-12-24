package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.repository.DownloadProgress.Stage
import org.junit.Assert.assertEquals
import org.junit.Test

class StalledDownloadsTest {

    private val stalled = StalledDownloads(checks = 2)

    private fun check(stage: Stage, bytes: Long) = stalled.check(mapOf(7L to DownloadProgress(stage, bytes))).stalled.isNotEmpty()

    @Test
    fun noNewBytes_isStalled() {
        assertEquals(listOf(false, false, true), List(3) { check(Stage.RUNNING, 5) })
    }

    @Test
    fun anyNewByteStartsTheCountAgain() {
        assertEquals(listOf(false, false, false, false), listOf(5L, 5L, 6L, 6L).map { check(Stage.RUNNING, it) })
    }

    @Test
    fun withoutData_aDownloadGivesWay_onlyWhenAnotherOneWaits() {
        fun checksUntilItGivesWay(bytes: Long, stage: Stage, othersWait: Boolean): Int? {
            val rules = StalledDownloads(checks = 20, checksWhenOthersWait = 2)
            return (0..15).firstOrNull { n ->
                val progress = mapOf(7L to DownloadProgress(stage, bytes), 8L to DownloadProgress(Stage.RUNNING, n.toLong()))
                7L in rules.check(progress, othersWait).givesWay
            }
        }
        assertEquals(2, checksUntilItGivesWay(0, Stage.RUNNING, othersWait = true))
        assertEquals("halfway through the file", 8, checksUntilItGivesWay(5, Stage.RUNNING, othersWait = true))
        assertEquals(null, checksUntilItGivesWay(0, Stage.RUNNING, othersWait = false))
        assertEquals("takes no place", null, checksUntilItGivesWay(0, Stage.RETRYING, othersWait = true))
    }

    @Test
    fun aDownloadThatStartsAnew_isCountedFromTheBeginning() {
        val rules = StalledDownloads(checks = 20, checksWhenOthersWait = 2)
        val silent = mapOf(7L to DownloadProgress(Stage.RUNNING, 0))
        assertEquals(listOf(false, false, true), List(3) { 7L in rules.check(silent, othersWait = true).givesWay })
        // It gave way and got a place again before the next check
        rules.forget(7)
        assertEquals(listOf(false, false, true), List(3) { 7L in rules.check(silent, othersWait = true).givesWay })
    }

    @Test
    fun aDownloadThatWaitsForWifiOrItsTurn_isNeverStalled() {
        for (stage in listOf(Stage.WAITING, Stage.WAITING_FOR_WIFI, Stage.WAITING_FOR_NETWORK, Stage.RETRYING)) {
            assertEquals(List(5) { false }, List(5) { check(stage, 0) })
        }
    }
}
