package com.wittrplayer.app.data.parser

import org.junit.Assert.assertEquals
import org.junit.Test

class TimecodesTest {

    private val hour = 60 * 60_000L
    private fun positions(text: String, durationMs: Long = 2 * hour) = Timecodes.find(text, durationMs).map { text.substring(it.start, it.end) to it.positionMs / 1000 }

    @Test
    fun `minutes and seconds, with or without hours`() {
        assertEquals(
            listOf("13:17" to 797L, "1:02:30" to 3750L, "0:05" to 5L, "75:00" to 4500L),
            positions("13:17 The interview\n(1:02:30) The verdict. Starts at 0:05, and 75:00 is the last part")
        )
    }

    @Test
    fun `only times inside the episode`() {
        assertEquals(listOf("13:17" to 797L), positions("13:17 and 45:00 and 1:02:30", durationMs = 30 * 60_000L))
        assertEquals(emptyList<Any>(), positions("30:00", durationMs = 30 * 60_000L))   // its very end is no place to start
        assertEquals(emptyList<Any>(), positions("13:17", durationMs = 0))              // the feed does not say how long it is
    }

    @Test
    fun `other numbers are left alone`() {
        assertEquals(
            emptyList<Any>(),
            positions("We met at 10:30 am and 9:15pm. The score was 3:1. Version 1:23:45:6, ratio 16:9, 12:345, 1:99:00 and 2026-12-25T10:15:30")
        )
    }

    @Test
    fun `a time in a link stays a link`() {
        val text = "See https://example.com/t/12:30 and 12:30"
        val links = LinkedText.create(text, emptyList()).links
        assertEquals(listOf(text.lastIndexOf("12:30")), Timecodes.find(text, hour, links).map { it.start })
    }
}
