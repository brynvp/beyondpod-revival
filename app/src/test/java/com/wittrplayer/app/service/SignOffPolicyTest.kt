package com.wittrplayer.app.service

import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.data.settings.TinketyTonk
import com.wittrplayer.app.data.settings.tinketyTonk
import com.wittrplayer.app.service.SignOffPolicy.End
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SignOffPolicyTest {

    @Test
    fun `the default is the end of the queue and the sleep timer`() {
        assertEquals(TinketyTonk.END_OF_QUEUE, emptyPreferences().tinketyTonk)
        assertEquals(TinketyTonk.END_OF_QUEUE, preferencesOf(AppSettings.TINKETY_TONK to "unknown").tinketyTonk)
        assertEquals(TinketyTonk.OFF, preferencesOf(AppSettings.TINKETY_TONK to "OFF").tinketyTonk)
    }

    @Test
    fun `off never says it`() {
        End.entries.forEach { assertFalse(SignOffPolicy.shouldSay(TinketyTonk.OFF, it, isCasting = false)) }
    }

    @Test
    fun `the default says it at the end of the queue and after the sleep timer, not between episodes`() {
        assertTrue(SignOffPolicy.shouldSay(TinketyTonk.END_OF_QUEUE, End.QUEUE, isCasting = false))
        assertTrue(SignOffPolicy.shouldSay(TinketyTonk.END_OF_QUEUE, End.SLEEP_TIMER, isCasting = false))
        assertFalse(SignOffPolicy.shouldSay(TinketyTonk.END_OF_QUEUE, End.EPISODE, isCasting = false))
    }

    @Test
    fun `after every episode says it at every end`() {
        End.entries.forEach { assertTrue(SignOffPolicy.shouldSay(TinketyTonk.EVERY_EPISODE, it, isCasting = false)) }
    }

    @Test
    fun `never while casting`() {
        TinketyTonk.entries.forEach { setting ->
            End.entries.forEach { assertFalse(SignOffPolicy.shouldSay(setting, it, isCasting = true)) }
        }
    }
}
