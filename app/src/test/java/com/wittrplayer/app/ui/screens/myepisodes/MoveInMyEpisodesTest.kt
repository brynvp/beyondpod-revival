package com.wittrplayer.app.ui.screens.myepisodes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** "Move up" and "Move down" in the menu of a row of My Episodes, for whoever cannot drag. */
class MoveInMyEpisodesTest {

    private val ids = listOf(1L, 2L, 3L)

    @Test
    fun `a row moves one place and the others close up`() {
        assertEquals(listOf(2L, 1L, 3L), movedBy(ids, 2, -1))
        assertEquals(listOf(1L, 3L, 2L), movedBy(ids, 2, 1))
    }

    @Test
    fun `the first cannot go up, the last cannot go down, and a row that left the list does not move`() {
        assertNull(movedBy(ids, 1, -1))
        assertNull(movedBy(ids, 3, 1))
        assertNull(movedBy(ids, 9, 1))
        assertNull(movedBy(emptyList(), 1, 1))
    }
}
