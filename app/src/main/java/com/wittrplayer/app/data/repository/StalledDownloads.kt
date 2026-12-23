package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.repository.DownloadProgress.Stage

/**
 * Notices downloads that make no progress. Android's DownloadManager tries again for a quarter of an hour or more when a
 * server stops answering, and tells the app nothing in the meantime. It also downloads only a few files at a time, so
 * such a download can hold up all others.
 *
 * Counts checks rather than time, so a phone that slept does not make a healthy download look stalled. A download that
 * waits for Wi-Fi, a connection or its turn is right to wait. Pure Kotlin, so the rules can be unit tested.
 *
 * @param checks after how many checks in a row without a new byte a download has stalled
 * @param checksWhenOthersWait the same for giving way to another download, as long as nothing has arrived. Halfway
 *                             through a file it takes four times as long, because giving way means starting again.
 */
class StalledDownloads(private val checks: Int, private val checksWhenOthersWait: Int = checks) {

    /** System download IDs. No download is in both. */
    data class Result(val stalled: Set<Long>, val givesWay: Set<Long>)

    private class Seen(val bytes: Long, val times: Int)

    private val seen = mutableMapOf<Long, Seen>()

    /**
     * Call this at a fixed interval with the downloads that the system has now, by system download ID.
     *
     * @param othersWait there are downloads that the system does not have yet
     */
    fun check(progress: Map<Long, DownloadProgress>, othersWait: Boolean = false): Result {
        seen.keys.retainAll(progress.keys)
        for ((id, now) in progress) {
            val isTrying = now.stage == Stage.RUNNING || now.stage == Stage.RETRYING
            val before = seen[id]
            seen[id] = Seen(now.bytes, if (isTrying && before != null && before.bytes == now.bytes) before.times + 1 else 0)
        }
        fun times(id: Long) = seen.getValue(id).times
        val stalled = progress.keys.filter { times(it) >= checks }.toSet()
        val isCrowded = othersWait || progress.values.any { it.stage == Stage.WAITING }
        // One that waits to try again holds no place
        val givesWay = if (!isCrowded) emptySet() else progress.filter { (id, now) ->
            id !in stalled && now.stage == Stage.RUNNING && times(id) >= if (now.bytes > 0) checksWhenOthersWait * 4 else checksWhenOthersWait
        }.keys
        return Result(stalled, givesWay)
    }
}
