package com.wittrplayer.app.service

import android.app.DownloadManager
import androidx.media3.common.PlaybackException
import com.wittrplayer.app.data.network.Lookup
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
            unknown, blocked, FailureReasons.NO_CONNECTION, FailureReasons.forSilence("a.test"),
            // Stored by older builds
            "the server a.test cannot be found. It may be down for the moment, or blocked by an ad blocker",
            "the publisher's server cannot be reached. Try again later", "the publisher's server does not answer. Try again later",
            FailureReasons.forDownload(DownloadManager.ERROR_HTTP_DATA_ERROR)
        )) assertTrue(reason, FailureReasons.isTemporary(reason))
        for (reason in listOf(FailureReasons.forHttpStatus(404), FailureReasons.WEB_PAGE, null)) assertFalse(FailureReasons.isTemporary(reason))
    }

    private val blocked = FailureReasons.forNoAnswer(java.net.ConnectException(), "pscrb.fm", Lookup.BLOCKED)
    private val unknown = FailureReasons.forNoAnswer(java.net.UnknownHostException(), "pscrb.fm", Lookup.NOT_FOUND)

    @Test
    fun aServerWithoutAUsableAddress() {
        assertEquals("Your network is blocking pscrb.fm, which this podcast uses to deliver episodes. This is usually an ad blocker or " +
            "Private DNS. Allow pscrb.fm there, or try another network.", blocked)
        assertEquals("Can't find pscrb.fm. An ad blocker may be blocking it, or the podcast's address may be wrong.", unknown)
        assertEquals("Download failed. $unknown", FailureReasons.sentence("Download failed", unknown))
        assertEquals("Download failed: ${FailureReasons.WEB_PAGE}.", FailureReasons.sentence("Download failed", FailureReasons.WEB_PAGE))
    }

    @Test
    fun withoutInternet_itIsNeverTheAdBlocker() {
        for (lookup in listOf(Lookup.BLOCKED, Lookup.NOT_FOUND)) assertEquals(FailureReasons.NO_CONNECTION,
            FailureReasons.forNoAnswer(java.net.UnknownHostException(), "pscrb.fm", lookup, hasInternet = false))
        assertTrue("cannot be reached" in FailureReasons.forNoAnswer(java.net.ConnectException(), "pscrb.fm", Lookup.FOUND, hasInternet = false))
        assertTrue("a slow lookup says nothing about the name",
            "does not answer" in FailureReasons.forNoAnswer(java.io.InterruptedIOException(), "pscrb.fm", Lookup.NOT_FOUND))
    }

    @Test
    fun onlyTheNameOfTheServerCanBeCopied() {
        for (reason in listOf(blocked, unknown)) for (text in listOf(reason, FailureReasons.sentence("Cannot play \"X\"", reason) + " Going on with the next episode."))
            assertEquals("pscrb.fm", FailureReasons.hostIn(text))
        for (reason in listOf(FailureReasons.WEB_PAGE, FailureReasons.forSilence("a.test"), FailureReasons.NO_CONNECTION)) assertEquals(null, FailureReasons.hostIn(reason))
        assertTrue(FailureReasons.isBlocked(blocked))
        assertFalse(FailureReasons.isBlocked(unknown))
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
