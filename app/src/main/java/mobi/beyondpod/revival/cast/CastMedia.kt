package mobi.beyondpod.revival.cast

import com.google.android.gms.cast.MediaStatus

/** What a Cast device can play and how to describe it. The device downloads the episode itself, so it needs its web address. */
object CastMedia {

    fun canCast(url: String): Boolean = url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)

    /** The content type for the receiver: the one in the feed, unless that is clearly no media type. */
    fun contentType(declared: String, url: String): String {
        val type = declared.substringBefore(';').trim().lowercase()
        return ALIASES[type]
            ?: type.takeIf { it.startsWith("audio/") || it.startsWith("video/") }
            ?: BY_EXTENSION[url.substringBefore('?').substringBefore('#').substringAfterLast('.').lowercase()]
            ?: "audio/mpeg"
    }

    private val ALIASES = mapOf(
        "audio/mp3" to "audio/mpeg", "audio/mpeg3" to "audio/mpeg", "audio/x-mp3" to "audio/mpeg",
        "audio/x-mpeg" to "audio/mpeg", "audio/mpg" to "audio/mpeg",
        "audio/m4a" to "audio/mp4", "audio/x-m4a" to "audio/mp4", "audio/mpeg4" to "audio/mp4",
        "video/x-m4v" to "video/mp4"
    )
    private val BY_EXTENSION = mapOf(
        "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "aac" to "audio/aac", "ogg" to "audio/ogg", "opus" to "audio/ogg",
        "wav" to "audio/wav", "flac" to "audio/flac", "mp4" to "video/mp4", "m4v" to "video/mp4"
    )
}

/**
 * Finds out when an episode on a Cast device has ended. The Cast player of Media3 never reports "ended", only that
 * nothing is playing. The device repeats its last status, so each episode that was loaded counts once.
 */
class CastEndDetector {
    enum class End { FINISHED, FAILED }

    private var isLoaded = false
    private var hasStarted = false

    /** Call when an episode is sent to the device, or when the device turns out to be playing one already. */
    fun onLoad() {
        isLoaded = true
        hasStarted = false
    }

    /** Call when the app stops or replaces the episode. */
    fun onStopped() {
        isLoaded = false
    }

    /** @return how the episode ended, the first time that the status says so */
    fun onStatus(playerState: Int, idleReason: Int): End? {
        if (!isLoaded) return null
        if (playerState != MediaStatus.PLAYER_STATE_IDLE && playerState != MediaStatus.PLAYER_STATE_UNKNOWN) {
            hasStarted = true
            return null
        }
        // Before the new episode starts, the status is still that of the one before it
        if (!hasStarted) return null
        return when (idleReason) {
            MediaStatus.IDLE_REASON_FINISHED -> End.FINISHED
            MediaStatus.IDLE_REASON_ERROR    -> End.FAILED
            else -> null
        }?.also { isLoaded = false }
    }

    /** The device reports an error by itself. @return the failure, unless nothing is loaded or it was reported before */
    fun onError(): End? = if (isLoaded) End.FAILED.also { isLoaded = false } else null
}
