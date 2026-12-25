package com.wittrplayer.app.data.parser

/** A time in the notes of an episode, from [start] until [end] in the text, such as "13:17" or "1:02:30". */
data class Timecode(val start: Int, val end: Int, val positionMs: Long)

/** Finds the timecodes in show notes that the user can tap to play the episode from there. */
object Timecodes {
    // Minutes and seconds, or hours, minutes and seconds. Not a part of a longer number, a ratio or a time of day
    private val TIME = Regex("""(?<![\d:.,])(?:(\d{1,2}):)?(\d{1,3}):([0-5]\d)(?![\d:]|\.\d|\s?(?:[ap]\.?m\b))""", RegexOption.IGNORE_CASE)

    /**
     * Only times inside the episode: "10:30" in the notes of an episode of ten minutes is something else. Without a known length nothing
     * is offered.
     *
     * @param links what is a link already keeps being one
     */
    fun find(text: String, durationMs: Long, links: List<TextLink> = emptyList()): List<Timecode> {
        if (durationMs <= 0) return emptyList()
        return TIME.findAll(text).mapNotNull { match ->
            val (hours, minutes, seconds) = match.destructured
            if (hours.isNotEmpty() && minutes.length > 2 || hours.isNotEmpty() && minutes.toInt() > 59) return@mapNotNull null
            val position = ((hours.toLongOrNull() ?: 0L) * 3600 + minutes.toLong() * 60 + seconds.toLong()) * 1000
            val end = match.range.last + 1
            if (position >= durationMs || links.any { match.range.first < it.end && it.start < end }) null
            else Timecode(match.range.first, end, position)
        }.toList()
    }
}
