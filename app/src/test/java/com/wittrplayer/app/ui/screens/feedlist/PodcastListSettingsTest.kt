package com.wittrplayer.app.ui.screens.feedlist

import androidx.datastore.preferences.core.preferencesOf
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.data.settings.closedCategories
import com.wittrplayer.app.data.settings.remembersClosedCategories
import com.wittrplayer.app.data.settings.showsUnplayedCounts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Remember which categories are closed" and "Show unplayed counts on podcasts". */
class PodcastListSettingsTest {

    @Test
    fun `closed categories are remembered unless the user switches that off`() {
        assertTrue(preferencesOf().remembersClosedCategories)
        val stored = preferencesOf(AppSettings.CLOSED_CATEGORIES to setOf("4", "-1", "not a number"))
        assertEquals(setOf(4L, -1L), stored.closedCategories)
        val off = preferencesOf(AppSettings.REMEMBER_CLOSED_CATEGORIES to false, AppSettings.CLOSED_CATEGORIES to setOf("4"))
        assertFalse(off.remembersClosedCategories)
        assertEquals(emptySet<Long>(), off.closedCategories)
    }

    @Test
    fun `counts are off unless the user switches them on`() {
        assertFalse(preferencesOf().showsUnplayedCounts)
        assertTrue(preferencesOf(AppSettings.SHOW_UNPLAYED_COUNTS to true).showsUnplayedCounts)
    }

    @Test
    fun `nothing is shown at zero, and 99+ is the most`() {
        assertNull(unplayedLabel(null))
        assertNull(unplayedLabel(0))
        assertEquals("1", unplayedLabel(1))
        assertEquals("99", unplayedLabel(99))
        assertEquals("99+", unplayedLabel(100))
        assertEquals("99+", unplayedLabel(12345))
    }

    @Test
    fun `a folder counts the books in it, and a book whose folder is gone counts for itself`() {
        fun feed(id: Long, inFolder: Long? = null) = FeedEntity(id = id, url = "https://example.com/$id", title = "f$id", inFolder = inFolder)
        val feeds = listOf(feed(1), feed(2), feed(3, inFolder = 2), feed(4, inFolder = 2), feed(5, inFolder = 99))
        assertEquals(mapOf(1L to 3, 2L to 6, 5L to 7), unplayedPerEntry(mapOf(1L to 3, 2L to 1, 3L to 2, 4L to 3, 5L to 7), feeds))
        assertEquals(emptyMap<Long, Int>(), unplayedPerEntry(emptyMap(), feeds))
    }
}
