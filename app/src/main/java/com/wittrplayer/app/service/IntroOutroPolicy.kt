package com.wittrplayer.app.service

/** Where to start and stop an episode of a feed with "Skip the start of every episode" or "Skip the end of every episode" (§7.1). */
object IntroOutroPolicy {

    /** What the settings screen offers, in seconds. */
    val SECONDS = listOf(0, 5, 10, 15, 20, 30, 45, 60, 75, 90, 105, 120)

    /**
     * @param savedMs    where the user stopped, or 0 to start from the beginning
     * @param durationMs 0 or less when it is not known
     * @return [savedMs], or the end of the intro when that is later
     */
    fun startPosition(savedMs: Long, introSeconds: Int, outroSeconds: Int, durationMs: Long): Long =
        if (fits(introSeconds, outroSeconds, durationMs)) maxOf(savedMs, introSeconds.coerceAtLeast(0) * 1000L) else savedMs

    /** Where the outro starts, or null when there is nothing to skip. */
    fun outroStart(introSeconds: Int, outroSeconds: Int, durationMs: Long): Long? =
        if (outroSeconds > 0 && durationMs > 0 && fits(introSeconds, outroSeconds, durationMs)) durationMs - outroSeconds * 1000L
        else null

    /** An episode that the intro and outro would leave nothing of, such as a short trailer, plays in full. */
    private fun fits(introSeconds: Int, outroSeconds: Int, durationMs: Long): Boolean =
        durationMs <= 0 || (introSeconds.coerceAtLeast(0) + outroSeconds.coerceAtLeast(0)) * 1000L < durationMs
}

/**
 * Tells when playback runs into the outro. Seeking into it does not count: the user wants to hear it, and so does
 * somebody who continues an episode that was stopped there.
 */
class OutroDetector {
    private var wasBefore = false

    /** Call for a new episode and for every seek. */
    fun reset() {
        wasBefore = false
    }

    /** Call regularly while playing. True once, when playback has passed [outroStartMs] by itself. */
    fun hasReached(positionMs: Long, outroStartMs: Long?): Boolean {
        if (outroStartMs == null) return false
        if (positionMs < outroStartMs) {
            wasBefore = true
            return false
        }
        return wasBefore.also { wasBefore = false }
    }
}
