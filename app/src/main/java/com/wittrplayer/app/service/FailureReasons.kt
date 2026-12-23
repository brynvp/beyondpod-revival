package com.wittrplayer.app.service

import android.app.DownloadManager
import androidx.media3.common.PlaybackException
import com.wittrplayer.app.data.repository.FeedHttpException
import java.io.IOException
import java.io.InterruptedIOException

/** Says in plain words why an episode could not be downloaded or played. Each text completes "Cannot download X: ". */
object FailureReasons {

    const val WEB_PAGE = "the publisher's link leads to a web page, not to the episode. The episode may have been removed"

    const val UNREACHABLE = "the publisher's server cannot be reached. Try again later"
    const val NO_ANSWER = "the publisher's server does not answer. Try again later"
    const val CONNECTION_LOST = "the connection was lost. Try again"
    const val FILE_GONE = "the file disappeared after the download"
    private const val SERVER_PROBLEM = "the publisher's server has a problem"

    fun forHttpStatus(status: Int): String = when (status) {
        404, 410 -> "the publisher's link no longer works (error $status). The episode may have been removed"
        401, 403 -> "the publisher's server refuses access (error $status)"
        429, in 500..599 -> "$SERVER_PROBLEM (error $status). Try again later"
        else -> "the publisher's server answered with error $status"
    }

    /**
     * True when the answer to the check before a download is final for now, so the download does not start. Android would
     * keep trying a busy server for a long time. Other errors can be about the check itself.
     */
    fun isRefusal(status: Int): Boolean = status == 404 || status == 410 || status == 429 || status in 500..599

    /** Why the check before a download got no answer. */
    fun forNoAnswer(error: IOException): String = if (error is InterruptedIOException) NO_ANSWER else UNREACHABLE

    /** True for a failure that can pass by itself, so the next feed update may try an automatic download again. */
    fun isTemporary(reason: String?): Boolean =
        reason == UNREACHABLE || reason == NO_ANSWER || reason == CONNECTION_LOST || reason?.startsWith(SERVER_PROBLEM) == true

    /** @param reason `COLUMN_REASON` of a failed download: an HTTP status or one of the ERROR codes of DownloadManager */
    fun forDownload(reason: Int): String = when (reason) {
        in 400..599 -> forHttpStatus(reason)
        DownloadManager.ERROR_INSUFFICIENT_SPACE -> "there is not enough free storage"
        DownloadManager.ERROR_DEVICE_NOT_FOUND   -> "the storage of this device is not available"
        DownloadManager.ERROR_FILE_ERROR,
        DownloadManager.ERROR_FILE_ALREADY_EXISTS -> "the file could not be stored on this device"
        DownloadManager.ERROR_HTTP_DATA_ERROR,
        DownloadManager.ERROR_CANNOT_RESUME      -> CONNECTION_LOST
        DownloadManager.ERROR_TOO_MANY_REDIRECTS -> "the publisher's link redirects too often"
        DownloadManager.ERROR_UNHANDLED_HTTP_CODE -> "the publisher's server gave an unexpected answer"
        else -> "Android gave no reason (code $reason)"
    }

    /** Why a feed could not be updated. Completes "Podcast: ". */
    fun forFeed(error: Throwable): String = when (error) {
        is FeedHttpException -> when (error.code) {
            404, 410 -> "its address no longer works (error ${error.code})"
            401, 403 -> "its server refuses access (error ${error.code})"
            else     -> "its server answered with error ${error.code}"
        }
        is IOException -> "its server cannot be reached"
        else           -> "its address does not give a podcast feed that the app can read"
    }

    /** @param httpStatus the answer of the server, when that was the problem */
    fun forPlayback(errorCode: Int, httpStatus: Int?): String = when {
        httpStatus != null -> forHttpStatus(httpStatus)
        errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ||
            errorCode == PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> "the file is missing or cannot be opened"
        errorCode == PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED -> "its address is not secure (http)"
        errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
            errorCode == PlaybackException.ERROR_CODE_TIMEOUT -> NO_ANSWER
        errorCode in 2000..2999 -> UNREACHABLE
        errorCode in 3000..4999 -> "it is not an audio file that this phone can play"
        else -> "the player reports error $errorCode"
    }
}
