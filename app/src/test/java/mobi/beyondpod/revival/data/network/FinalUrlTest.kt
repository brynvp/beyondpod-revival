package mobi.beyondpod.revival.data.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FinalUrlTest {

    @Test
    fun recognisesAWebPageByItsContent() {
        assertTrue(startsAsWebPage("<!DOCTYPE html><html>".toByteArray()))
        assertTrue(startsAsWebPage("\uFEFF\n  <HTML lang=\"en\">".toByteArray()))
    }

    @Test
    fun audioIsNoWebPage() {
        assertFalse(startsAsWebPage("ID3\u0003".toByteArray()))
        assertFalse(startsAsWebPage("RIFF....WAVE".toByteArray()))
        assertFalse(startsAsWebPage(ByteArray(512)))
        assertFalse(startsAsWebPage(ByteArray(0)))
    }
}
