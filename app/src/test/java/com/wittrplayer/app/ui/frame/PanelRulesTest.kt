package com.wittrplayer.app.ui.frame

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelRulesTest {

    private fun opens(part: Float, speed: Float = 0f) = staysOpen(wasOpen = false, part = part, speed = speed, fling = 1000f)
    private fun staysOpen(part: Float, speed: Float = 0f) = staysOpen(wasOpen = true, part = part, speed = speed, fling = 1000f)

    @Test
    fun `a quarter of the way is enough, in both directions`() {
        assertFalse(opens(0.2f))
        assertTrue(opens(0.3f))
        assertTrue(staysOpen(0.8f))
        assertFalse(staysOpen(0.7f))
    }

    @Test
    fun `a short but fast swipe is enough, and one that comes back is not`() {
        assertTrue(opens(0.05f, speed = 1500f))
        assertFalse(opens(0.6f, speed = -1500f))
        assertFalse(staysOpen(0.95f, speed = -1500f))
    }
}
