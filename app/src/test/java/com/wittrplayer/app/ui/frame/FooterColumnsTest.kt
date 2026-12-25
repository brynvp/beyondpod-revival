package com.wittrplayer.app.ui.frame

import org.junit.Assert.assertEquals
import org.junit.Test

/** The buttons at the bottom of a panel stand in as many columns as their labels fit in, so that no word has to break. */
class FooterColumnsTest {

    private val normal = listOf(118f, 108f, 104f, 86f, 92f)   // Downloads, Playlists, Settings, Help, About, in dp

    @Test
    fun `two columns where every label fits in half the panel`() {
        assertEquals(2, footerColumns(normal, available = 310f, oneRow = false))
        assertEquals(2, footerColumns(normal, available = 236f, oneRow = false))
    }

    @Test
    fun `one column as soon as one label does not`() {
        assertEquals(1, footerColumns(normal, available = 235f, oneRow = false))
        assertEquals(1, footerColumns(normal.map { it * 2 }, available = 310f, oneRow = false))   // text at 200%
    }

    @Test
    fun `one row on a phone on its side, only when all of them fit`() {
        assertEquals(5, footerColumns(normal, available = 520f, oneRow = true))
        assertEquals(2, footerColumns(normal, available = 500f, oneRow = true))
        assertEquals(2, footerColumns(normal, available = 520f, oneRow = false))
    }
}
