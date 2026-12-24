package com.wittrplayer.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RemovalTextTest {
    @Test
    fun `without protected episodes the text is short`() {
        val start = "It goes from your list, with what you played. "
        assertEquals(start + "The files in the folder stay.", removalText(isFolder = true, protectedEpisodes = 0, isStopped = false))
        assertEquals(start + "Its downloaded episodes are deleted too.", removalText(isFolder = false, protectedEpisodes = 0, isStopped = false))
    }

    @Test
    fun `protected episodes are counted, and the user reads what each choice does`() {
        assertEquals(
            "This podcast has 2 protected episodes. If you keep it and stop updates, all its episodes stay here and you can still play them.\n\n" +
                "“Remove anyway” deletes the podcast with everything in it, also the 2 protected episodes and their files.",
            removalText(isFolder = false, protectedEpisodes = 2, isStopped = false)
        )
        assertEquals(
            "This podcast has 1 protected episode. Its updates are stopped already, and you can still play all its episodes.\n\n" +
                "“Remove anyway” deletes the podcast with everything in it, also the protected episode and its file.",
            removalText(isFolder = false, protectedEpisodes = 1, isStopped = true)
        )
        assertFalse("their files" in removalText(isFolder = true, protectedEpisodes = 2, isStopped = false))
    }
}
