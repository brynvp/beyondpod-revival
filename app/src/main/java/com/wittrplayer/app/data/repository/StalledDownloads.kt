package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.repository.DownloadProgress.Stage

/**
 * Notices downloads that make no progress. A server that hangs keeps the connection open and says nothing, so only the
 * missing data shows it.
 *
 * Counts checks rather than time, so a phone that slept does not make a healthy download look stalled. A download that
 * waits for Wi-Fi, a connection or its turn is right to wait. Pure Kotlin, so the rules can be unit tested.
 *
 * @param checks after how many checks in a row without a new byte a download has stalled
 * @param checksWhenOthersWait the same for giving way to another download, as long as nothing has arrived. Halfway
 *                             through a file it takes four times as long, because giving way can mean starting again.
 */
class StalledDownloads(private val checks: Int, private val checksWhenOthersWait: Int = checks) {

    /** Episode IDs. No download is in both. */
    data class Result(val stalled: Set<Long>, val givesWay: Set<Long>)

    private class Seen(val bytes: Long, val times: Int)

    private val seen = mutableMapOf<Long, Seen>()

    /** This download starts anew, so what it did not receive before does not count against it. */
    fun forget(id: Long) { seen -= id }

    /**
     * Call this at a fixed interval with the downloads that run now, by episode.
     *
     * @param othersWait there are downloads that wait for a place
     */
    fun check(progress: Map<Long, DownloadProgress>, othersWait: Boolean = false): Result {
        seen.keys.retainAll(progress.keys)
        for ((id, now) in progress) {
            val before = seen[id]
            seen[id] = Seen(now.bytes, if (now.stage == Stage.RUNNING && before != null && before.bytes == now.bytes) before.times + 1 else 0)
        }
        fun times(id: Long) = seen.getValue(id).times
        val stalled = progress.keys.filter { times(it) >= checks }.toSet()
        val givesWay = if (!othersWait) emptySet() else progress.filter { (id, now) ->
            id !in stalled && now.stage == Stage.RUNNING && times(id) >= if (now.bytes > 0) checksWhenOthersWait * 4 else checksWhenOthersWait
        }.keys
        return Result(stalled, givesWay)
    }
}
