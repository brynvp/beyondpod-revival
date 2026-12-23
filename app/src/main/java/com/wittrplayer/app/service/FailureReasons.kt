package com.wittrplayer.app.service

import android.app.DownloadManager
import androidx.media3.common.PlaybackException
import com.wittrplayer.app.data.network.FeedHttpException
import com.wittrplayer.app.data.network.FeedUnreachableException
import com.wittrplayer.app.data.network.NotAFeedException
import java.io.IOException
import java.io.InterruptedIOException

/** Says in plain words why an episode could not be downloaded or played. Each text completes "Cannot download X: ". */
object FailureReasons {

    const val WEB_PAGE = "the publisher's link leads to a web page, not to the episode. The episode may have been removed"

    private const val CANNOT_BE_REACHED = " cannot be reached. Try again later"
    private const val DOES_NOT_ANSWER = " does not answer. Try again later"
    private const val CANNOT_BE_FOUND = " cannot be found. It may be down for the moment, or blocked by an ad blocker"
    private const val PUBLISHER = "the publisher's server"
    const val CONNECTION_LOST = "the connection was lost. Try again"
    const val FILE_GONE = "the file disappeared after the download"
    private const val SERVER_PROBLEM = "$PUBLISHER has a problem"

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

    /**
     * Why a request got no answer.
     *
     * @param host the server it was with last, when that is known
     * @param isUnknown the name of that server leads nowhere. That can have several causes, so the text claims none.
     */
    fun forNoAnswer(error: IOException, host: String? = null, isUnknown: Boolean = false): String = when {
        isUnknown && host != null       -> "the server $host$CANNOT_BE_FOUND"
        error is InterruptedIOException -> forSilence(host)
        else                            -> server(host) + CANNOT_BE_REACHED
    }

    /** A server that took the request and then sent nothing for too long. */
    fun forSilence(host: String? = null): String = server(host) + DOES_NOT_ANSWER

    private fun server(host: String?) = if (host == null) PUBLISHER else "the server $host"

    /** True for a failure that can pass by itself, so the next feed update may try the download again. */
    fun isTemporary(reason: String?): Boolean = reason != null && (reason == CONNECTION_LOST || reason.startsWith(SERVER_PROBLEM) ||
        listOf(CANNOT_BE_REACHED, DOES_NOT_ANSWER, CANNOT_BE_FOUND).any(reason::endsWith))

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

    private const val ADDRESS_IS_DEAD = "its address no longer works"
    private const val ADDRESS_IS_A_WEB_PAGE = "its address leads to a web page, not to a podcast feed"

    /** True when the server itself says that the podcast is no longer at its address. */
    fun isGone(feedReason: String): Boolean = feedReason.startsWith(ADDRESS_IS_DEAD) || feedReason == ADDRESS_IS_A_WEB_PAGE

    fun isUnknownServer(feedReason: String): Boolean = feedReason.endsWith(CANNOT_BE_FOUND)

    const val NO_CONNECTION = "there is no internet connection"

    /** Why a feed could not be updated. Completes "Podcast: ". */
    fun forFeed(error: Throwable): String = when (error) {
        is FeedHttpException -> when (error.code) {
            404, 410 -> "$ADDRESS_IS_DEAD (error ${error.code})"
            401, 403 -> "its server refuses access (error ${error.code})"
            else     -> "its server answered with error ${error.code}"
        }
        is FeedUnreachableException -> forNoAnswer(error.cause, error.host, error.isUnknown)
        is IOException -> forNoAnswer(error)
        is NotAFeedException if error.isWebPage -> ADDRESS_IS_A_WEB_PAGE
        else           -> "its address does not give a podcast feed that the app can read"
    }

    /** @param httpStatus the answer of the server, when that was the problem */
    fun forPlayback(errorCode: Int, httpStatus: Int?): String = when {
        httpStatus != null -> forHttpStatus(httpStatus)
        errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ||
            errorCode == PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> "the file is missing or cannot be opened"
        errorCode == PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED -> "its address is not secure (http)"
        errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
            errorCode == PlaybackException.ERROR_CODE_TIMEOUT -> forSilence()
        errorCode in 2000..2999 -> PUBLISHER + CANNOT_BE_REACHED
        errorCode in 3000..4999 -> "it is not an audio file that this phone can play"
        else -> "the player reports error $errorCode"
    }
}
