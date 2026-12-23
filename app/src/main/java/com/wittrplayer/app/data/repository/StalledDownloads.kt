package com.wittrplayer.app.data.repository

/**
 * Notices downloads that make no progress. Android's DownloadManager tries again for a quarter of an hour or more when a
 * server stops answering, and tells the app nothing in the meantime.
 *
 * Counts checks rather than time, so a phone that slept does not make a healthy download look stalled. A download that
 * waits for Wi-Fi, a connection or its turn is right to wait. Pure Kotlin, so the rules can be unit tested.
 *
 * @param checks after how many checks in a row without a new byte a download has stalled
 */
class StalledDownloads(private val checks: Int) {

    private class Seen(val bytes: Long, val times: Int)

    private val seen = mutableMapOf<Long, Seen>()

    /** Call this at a fixed interval with the downloads that run now, by system download ID. Returns those that have stalled. */
    fun check(progress: Map<Long, DownloadProgress>): Set<Long> {
        seen.keys.retainAll(progress.keys)
        return progress.filter { (id, now) ->
            val isTrying = now.stage == DownloadProgress.Stage.RUNNING || now.stage == DownloadProgress.Stage.RETRYING
            val before = seen[id]
            val times = if (isTrying && before != null && before.bytes == now.bytes) before.times + 1 else 0
            seen[id] = Seen(now.bytes, times)
            times >= checks
        }.keys
    }
}
