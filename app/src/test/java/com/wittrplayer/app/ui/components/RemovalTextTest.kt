package com.wittrplayer.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class RemovalTextTest {
    @Test
    fun `the user reads what happens to the files`() {
        val start = "It goes from your list, with what you played. "
        assertEquals(start + "The files in the folder stay.", removalText(isFolder = true, protectedDownloads = 2))
        assertEquals(start + "Its downloaded episodes are deleted too.", removalText(isFolder = false, protectedDownloads = 0))
        assertEquals(
            start + "Its downloaded episodes are deleted too, except the protected one. That file stays on your phone, but the app can no longer play it.",
            removalText(isFolder = false, protectedDownloads = 1)
        )
        assertEquals(
            start + "Its downloaded episodes are deleted too, except the 2 protected ones. Those files stay on your phone, but the app can no longer play them.",
            removalText(isFolder = false, protectedDownloads = 2)
        )
    }
}
