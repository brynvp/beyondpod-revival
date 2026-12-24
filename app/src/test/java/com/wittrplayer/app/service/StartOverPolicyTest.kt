package com.wittrplayer.app.service

import org.junit.Assert.assertEquals
import org.junit.Test

class StartOverPolicyTest {

    private val hour = 3_600_000L

    private fun startsOver(
        isPlayed: Boolean = true, keepPosition: Boolean = false, isPlayingNow: Boolean = false, isContinuing: Boolean = false,
        position: Long = hour * 95 / 100, duration: Long = hour
    ) = StartOverPolicy.startsOver(isPlayed, keepPosition, isPlayingNow, isContinuing, position, duration)

    @Test
    fun `a played episode that is tapped starts again`() {
        assertEquals(true, startsOver())
        assertEquals(true, startsOver(position = 0))
        assertEquals(true, startsOver(position = hour))
    }

    @Test
    fun `an episode that is not played, plays now or has to keep its place never does`() {
        assertEquals(false, startsOver(isPlayed = false))
        assertEquals(false, startsOver(isPlayingNow = true))
        assertEquals(false, startsOver(keepPosition = true))
        assertEquals(false, startsOver(keepPosition = true, isContinuing = true, position = hour))
    }

    @Test
    fun `a play button with nothing loaded continues an episode that was paused in its last tenth`() {
        assertEquals(false, startsOver(isContinuing = true))
        assertEquals(false, startsOver(isContinuing = true, position = hour - 5_000))
    }

    @Test
    fun `but one that reached its end starts again`() {
        assertEquals(true, startsOver(isContinuing = true, position = hour))
        assertEquals(true, startsOver(isContinuing = true, position = hour - 1_000))
        assertEquals(true, startsOver(isContinuing = true, position = 0))
        assertEquals("its length is not known", true, startsOver(isContinuing = true, position = 5_000, duration = 0))
    }
}
