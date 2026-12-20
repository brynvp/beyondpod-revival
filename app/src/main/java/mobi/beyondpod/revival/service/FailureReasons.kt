package mobi.beyondpod.revival.service

import android.app.DownloadManager
import androidx.media3.common.PlaybackException
import mobi.beyondpod.revival.data.repository.FeedHttpException
import java.io.IOException

/** Says in plain words why an episode could not be downloaded or played. Each text completes "Cannot download X: ". */
object FailureReasons {

    const val WEB_PAGE = "the publisher's link leads to a web page, not to the episode. The episode may have been removed"

    fun forHttpStatus(status: Int): String = when (status) {
        404, 410 -> "the publisher's link no longer works (error $status). The episode may have been removed"
        401, 403 -> "the publisher's server refuses access (error $status)"
        in 500..599 -> "the publisher's server has a problem (error $status). Try again later"
        else -> "the publisher's server answered with error $status"
    }

    /** True when trying again is pointless, so the download does not even have to start. */
    fun isGone(status: Int): Boolean = status == 404 || status == 410

    /** @param reason `COLUMN_REASON` of a failed download: an HTTP status or one of the ERROR codes of DownloadManager */
    fun forDownload(reason: Int): String = when (reason) {
        in 400..599 -> forHttpStatus(reason)
        DownloadManager.ERROR_INSUFFICIENT_SPACE -> "there is not enough free storage"
        DownloadManager.ERROR_DEVICE_NOT_FOUND   -> "the storage of this device is not available"
        DownloadManager.ERROR_FILE_ERROR,
        DownloadManager.ERROR_FILE_ALREADY_EXISTS -> "the file could not be stored on this device"
        DownloadManager.ERROR_HTTP_DATA_ERROR,
        DownloadManager.ERROR_CANNOT_RESUME      -> "the connection was lost. Try again"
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
        errorCode in 2000..2999 -> "the publisher's server cannot be reached"
        errorCode in 3000..4999 -> "it is not an audio file that this phone can play"
        else -> "the player reports error $errorCode"
    }
}
