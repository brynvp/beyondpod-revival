package com.wittrplayer.app.service

/**
 * Whether an episode that counts as played starts from the beginning when it is loaded. It counts as played from 90%, so
 * "played" alone does not say that it reached its end.
 */
object StartOverPolicy {

    /**
     * @param isPlayed       the episode is PLAYED
     * @param keepPosition   the caller asks to go on where it was, whatever its state
     * @param isPlayingNow   it is the episode that plays at this moment
     * @param isContinuing   a play button with nothing loaded goes on with the last episode, see below
     * @param positionMs     where it was left
     * @param durationMs     its length, or 0 when that is not known
     *
     * A tap on a played episode, next, previous and playing it after it ended start it again. A play button that finds
     * nothing loaded (the widget, a headset or the notification after Android ended the service) continues an episode that
     * was paused in its last tenth, as the same button does while the service is alive. Only one that reached its end
     * starts again then.
     */
    fun startsOver(isPlayed: Boolean, keepPosition: Boolean, isPlayingNow: Boolean, isContinuing: Boolean, positionMs: Long, durationMs: Long): Boolean {
        if (!isPlayed || keepPosition || isPlayingNow) return false
        val reachedItsEnd = positionMs <= 0L || durationMs <= 0L || positionMs >= durationMs - END_MS
        return !isContinuing || reachedItsEnd
    }

    private const val END_MS = 2_000L
}
