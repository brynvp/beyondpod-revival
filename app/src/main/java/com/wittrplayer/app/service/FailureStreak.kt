package com.wittrplayer.app.service

/**
 * Notices that streams fail one after the other with nothing playing in between. That is how it looks when the internet is
 * gone while the Wi-Fi is still there: every episode of Up next would fail in turn, and the place in it would be lost.
 * After [limit] such failures the player stops and goes back to the first of them (the owner's choice of 2026-12-25).
 */
class FailureStreak(private val limit: Int = 2) {
    private var firstFailed = -1L
    private var count = 0

    /** Something played, or the user asked for something. */
    fun reset() {
        count = 0
        firstFailed = -1L
    }

    /**
     * The stream of [episodeId] could not be reached. Returns the episode to go back to when it is time to stop, or null
     * when the next one gets its chance.
     */
    fun failed(episodeId: Long): Long? {
        if (count == 0) firstFailed = episodeId
        count++
        if (count < limit) return null
        return firstFailed.also { reset() }
    }
}
