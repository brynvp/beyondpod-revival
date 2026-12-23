package com.wittrplayer.app.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SleepTimerTest {

    @Test
    fun `counts down to zero and no further`() {
        val timer = SleepTimer.At(endsAt = 10_000)
        assertEquals(7_000L, timer.remaining(now = 3_000))
        assertEquals(0L, timer.remaining(now = 10_001))
    }

    @Test
    fun `five more minutes only count for a timer with a duration`() {
        assertEquals(SleepTimer.At(310_000), SleepTimer.At(10_000).extended(300_000))
        assertEquals(SleepTimer.EndOfEpisode, SleepTimer.EndOfEpisode.extended(300_000))
        assertEquals(SleepTimer.Off, SleepTimer.Off.extended(300_000))
    }

    @Test
    fun `a custom duration is a whole number of minutes up to a day`() {
        assertEquals(25, SleepTimer.parseMinutes(" 25 "))
        assertEquals(1440, SleepTimer.parseMinutes("1440"))
        listOf("", "0", "-5", "1441", "2.5", "abc", "99999999999").forEach { assertNull(it, SleepTimer.parseMinutes(it)) }
    }
}
