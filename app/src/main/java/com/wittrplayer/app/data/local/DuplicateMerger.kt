package com.wittrplayer.app.data.local

import androidx.sqlite.db.SupportSQLiteDatabase
import com.wittrplayer.app.data.network.FeedUrl
import org.json.JSONArray
import org.json.JSONException
import java.io.File

/**
 * Merges feeds with the same address and episodes with the same GUID, so that the database can allow each only once.
 * [WittrPlayerDatabase.MIGRATION_13_14] uses [mergeAll], so everything but [mergeTwo] must keep working on version 13 of
 * the tables: do not use the entities or DAOs here.
 *
 * Nothing the user did is lost. Episodes keep the furthest play state, the best download and every flag that is set on
 * one of them. My Episodes, the queue, playlists and categories then point to the feed or episode that stays. A feed
 * has settings of its own, which cannot be combined: those of the feed that was used most stay.
 */
internal class DuplicateMerger(private val db: SupportSQLiteDatabase) {

    /** Expects the column `urlKey` and fills it in. */
    fun mergeAll() {
        fillInUrlKeys()
        val merged = mergeFeeds()
        if (merged.isNotEmpty()) updatePlaylistRules(merged)
        fillInMissingGuids()
        mergeEpisodes()
    }

    /**
     * Merges two feeds of today's database, because one has moved to the address of the other. Call it in a transaction.
     * The feed that stays also takes over the settings that it did not have itself.
     *
     * @param playingEpisodeId an episode that must keep its ID, because the player is using it
     * @return the feed that stays. Its address is not changed.
     */
    fun mergeTwo(first: Long, second: Long, playingEpisodeId: Long): Long {
        val (keep, duplicate) = mostUsedFirst("f.id IN (?, ?)", first, second)
        val filled = OWN_SETTINGS.joinToString { "$it = COALESCE($it, (SELECT $it FROM feeds WHERE id = ?1))" }
        db.execSQL("UPDATE feeds SET $filled WHERE id = ?2", arrayOf(duplicate, keep))
        for ((column, none) in listOf("downloadStrategy" to "'GLOBAL'", "playbackVolumeBoost" to "0")) db.execSQL(
            "UPDATE feeds SET $column = (SELECT $column FROM feeds WHERE id = ?) WHERE id = ? AND $column = $none", arrayOf(duplicate, keep)
        )
        // The user still wants updates of one of them, so the updates stay stopped only when they were for both
        db.execSQL("UPDATE feeds SET autoUpdate = NULL WHERE id = ? AND (SELECT autoUpdate FROM feeds WHERE id = ?) IS NOT 0", arrayOf(keep, duplicate))
        // A GUID may be there once per feed, so the pairs go before the rest moves
        rows("SELECT guid FROM episodes WHERE feedId IN (?, ?) GROUP BY guid HAVING COUNT(*) > 1", keep, duplicate).forEach { (guid) ->
            val pair = rows("SELECT $EPISODE_COLUMNS FROM episodes WHERE feedId IN (?, ?) AND guid = ?", keep, duplicate, guid)
            mergeEpisodes(pair.map(::Episode), playingEpisodeId)
        }
        db.execSQL("UPDATE episodes SET feedId = ? WHERE feedId = ?", arrayOf(keep, duplicate))
        // Which one stays can depend on which one loaded first. The place in the list may not, so the earlier place counts.
        val isDuplicateFirst = rows("SELECT 1 FROM feeds k, feeds d WHERE k.id = ? AND d.id = ? AND d.sortOrder < k.sortOrder", keep, duplicate).isNotEmpty()
        val itsCategory = rows("SELECT primaryCategoryId FROM feeds WHERE id = ?", duplicate).single().single()?.toLong()
        moveCategories(from = duplicate, to = keep)
        if (isDuplicateFirst) {
            db.execSQL("UPDATE feeds SET sortOrder = (SELECT sortOrder FROM feeds WHERE id = ?) WHERE id = ?", arrayOf(duplicate, keep))
            if (itsCategory != null) makePrimary(keep, itsCategory)
        }
        db.execSQL("UPDATE former_addresses SET feedId = ? WHERE feedId = ?", arrayOf(keep, duplicate))
        db.execSQL("DELETE FROM feeds WHERE id = ?", arrayOf(duplicate))
        updatePlaylistRules(mapOf(duplicate to keep))
        return keep
    }

    // ── Feeds ─────────────────────────────────────────────────────────────────

    private fun fillInUrlKeys() = rows("SELECT id, url FROM feeds").forEach { (id, url) ->
        db.execSQL("UPDATE feeds SET urlKey = ? WHERE id = ?", arrayOf(FeedUrl.key(url.orEmpty()), id))
    }

    /** The feeds for which [where] holds. The one the user did most with comes first. */
    private fun mostUsedFirst(where: String, vararg args: Any?): List<Long> = rows(
        """
        SELECT f.id FROM feeds f WHERE $where
        ORDER BY f.isHidden, (
            SELECT COUNT(*) FROM episodes e WHERE e.feedId = f.id AND (
                e.playState != 'NEW' OR e.playPosition > 0 OR e.isStarred OR e.isProtected OR e.isInMyEpisodes
                OR e.downloadState IN ('DOWNLOADED', 'DOWNLOADING')
            )
        ) DESC, f.lastUpdated DESC, f.id
        """, *args
    ).map { it[0]!!.toLong() }

    /** Returns the ID of the feed that stays for each one that went. */
    private fun mergeFeeds(): Map<Long, Long> = buildMap {
        rows("SELECT urlKey FROM feeds GROUP BY urlKey HAVING COUNT(*) > 1").forEach { (key) ->
            val ids = mostUsedFirst("f.urlKey = ?", key)
            val keep = ids.first()
            ids.drop(1).forEach { duplicate ->
                db.execSQL("UPDATE episodes SET feedId = ? WHERE feedId = ?", arrayOf(keep, duplicate))
                moveCategories(from = duplicate, to = keep)
                db.execSQL("DELETE FROM feeds WHERE id = ?", arrayOf(duplicate))
                put(duplicate, keep)
            }
        }
    }

    /**
     * A feed shows one primary and one secondary category. If the two feeds have more than that together, the links stay
     * as secondary ones, so playlists and lists of those categories still include the feed.
     */
    private fun moveCategories(from: Long, to: Long) {
        fun columns(feedId: Long) =
            rows("SELECT primaryCategoryId, secondaryCategoryId FROM feeds WHERE id = ?", feedId).single().map { it?.toLong() }
        val (oldPrimary, oldSecondary) = columns(to)
        val links = rows("SELECT categoryId FROM feed_category_cross_ref WHERE feedId = ? ORDER BY isPrimary DESC", from)
            .map { it[0]!!.toLong() }
        val candidates = (columns(from) + links).filterNotNull().distinct()

        val primary = oldPrimary ?: candidates.firstOrNull { it != oldSecondary }
        val secondary = oldSecondary ?: candidates.firstOrNull { it != primary }
        db.execSQL(
            "UPDATE feeds SET primaryCategoryId = ?, secondaryCategoryId = ? WHERE id = ?", arrayOf<Any?>(primary, secondary, to)
        )
        db.execSQL("DELETE FROM feed_category_cross_ref WHERE feedId = ?", arrayOf(from))
        candidates.forEach { category ->
            db.execSQL(
                "INSERT OR IGNORE INTO feed_category_cross_ref (feedId, categoryId, isPrimary) " +
                    "SELECT ?, id, ? FROM categories WHERE id = ?",
                arrayOf(to, if (category == primary) 1 else 0, category)
            )
        }
    }

    /** The feed is in [category] already. Its old primary category becomes the secondary one. */
    private fun makePrimary(feedId: Long, category: Long) {
        db.execSQL(
            "UPDATE feeds SET secondaryCategoryId = primaryCategoryId, primaryCategoryId = ? WHERE id = ? AND primaryCategoryId != ?",
            arrayOf(category, feedId, category)
        )
        db.execSQL("UPDATE feed_category_cross_ref SET isPrimary = (categoryId = ?) WHERE feedId = ?", arrayOf(category, feedId))
    }

    private fun updatePlaylistRules(merged: Map<Long, Long>) =
        rows("SELECT id, rulesJson FROM smart_playlists").forEach { (id, json) ->
            val updated = PlaylistRules.replaceFeedIds(json.orEmpty(), merged)
            if (updated != json) db.execSQL("UPDATE smart_playlists SET rulesJson = ? WHERE id = ?", arrayOf(updated, id))
        }

    // ── Episodes ──────────────────────────────────────────────────────────────

    /** Episodes without a GUID are no duplicates of each other. The app uses the address then, so this does too. */
    private fun fillInMissingGuids() {
        db.execSQL("""
            UPDATE episodes SET guid = url WHERE trim(guid) = '' AND trim(url) != ''
            AND NOT EXISTS (SELECT 1 FROM episodes o WHERE o.feedId = episodes.feedId AND o.guid = episodes.url)
        """)
        db.execSQL("UPDATE episodes SET guid = 'no-guid-' || id WHERE trim(guid) = ''")
    }

    private fun mergeEpisodes() =
        rows("SELECT feedId, guid FROM episodes GROUP BY feedId, guid HAVING COUNT(*) > 1").forEach { (feedId, guid) ->
            mergeEpisodes(rows("SELECT $EPISODE_COLUMNS FROM episodes WHERE feedId = ? AND guid = ?", feedId!!, guid!!).map(::Episode))
        }

    private class Episode(row: List<String?>) {
        val id = row[0]!!.toLong()
        val playState = row[1]!!
        val playPosition = row[2]!!.toLong()
        val playedFraction = row[3]!!.toDouble()
        val playCount = row[4]!!.toInt()
        val lastPlayed = row[5]?.toLong()
        val isStarred = row[6] == "1"
        val isProtected = row[7] == "1"
        val isArchived = row[8] == "1"
        val isInMyEpisodes = row[9] == "1"
        val addedToMyEpisodes = row[10]?.toLong()
        val isManualDownload = row[11] == "1"
        val replayPending = row[12] == "1"
        val downloadState = row[13]!!
        val localFilePath = row[14]
        val hasDownloadId = row[15] != null

        val isPlayed get() = playState == "PLAYED"

        /** A folder feed has content addresses, which are not looked up here. */
        val downloadRank = when (downloadState) {
            "DOWNLOADED" -> if (localFilePath != null && (localFilePath.startsWith("content:") || File(localFilePath).exists())) 6 else 4
            "DOWNLOADING" -> 5
            "QUEUED" -> if (hasDownloadId) 5 else 1   // without one it only waits to be streamed
            "DELETED" -> 3   // the user or cleanup got rid of it, so auto-download must not fetch it again
            "FAILED" -> 2
            else -> 0
        }
    }

    private fun mergeEpisodes(all: List<Episode>, playingEpisodeId: Long = -1L) {
        val keep = all.sortedWith(
            compareByDescending<Episode> { it.id == playingEpisodeId }.thenByDescending { it.downloadRank }.thenBy { it.isArchived }
                .thenByDescending { PLAY_STATES.indexOf(it.playState) }.thenBy { it.id }
        ).first()
        val playState = all.maxBy { PLAY_STATES.indexOf(it.playState) }.playState
        val furthest = all.maxBy { it.playPosition }
        // The user downloaded a copy they had not played, so the file waits to be played even if another copy was finished
        val waitsForReplay = playState == "PLAYED" && all.any {
            if (it.isPlayed) it.replayPending else it.downloadState == "DOWNLOADED" && it.isManualDownload
        }
        db.execSQL(
            """
            UPDATE episodes SET playState = ?, playPosition = ?, playedFraction = ?, playCount = ?, lastPlayed = ?,
                isStarred = ?, isProtected = ?, isArchived = ?, isInMyEpisodes = ?, addedToMyEpisodes = ?,
                isManualDownload = ?, replayPending = ?
            WHERE id = ?
            """,
            arrayOf<Any?>(
                playState, furthest.playPosition, furthest.playedFraction, all.sumOf { it.playCount }, all.mapNotNull { it.lastPlayed }.maxOrNull(),
                all.any { it.isStarred }.sql, all.any { it.isProtected }.sql, all.all { it.isArchived }.sql,
                all.any { it.isInMyEpisodes }.sql, all.mapNotNull { it.addedToMyEpisodes }.minOrNull(),
                all.any { it.isManualDownload }.sql, waitsForReplay.sql,
                keep.id
            )
        )
        // The copy that stays is the one that plays, which need not be the one with the file
        val downloaded = all.maxBy { it.downloadRank }.takeIf { it !== keep && it.downloadRank == 6 && keep.downloadRank < 5 }
        if (downloaded != null) db.execSQL(
            """
            UPDATE episodes SET
                downloadState = (SELECT d.downloadState FROM episodes d WHERE d.id = ?1),
                localFilePath = (SELECT d.localFilePath FROM episodes d WHERE d.id = ?1),
                fileSizeBytes = (SELECT d.fileSizeBytes FROM episodes d WHERE d.id = ?1),
                downloadedAt = (SELECT d.downloadedAt FROM episodes d WHERE d.id = ?1)
            WHERE id = ?2
            """,
            arrayOf<Any?>(downloaded.id, keep.id)
        )
        all.filter { it !== keep }.forEach { duplicate ->
            movePlaylistEntries(from = duplicate.id, to = keep.id)
            db.execSQL("UPDATE queue_snapshot_items SET episodeId = ? WHERE episodeId = ?", arrayOf(keep.id, duplicate.id))
            db.execSQL("DELETE FROM episodes WHERE id = ?", arrayOf(duplicate.id))
        }
    }

    /** The earliest place counts, and an episode that the user added themselves stays one that the user added. */
    private fun movePlaylistEntries(from: Long, to: Long) {
        db.execSQL(
            """
            UPDATE manual_playlist_episodes SET
                position = min(position, (SELECT d.position FROM manual_playlist_episodes d
                    WHERE d.episodeId = ?1 AND d.playlistId = manual_playlist_episodes.playlistId)),
                isAutoAdded = min(isAutoAdded, (SELECT d.isAutoAdded FROM manual_playlist_episodes d
                    WHERE d.episodeId = ?1 AND d.playlistId = manual_playlist_episodes.playlistId))
            WHERE episodeId = ?2 AND playlistId IN (SELECT playlistId FROM manual_playlist_episodes WHERE episodeId = ?1)
            """, arrayOf(from, to)
        )
        db.execSQL("UPDATE OR IGNORE manual_playlist_episodes SET episodeId = ? WHERE episodeId = ?", arrayOf(to, from))
        db.execSQL("DELETE FROM manual_playlist_episodes WHERE episodeId = ?", arrayOf(from))
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private val Boolean.sql get() = if (this) 1 else 0

    private fun rows(sql: String, vararg args: Any?): List<List<String?>> = db.query(sql, args).use { c ->
        buildList { while (c.moveToNext()) add(List(c.columnCount) { c.getString(it) }) }
    }

    private companion object {
        /** The columns of a feed in which null means that the user chose nothing. */
        val OWN_SETTINGS = listOf(
            "updateIntervalMinutes", "updateSchedule", "downloadCount", "maxEpisodesToKeep", "downloadOnlyOnWifi",
            "autoAddToMyEpisodes", "autoDeletePlayed", "newerEpisodeNext", "playbackSpeed", "skipIntroSeconds", "skipOutroSeconds",
            "episodeSortOrder", "episodeFilter", "customImagePath", "maxTrackAgeDays"
        )

        /** From least to most that is worth keeping. */
        val PLAY_STATES = listOf("NEW", "SKIPPED", "IN_PROGRESS", "PLAYED")

        const val EPISODE_COLUMNS = "id, playState, playPosition, playedFraction, playCount, lastPlayed, isStarred, isProtected, " +
            "isArchived, isInMyEpisodes, addedToMyEpisodes, isManualDownload, replayPending, downloadState, localFilePath, downloadId"
    }
}

/** Changes the stored rules of a playlist without the classes for them, so that old versions can be read as well. */
internal object PlaylistRules {

    /** Points blocks and rules for a feed in [replacements] to the other feed. Returns [json] itself when nothing changes. */
    fun replaceFeedIds(json: String, replacements: Map<Long, Long>): String {
        val rules = try { JSONArray(json) } catch (_: JSONException) { return json }
        var changed = false
        for (i in 0 until rules.length()) {
            val rule = rules.optJSONObject(i) ?: continue
            if (rule.optString("source") == "FEED") replacements[rule.optLong("sourceId")]?.let {
                rule.put("sourceId", it)
                changed = true
            }
            if (rule.optString("field") == "FEED_ID") replacements[rule.optString("value").toLongOrNull()]?.let {
                rule.put("value", it.toString())
                changed = true
            }
        }
        return if (changed) rules.toString() else json
    }
}
