package com.wittrplayer.app.data.local.entity

/** How far the user is in a book, or in several together. */
data class BookProgress(val feedId: Long, val files: Int, val finished: Int, val started: Int, val durationMs: Long, val playedMs: Long) {

    val isStarted: Boolean get() = started > 0 || finished > 0
    val isFinished: Boolean get() = files > 0 && finished == files

    /** By time, or by the number of files when their length is not known. */
    val fraction: Float
        get() = when {
            isFinished     -> 1f
            durationMs > 0 -> (playedMs.toFloat() / durationMs).coerceIn(0f, 1f)
            files > 0      -> finished.toFloat() / files
            else           -> 0f
        }

    operator fun plus(other: BookProgress) = BookProgress(
        feedId, files + other.files, finished + other.finished, started + other.started, durationMs + other.durationMs, playedMs + other.playedMs
    )
}
