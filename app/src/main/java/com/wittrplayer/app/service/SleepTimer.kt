package com.wittrplayer.app.service

/** When playback pauses by itself. [PlaybackService] owns the running one, in [PlaybackStateHolder.sleepTimer]. */
sealed interface SleepTimer {

    data object Off : SleepTimer

    /** Pauses when the episode that is playing by then has ended, instead of going on with the next one. */
    data object EndOfEpisode : SleepTimer

    /** @param endsAt on the clock of `SystemClock.elapsedRealtime`, which the user cannot change */
    data class At(val endsAt: Long) : SleepTimer {
        fun remaining(now: Long): Long = (endsAt - now).coerceAtLeast(0L)
    }

    /** "+5 min" for a timer that counts down. The others stay as they are. */
    fun extended(byMs: Long): SleepTimer = if (this is At) At(endsAt + byMs) else this

    companion object {
        val MINUTES = listOf(5, 10, 15, 30, 45, 60, 90)
        const val EXTRA_MINUTES = 5
        private const val MAX_MINUTES = 24 * 60

        /** What the user typed as a custom duration, or null when it is no whole number of minutes up to a day. */
        fun parseMinutes(text: String): Int? = text.trim().toIntOrNull()?.takeIf { it in 1..MAX_MINUTES }
    }
}
