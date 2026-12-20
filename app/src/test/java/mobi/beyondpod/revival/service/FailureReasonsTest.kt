package mobi.beyondpod.revival.service

import android.app.DownloadManager
import androidx.media3.common.PlaybackException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FailureReasonsTest {

    @Test
    fun aDeadLinkSaysSo_forADownloadAndForPlayback() {
        val download = FailureReasons.forDownload(404)
        assertTrue(download, "no longer works (error 404)" in download)
        assertEquals(download, FailureReasons.forPlayback(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, 404))
        assertTrue("no longer works" in FailureReasons.forDownload(410))
    }

    @Test
    fun onlyAMissingEpisodeIsGone() {
        assertTrue(FailureReasons.isGone(404))
        assertTrue(FailureReasons.isGone(410))
        assertFalse(FailureReasons.isGone(403))   // some servers refuse only the check, not the download
        assertFalse(FailureReasons.isGone(503))
    }

    @Test
    fun codesOfDownloadManager() {
        assertTrue("storage" in FailureReasons.forDownload(DownloadManager.ERROR_INSUFFICIENT_SPACE))
        assertTrue("connection" in FailureReasons.forDownload(DownloadManager.ERROR_HTTP_DATA_ERROR))
        assertTrue("redirects" in FailureReasons.forDownload(DownloadManager.ERROR_TOO_MANY_REDIRECTS))
        assertTrue("code 1000" in FailureReasons.forDownload(DownloadManager.ERROR_UNKNOWN))
    }

    @Test
    fun errorsOfThePlayer() {
        assertTrue("missing" in FailureReasons.forPlayback(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND, null))
        assertTrue("cannot be reached" in
            FailureReasons.forPlayback(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT, null))
        assertTrue("not an audio file" in
            FailureReasons.forPlayback(PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED, null))
        assertTrue("not an audio file" in FailureReasons.forPlayback(PlaybackException.ERROR_CODE_DECODING_FAILED, null))
    }
}
