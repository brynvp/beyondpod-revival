package mobi.beyondpod.revival.service

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MobileDataPromptsTest {

    @After
    fun reset() = MobileDataPrompts.forgetAllowedStreams()

    @Test
    fun `stream anyway holds for that episode only`() {
        MobileDataPrompts.allowStream(1)
        assertTrue(MobileDataPrompts.isStreamAllowed(1))
        assertFalse(MobileDataPrompts.isStreamAllowed(2))

        MobileDataPrompts.allowStream(2)
        assertTrue("allowing another episode keeps the first answer", MobileDataPrompts.isStreamAllowed(1))
    }

    @Test
    fun `stopping playback asks again`() {
        MobileDataPrompts.allowStream(1)
        MobileDataPrompts.forgetAllowedStreams()
        assertFalse(MobileDataPrompts.isStreamAllowed(1))
    }
}
