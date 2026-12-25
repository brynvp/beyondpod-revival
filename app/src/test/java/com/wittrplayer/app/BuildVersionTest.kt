package com.wittrplayer.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Date
import java.util.TimeZone

/**
 * The version code rises with every build of newer code, so Android refuses an older build over a newer one: an older build
 * cannot open a newer database. It was 1 for every build until 2026-12-25.
 */
class BuildVersionTest {

    @Test
    fun `the version code counts the seconds to the last change of the code`() {
        val format = SimpleDateFormat("yyyy-MM-dd HH:mm").apply { timeZone = TimeZone.getTimeZone("UTC") }
        val changedAt = Date((BuildConfig.VERSION_CODE_START + BuildConfig.VERSION_CODE) * 1000)
        assertEquals("About shows the same moment", BuildConfig.BUILD_TIME, format.format(changedAt) + " UTC")
    }

    @Test
    fun `it is later than the last build that had version code 1, and Google Play accepts it`() {
        val december2026 = 30_000_000   // seconds after the start of 2026
        assertTrue("${BuildConfig.VERSION_CODE}", BuildConfig.VERSION_CODE in december2026..2_100_000_000)
    }
}
