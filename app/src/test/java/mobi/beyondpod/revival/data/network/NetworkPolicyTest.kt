package mobi.beyondpod.revival.data.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkPolicyTest {

    private val url = "https://example.com/1.mp3"

    @Test
    fun `streaming asks only with the setting on and a metered connection`() {
        for (connection in Connection.entries) {
            assertFalse(NetworkPolicy.mustAskToStream(url, streamOnWifiOnly = false, connection))
        }
        assertTrue(NetworkPolicy.mustAskToStream(url, true, Connection.METERED))
        assertFalse(NetworkPolicy.mustAskToStream(url, true, Connection.UNMETERED))
        // Offline there is no mobile data to ask about
        assertFalse(NetworkPolicy.mustAskToStream(url, true, Connection.NONE))
    }

    @Test
    fun `files on the device never ask`() {
        for (file in listOf("/storage/emulated/0/1.mp3", "file:///1.mp3", "content://docs/1")) {
            assertFalse(file, NetworkPolicy.mustAskToStream(file, true, Connection.METERED))
        }
        assertTrue(NetworkPolicy.mustAskToStream("HTTP://example.com/1.mp3", true, Connection.METERED))
    }

    @Test
    fun `only web links can be downloaded`() {
        for (good in listOf("http://a.com/1.mp3", "https://a.com/1.mp3", "HTTPS://a.com/1.mp3")) {
            assertTrue(good, NetworkPolicy.isHttpUrl(good))
        }
        for (bad in listOf("", "ftp://a.com/1.mp3", "content://docs/1", "file:///1.mp3", "a.com/1.mp3", "httpx://a.com")) {
            assertFalse(bad, NetworkPolicy.isHttpUrl(bad))
        }
    }
}
