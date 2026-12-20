package mobi.beyondpod.revival.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

/** When each automatic backup is replaced, and what the restore screen calls it. */
class BackupSlotTest {

    private val zone = ZoneId.of("Europe/Amsterdam")
    private val hour = 3_600_000L
    private val day = 24 * hour

    private fun time(text: String) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    private val installed = time("2026-11-03T15:30")

    private fun BackupSlot.isDue(last: Long, now: Long) = isDue(last, now, installed, zone)

    /** Checks every six hours for [days] days, as the app does, and returns the days since the installation with a new backup. */
    private fun run(slot: BackupSlot, days: Int, isOff: (Int) -> Boolean = { false }): List<Int> {
        var last = installed
        return buildList {
            for (check in 0..days * 4) {
                val now = installed + check * 6 * hour
                if (!isOff(check / 4) && slot.isDue(last, now)) {
                    last = now
                    add(check / 4)
                }
            }
        }
    }

    @Test
    fun `the weekly and the monthly backup count from the installation`() {
        assertEquals(listOf(7, 14, 21, 28), run(BackupSlot.WEEKLY, 34))
        assertEquals(listOf(30, 60, 90), run(BackupSlot.MONTHLY, 100))
    }

    @Test
    fun `a late backup does not move the ones after it`() {
        // The phone was off from day 5 to 15: one backup makes up for both weeks, and the next is on day 21 again
        assertEquals(listOf(16, 21, 28), run(BackupSlot.WEEKLY, 30) { it in 5..15 })
    }

    @Test
    fun `the daily backup is replaced on every new date, once`() {
        val last = time("2026-12-19T23:50")
        assertFalse(BackupSlot.DAILY.isDue(last, time("2026-12-19T23:59")))
        assertTrue(BackupSlot.DAILY.isDue(last, time("2026-12-20T00:01")))
        val early = time("2026-12-20T00:01")
        assertFalse(BackupSlot.DAILY.isDue(early, time("2026-12-20T23:59")))
        assertEquals("installed in the afternoon, so the first midnight is within a day", (0..9).toList(), run(BackupSlot.DAILY, 10))
    }

    @Test
    fun `a clock that was wrong does not stop the backups`() {
        val future = time("2031-01-01T00:00")
        for (slot in listOf(BackupSlot.DAILY, BackupSlot.WEEKLY, BackupSlot.MONTHLY)) {
            assertTrue(slot.name, slot.isDue(last = future, now = installed + 2 * day))
            assertTrue(slot.name, slot.isDue(last = installed - 400 * day, now = installed + 2 * day))
        }
    }

    @Test
    fun `the backup before an update has no schedule`() {
        assertFalse(BackupSlot.BEFORE_UPDATE.isDue(installed, installed + 1_000 * day))
    }

    @Test
    fun `there are four files, and no name can be mistaken for another`() {
        val names = BackupSlot.entries.flatMap { listOf(it.fileName, it.newFileName) }
        assertEquals(8, names.toSet().size)
        assertEquals("${BackupFile.APP_NAME}_daily.${BackupFile.EXTENSION}", BackupSlot.DAILY.fileName)
    }

    @Test
    fun `labels say what a backup is and when it was made`() {
        val now = time("2026-12-20T09:00")
        fun label(slot: BackupSlot, at: String, version: String? = "1.0.35-beta") = slot.label(time(at), version, now, zone, Locale.UK)
        assertEquals("Yesterday: Sat 19 Dec, 03:12", label(BackupSlot.DAILY, "2026-12-19T03:12"))
        assertEquals("Today: Sun 20 Dec, 00:05", label(BackupSlot.DAILY, "2026-12-20T00:05"))
        assertEquals("Latest: Thu 17 Dec, 23:59", label(BackupSlot.DAILY, "2026-12-17T23:59"))
        assertEquals("Last week: Tue 15 Dec, 04:00", label(BackupSlot.WEEKLY, "2026-12-15T04:00"))
        assertEquals("Last month: Thu 3 Dec, 04:00", label(BackupSlot.MONTHLY, "2026-12-03T04:00"))
        assertEquals("Before update to 1.0.35-beta: Mon 14 Dec, 18:40", label(BackupSlot.BEFORE_UPDATE, "2026-12-14T18:40"))
        assertEquals("Before update: Wed 31 Dec 2025, 18:40", label(BackupSlot.BEFORE_UPDATE, "2025-12-31T18:40", null))
    }
}
