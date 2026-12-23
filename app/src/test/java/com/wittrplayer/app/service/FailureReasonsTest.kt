package com.wittrplayer.app.service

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
    fun aMissingEpisodeAndABusyServer_stopADownloadBeforeItStarts() {
        for (status in listOf(404, 410, 429, 500, 503)) assertTrue("$status", FailureReasons.isRefusal(status))
        for (status in listOf(403, 405, 416)) assertFalse("$status", FailureReasons.isRefusal(status))   // may be about the check only
    }

    @Test
    fun onlyAFailureThatCanPassIsTriedAgain() {
        for (reason in listOf(
            FailureReasons.forHttpStatus(503), FailureReasons.forNoAnswer(java.net.ConnectException()),
            FailureReasons.forNoAnswer(java.net.SocketTimeoutException()), FailureReasons.forNoAnswer(java.net.ConnectException(), "a.test"),
            FailureReasons.forNoAnswer(java.net.UnknownHostException(), "a.test", isUnknown = true), FailureReasons.forSilence("a.test"),
            // Stored by versions before 0.9.0
            "the publisher's server cannot be reached. Try again later", "the publisher's server does not answer. Try again later",
            FailureReasons.forDownload(DownloadManager.ERROR_HTTP_DATA_ERROR)
        )) assertTrue(reason, FailureReasons.isTemporary(reason))
        for (reason in listOf(FailureReasons.forHttpStatus(404), FailureReasons.WEB_PAGE, null)) assertFalse(FailureReasons.isTemporary(reason))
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
        assertTrue("cannot be reached" in FailureReasons.forPlayback(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, null))
        assertTrue("does not answer" in FailureReasons.forPlayback(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT, null))
        assertTrue("not an audio file" in
            FailureReasons.forPlayback(PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED, null))
        assertTrue("not an audio file" in FailureReasons.forPlayback(PlaybackException.ERROR_CODE_DECODING_FAILED, null))
    }
}
