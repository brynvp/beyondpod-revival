package mobi.beyondpod.revival.service

import android.media.audiofx.LoudnessEnhancer
import android.util.Log
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class VolumeBoostTest {

    @Before
    fun mockLog() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>(), any()) } returns 0
    }

    @After
    fun unmockLog() = unmockkStatic(Log::class)

    @Test
    fun `no effect is created while the boost is off`() {
        VolumeBoost { error("must not be created") }.apply(1, level = 1)
        VolumeBoost { error("must not be created") }.apply(1, level = 0)
    }

    @Test
    fun `the gain follows the level and can be switched off again`() {
        val effect = mockk<LoudnessEnhancer>(relaxed = true)
        val boost = VolumeBoost { effect }
        boost.apply(1, level = 4)
        verify { effect.setTargetGain(333); effect.enabled = true }
        boost.apply(1, level = 1)
        verify { effect.setTargetGain(0); effect.enabled = false }
    }

    @Test
    fun `a device without the effect plays on, and the next episode tries again`() {
        var attempts = 0
        val boost = VolumeBoost { attempts++; throw RuntimeException("Cannot initialize effect engine") }
        boost.apply(1, level = 5)
        boost.apply(1, level = 5)
        assertEquals(2, attempts)
    }

    @Test
    fun `an effect that breaks later is released and replaced`() {
        val broken = mockk<LoudnessEnhancer>(relaxed = true)
        every { broken.setTargetGain(any()) } throws IllegalStateException("effect is gone")
        every { broken.release() } throws RuntimeException("already dead")
        val working = mockk<LoudnessEnhancer>(relaxed = true)
        val effects = mutableListOf(broken, working)
        val boost = VolumeBoost { effects.removeAt(0) }

        boost.apply(1, level = 5)
        verify { broken.release() }
        boost.apply(1, level = 5)
        verify { working.enabled = true }
    }
}
