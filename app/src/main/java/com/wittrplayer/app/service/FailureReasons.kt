package com.wittrplayer.app.service

import androidx.media3.common.PlaybackException
import com.wittrplayer.app.data.network.FeedHttpException
import com.wittrplayer.app.data.network.FeedMovedElsewhereException
import com.wittrplayer.app.data.network.FeedUnreachableException
import com.wittrplayer.app.data.network.Lookup
import com.wittrplayer.app.data.network.NotAFeedException
import java.io.IOException
import java.io.InterruptedIOException

/**
 * Says in plain words why an episode could not be downloaded or played. Most texts complete "Cannot download X: ". The two about
 * a server that has no usable address are sentences of their own, so always join a reason to its introduction with [sentence].
 */
object FailureReasons {

    const val WEB_PAGE = "the publisher's link leads to a web page, not to the episode. The episode may have been removed"

    private const val CANNOT_BE_REACHED = " cannot be reached. Try again later"
    private const val DOES_NOT_ANSWER = " does not answer. Try again later"
    private const val CANNOT_BE_FOUND = " cannot be found. It may be down for the moment, or blocked by an ad blocker"   // stored by older builds
    private val BLOCKED = Regex("""Your network is blocking (\S+), which this podcast uses""")
    private val NOT_FOUND = Regex("""Can't find (\S+)\. An ad blocker may be blocking it""")
    private const val PUBLISHER = "the publisher's server"
    const val CONNECTION_LOST = "the connection was lost. Try again"
    const val NO_SPACE = "there is not enough free storage"
    const val TOO_MANY_REDIRECTS = "the publisher's link redirects too often"
    const val UNEXPECTED_ANSWER = "$PUBLISHER gave an unexpected answer"
    const val UNEXPECTED_ERROR = "something went wrong in the app while downloading it. Try again"
    const val BAD_ADDRESS = "its address is not a web link (http or https)"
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
     * @param lookup what the phone's DNS said about that server
     * @param hasInternet false on a network without internet, where no server can be found
     */
    fun forNoAnswer(error: IOException, host: String? = null, lookup: Lookup = Lookup.FOUND, hasInternet: Boolean = true): String = when {
        lookup != Lookup.FOUND && !hasInternet    -> NO_CONNECTION
        lookup == Lookup.BLOCKED && host != null -> "Your network is blocking $host, which this podcast uses to deliver episodes. " +
            "This is usually an ad blocker or Private DNS. Allow $host there, or try another network."
        // A lookup that took too long says nothing about the name
        lookup == Lookup.NOT_FOUND && host != null && error !is InterruptedIOException ->
            "Can't find $host. An ad blocker may be blocking it, or the podcast's address may be wrong."
        error is InterruptedIOException -> forSilence(host)
        else                            -> server(host) + CANNOT_BE_REACHED
    }

    /** The name of the server in a text about one that has no usable address, for "Copy address". Only the name, never a URL. */
    fun hostIn(text: String): String? = (BLOCKED.find(text) ?: NOT_FOUND.find(text))?.groupValues?.get(1)

    fun isBlocked(reason: String): Boolean = BLOCKED.matchesAt(reason, 0)

    /** [intro] and [reason] as one text, which ends with a full stop. */
    fun sentence(intro: String, reason: String): String =
        if (hostIn(reason) != null) "$intro. $reason" else "$intro: ${reason.removeSuffix(".")}."

    /** A server that took the request and then sent nothing for too long. */
    fun forSilence(host: String? = null): String = server(host) + DOES_NOT_ANSWER

    private fun server(host: String?) = if (host == null) PUBLISHER else "the server $host"

    /** True for a failure that can pass by itself, so the next feed update may try the download again. */
    fun isTemporary(reason: String?): Boolean = reason != null && (reason == CONNECTION_LOST || reason == NO_CONNECTION || hostIn(reason) != null || reason.startsWith(SERVER_PROBLEM) ||
        listOf(CANNOT_BE_REACHED, DOES_NOT_ANSWER, CANNOT_BE_FOUND).any(reason::endsWith))

    /** Why a file could not be written. Android gives no better sign of a full phone than the text of the error. */
    fun forStorage(error: Throwable?): String =
        if (generateSequence(error) { it.cause }.take(5).any { "ENOSPC" in it.message.orEmpty() || "EDQUOT" in it.message.orEmpty() || "No space left" in it.message.orEmpty() }) NO_SPACE
        else "the file could not be stored on this device"

    private const val ADDRESS_IS_DEAD = "its address no longer works"
    private const val ADDRESS_IS_A_WEB_PAGE = "its address leads to a web page, not to a podcast feed"

    const val NO_CONNECTION = "there is no internet connection"

    /** Why a feed could not be updated. Completes "Podcast: ". */
    fun forFeed(error: Throwable, hasInternet: Boolean = true): String = when (error) {
        is FeedHttpException -> when (error.code) {
            404, 410 -> "$ADDRESS_IS_DEAD (error ${error.code})"
            401, 403 -> "its server refuses access (error ${error.code})"
            else     -> "its server answered with error ${error.code}"
        }
        is FeedUnreachableException -> forNoAnswer(error.cause, error.host, error.lookup, hasInternet)
        is FeedMovedElsewhereException -> "its address now leads to another podcast"
        is IOException -> forNoAnswer(error)
        // Without working internet it is the sign-in page of the Wi-Fi
        is NotAFeedException if error.isWebPage -> if (hasInternet) ADDRESS_IS_A_WEB_PAGE else NO_CONNECTION
        else           -> "its address does not give a podcast feed that the app can read"
    }

    /** Why a podcast could not be added, as a whole sentence. Trouble of another kind, such as a text without a link, says it itself. */
    fun forAdding(error: Throwable): String =
        if (error is IOException || error is NotAFeedException) sentence("This podcast could not be loaded", forFeed(error))
        else error.message ?: "This podcast could not be added."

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
