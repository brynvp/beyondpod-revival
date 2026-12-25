package com.wittrplayer.app.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StopWhenClosedTest {
    @Test
    fun `closing the app stops the player only with the setting on, and never while casting`() {
        assertTrue(StopWhenClosed.stops(isSettingOn = true, isCasting = false))
        assertFalse(StopWhenClosed.stops(isSettingOn = false, isCasting = false))
        assertFalse(StopWhenClosed.stops(isSettingOn = true, isCasting = true))
        assertFalse(StopWhenClosed.stops(isSettingOn = false, isCasting = true))
    }
}
