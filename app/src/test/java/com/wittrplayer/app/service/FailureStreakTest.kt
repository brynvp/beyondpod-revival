package com.wittrplayer.app.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FailureStreakTest {

    private val streak = FailureStreak()

    @Test
    fun `the second failure in a row stops at the first`() {
        assertNull("the next one gets its chance", streak.failed(1))
        assertEquals(1L, streak.failed(2))
    }

    @Test
    fun `something that played in between starts the count again`() {
        assertNull(streak.failed(1))
        streak.reset()
        assertNull(streak.failed(2))
        assertEquals(2L, streak.failed(3))
    }

    @Test
    fun `after stopping it counts from the beginning`() {
        streak.failed(1)
        streak.failed(2)
        assertNull(streak.failed(5))
        assertEquals(5L, streak.failed(6))
    }
}
