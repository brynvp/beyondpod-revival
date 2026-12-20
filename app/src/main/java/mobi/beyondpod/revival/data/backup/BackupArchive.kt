package mobi.beyondpod.revival.data.backup

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import androidx.datastore.preferences.core.MutablePreferences
import androidx.sqlite.db.SupportSQLiteDatabase
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import com.google.gson.stream.MalformedJsonException
import mobi.beyondpod.revival.data.local.PlaylistRules
import mobi.beyondpod.revival.data.local.entity.DownloadStateEnum
import mobi.beyondpod.revival.data.local.entity.DownloadStrategy
import mobi.beyondpod.revival.data.local.entity.EpisodeSortOrder
import mobi.beyondpod.revival.data.local.entity.OnEmptyAction
import mobi.beyondpod.revival.data.local.entity.PlayState
import mobi.beyondpod.revival.data.local.entity.PlaylistRuleMode
import mobi.beyondpod.revival.data.network.FeedUrl
import org.json.JSONException
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Why a backup cannot be made or restored, worded for the user. */
class BackupException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** One row of a table, by column. A value is a Long, a Double, a String or null. */
private typealias Row = MutableMap<String, Any?>

private const val DAMAGED = "This backup is damaged or incomplete. Nothing was changed."

/**
 * A full backup: a ZIP file with a manifest and one JSON file for each table, with its rows as they are in the database.
 *
 * Because rows are read by column name, a table can get a new column without a new format: an old backup leaves it at
 * its default, and an old app ignores it. Raise [FORMAT_VERSION] for any other change. Every older version must stay
 * readable.
 *
 * Version 1 was made by builds before 2026-12-20. It has no episodes, only the state of each one by feed address and GUID.
 */
class BackupArchive private constructor(private val zip: ZipFile, manifest: Map<String, String>) : Closeable {

    val formatVersion = manifest.getValue(KEY_FORMAT).toInt()
    val createdAt: Long? = manifest[KEY_DATE]?.toLongOrNull()
    val feedCount: Int? = manifest[KEY_FEEDS]?.toIntOrNull()
    val episodeCount: Int? = manifest[KEY_EPISODES]?.toIntOrNull()

    override fun close() = zip.close()

    /** The settings in this backup. They replace all current ones, except for version 1, which never held any. */
    fun settings(): (MutablePreferences) -> Unit = orDamaged {
        val entry = zip.getEntry(SETTINGS) ?: throw BackupException(DAMAGED)
        val text = zip.getInputStream(entry).use { it.readBytes().toString(Charsets.UTF_8) }
        SettingsBackup.parse(text, replace = formatVersion > 1)
    }

    /** Replaces everything in [db] by this backup. Call it in a transaction, because it throws when a row is unusable. */
    fun restoreInto(db: SupportSQLiteDatabase, files: FileCheck) = orDamaged {
        TABLES.asReversed().forEach { db.execSQL("DELETE FROM `${it.name}`") }
        Restorer(db, files).run { if (formatVersion == 1) version1() else current() }
    }

    /** Tells which files a restored episode can still use on this phone. */
    interface FileCheck {
        /** True when [path] is a download of this app that exists. Never trust the path: anyone can write a backup. */
        fun isDownload(path: String): Boolean

        /** The addresses of the files in a folder that the user added as a feed. Empty without access to it. */
        fun filesInFolder(folder: String): Set<String>
    }

    // ── Restoring ─────────────────────────────────────────────────────────────

    /** Rows keep their IDs, so everything that refers to another row stays right, the rules of playlists as well. */
    private inner class Restorer(private val db: SupportSQLiteDatabase, private val files: FileCheck) {

        private val feedIds = mutableMapOf<String, Long>()          // by FeedUrl.key
        private val mergedFeeds = mutableMapOf<Long, Long>()        // version 1 could have a feed twice
        private val folders = mutableMapOf<Long, Set<String>>()     // the files of each folder feed
        private val categoryIds = mutableSetOf<Long>()
        private val episodeIds = mutableSetOf<Long>()

        fun current() {
            feedsAndPlaylists()
            val knownFeeds = feedIds.values.toSet()
            val episodes = Inserter("episodes")
            rows(EPISODES) { row ->
                if (row.long("feedId") in knownFeeds) {
                    episodeIds += row.id()
                    forgetMissingFile(row)
                    episodes.insert(row)
                }
            }
            val listed = Inserter("manual_playlist_episodes")
            rows(PLAYLIST_EPISODES) { if (it.long("episodeId") in episodeIds) listed.insert(it) }

            val queue = Inserter("queue_snapshots")
            rows(QUEUE) { queue.insert(it) }
            val queueItems = Inserter("queue_snapshot_items")
            rows(QUEUE_ITEMS) { row ->
                val path = row["localFilePathSnapshot"] as? String
                if (path != null && !files.isDownload(path)) row["localFilePathSnapshot"] = null
                queueItems.insert(row)
            }
        }

        /**
         * The episodes themselves come with the next update, which finds the rows made here by their GUID. An episode
         * that has left the podcast by then keeps only its state. The queue of this version cannot be restored: it is a
         * list of audio addresses, and nothing in the file says which episode has which address.
         */
        fun version1() {
            feedsAndPlaylists()
            val episodes = Inserter("episodes")
            val seen = mutableSetOf<Pair<Long, String>>()
            read(EPISODE_STATES) { json ->
                json.beginObject()
                while (json.hasNext()) {
                    val key = json.nextName()
                    val row = json.row()
                    val feedId = feedIds[FeedUrl.key(key.substringBefore("|"))] ?: continue
                    val guid = key.substringAfter("|")
                    val isUnused = row["playState"] == PlayState.NEW.name && row.long("playPositionMs") == 0L &&
                        row.long("isStarred") == 0L && row.long("isProtected") == 0L
                    if (isUnused || guid.isBlank() || !seen.add(feedId to guid)) continue
                    row["playPosition"] = row.remove("playPositionMs")
                    row["feedId"] = feedId
                    row["guid"] = guid
                    row["title"] = "Episode without details"
                    row["downloadState"] = DownloadStateEnum.NOT_DOWNLOADED.name
                    episodes.insert(row)
                }
                json.endObject()
            }
        }

        private fun feedsAndPlaylists() {
            val categories = Inserter("categories")
            rows(CATEGORIES) { row ->
                categoryIds += row.id()
                categories.insert(row)
            }

            val feeds = Inserter("feeds")
            rows(FEEDS) { row ->
                val key = FeedUrl.key(row["url"] as? String ?: throw BackupException(DAMAGED))
                val known = feedIds[key]
                if (known != null) {
                    mergedFeeds[row.id()] = known
                } else {
                    feedIds[key] = row.id()
                    row["urlKey"] = key
                    for (column in listOf("primaryCategoryId", "secondaryCategoryId")) {
                        if (row.long(column) !in categoryIds) row[column] = null
                    }
                    // Version 1 has no episodes, so the next update finds all of them. They are not new.
                    if (formatVersion == 1) row["lastUpdated"] = 0L
                    if (row.long("isVirtualFeed") == 1L) {
                        folders[row.id()] = (row["virtualFeedFolderPath"] as? String)?.let(files::filesInFolder).orEmpty()
                    }
                    feeds.insert(row)
                }
            }

            val knownFeeds = feedIds.values.toSet()
            val links = Inserter("feed_category_cross_ref", SQLiteDatabase.CONFLICT_IGNORE)
            rows(FEED_CATEGORIES) { row ->
                val feedId = row.long("feedId").let { mergedFeeds[it] ?: it }
                row["feedId"] = feedId
                if (feedId in knownFeeds && row.long("categoryId") in categoryIds) links.insert(row)
            }

            val playlists = mutableListOf<Row>()
            rows(PLAYLISTS) { playlists += it }
            // Builds before P2-18 marked all five standard playlists as My Episodes
            val marked = playlists.filter { it.long("isDefault") == 1L }
            val myEpisodes = marked.firstOrNull { "IS_IN_MY_EPISODES" in it["rulesJson"].toString() }
                ?: marked.minByOrNull { it.long("sortOrder") ?: 0L }
            val inserter = Inserter("smart_playlists")
            playlists.forEach { row ->
                row["isDefault"] = if (row === myEpisodes) 1L else 0L
                row["rulesJson"] = PlaylistRules.replaceFeedIds(row["rulesJson"] as? String ?: "[]", mergedFeeds)
                inserter.insert(row)
            }
        }

        /** The backup has no audio. An episode stays downloaded only when its file is still on this phone. */
        private fun forgetMissingFile(row: Row) {
            val state = row["downloadState"]
            val path = row["localFilePath"] as? String
            val folder = folders[row.long("feedId")]
            val hasFile = state == DownloadStateEnum.DOWNLOADED.name && path != null &&
                (if (folder != null) path in folder else files.isDownload(path))
            val isOnlyStreamed = state == DownloadStateEnum.QUEUED.name && row["downloadId"] == null
            row["downloadId"] = null   // the number of a download on the phone that made the backup
            if (hasFile) return

            row["localFilePath"] = null
            row["downloadedAt"] = null
            for (column in listOf("downloadProgress", "downloadBytesDownloaded", "downloadTotalBytes")) row[column] = 0L
            val hasOrWantsFile = state in
                listOf(DownloadStateEnum.DOWNLOADED.name, DownloadStateEnum.DOWNLOADING.name, DownloadStateEnum.QUEUED.name)
            if (hasOrWantsFile && !isOnlyStreamed) row["downloadState"] = DownloadStateEnum.NOT_DOWNLOADED.name
        }

        /** Inserts rows into [table]. Values for columns that the table does not have are ignored. */
        private inner class Inserter(private val table: String, private val onConflict: Int = SQLiteDatabase.CONFLICT_ABORT) {
            private val columns = db.query("PRAGMA table_info(`$table`)").use { c ->
                buildList {
                    while (c.moveToNext()) add(Column(c.getString(1), c.getString(2), c.getInt(3) == 1, !c.isNull(4)))
                }
            }

            fun insert(row: Row) {
                val values = ContentValues(columns.size)
                for (column in columns) {
                    val value = row[column.name]
                    val allowed = ENUMS["$table.${column.name}"]
                    if (allowed != null && value !in allowed && (value != null || column.isRequired)) throw BackupException(DAMAGED)
                    when {
                        value is Long   -> values.put(column.name, value)
                        value is Double -> values.put(column.name, value)
                        value is String -> values.put(column.name, value)
                        // SQLite fills these in
                        column.hasDefault || !column.isRequired || column.name == "id" -> Unit
                        column.type == "TEXT" -> values.put(column.name, "")
                        else -> values.put(column.name, 0L)
                    }
                }
                db.insert(table, onConflict, values)
            }
        }

        private fun Row.long(column: String): Long? = this[column] as? Long
        private fun Row.id(): Long = long("id") ?: throw BackupException(DAMAGED)
    }

    private class Column(val name: String, val type: String, val isRequired: Boolean, val hasDefault: Boolean)

    private inline fun read(entry: String, block: (JsonReader) -> Unit) {
        val found = zip.getEntry(entry) ?: throw BackupException(DAMAGED)
        JsonReader(zip.getInputStream(found).bufferedReader()).use(block)
    }

    private inline fun rows(entry: String, block: (Row) -> Unit) = read(entry) { json ->
        json.beginArray()
        while (json.hasNext()) block(json.row())
        json.endArray()
    }

    companion object {
        const val FORMAT_VERSION = 2

        private const val MANIFEST = "BackupManifest.txt"
        private const val KEY_FORMAT = "BackupFormatVersion"
        private const val KEY_DATE = "BackupDate"
        private const val KEY_FEEDS = "FeedCount"
        private const val KEY_EPISODES = "EpisodeCount"

        private const val CATEGORIES = "categories.json"
        private const val FEEDS = "feeds.json"
        private const val FEED_CATEGORIES = "feed_categories.json"
        private const val PLAYLISTS = "smart_playlists.json"
        private const val EPISODES = "episodes.json"
        private const val PLAYLIST_EPISODES = "playlist_episodes.json"
        private const val QUEUE = "queue.json"
        private const val QUEUE_ITEMS = "queue_items.json"
        private const val SETTINGS = "settings.json"
        private const val EPISODE_STATES = "episode_states.json"   // version 1 only

        private class Table(val name: String, val entry: String, val where: String = "1")

        /** In the order in which they can be filled. Only the active queue is worth keeping. */
        private val TABLES = listOf(
            Table("categories", CATEGORIES),
            Table("feeds", FEEDS),
            Table("feed_category_cross_ref", FEED_CATEGORIES),
            Table("smart_playlists", PLAYLISTS),
            Table("episodes", EPISODES),
            Table("manual_playlist_episodes", PLAYLIST_EPISODES),
            Table("queue_snapshots", QUEUE, "isActive = 1"),
            Table("queue_snapshot_items", QUEUE_ITEMS, "snapshotId IN (SELECT id FROM queue_snapshots WHERE isActive = 1)")
        )

        private inline fun <reified E : Enum<E>> names(): Set<String> = enumValues<E>().map { it.name }.toSet()

        /** Room ends the app when it reads a value that is not one of these. */
        private val ENUMS: Map<String, Set<String>> = mapOf(
            "feeds.downloadStrategy" to names<DownloadStrategy>(),
            "feeds.episodeSortOrder" to names<EpisodeSortOrder>(),
            "episodes.playState" to names<PlayState>(),
            "episodes.downloadState" to names<DownloadStateEnum>(),
            "smart_playlists.ruleMode" to names<PlaylistRuleMode>(),
            "smart_playlists.episodeSortOrder" to names<EpisodeSortOrder>(),
            "smart_playlists.onEmptyAction" to names<OnEmptyAction>()
        )

        /** Writes everything in [db] and [settings] to [out]. Call it in a transaction, so the tables fit together. */
        fun write(db: SupportSQLiteDatabase, settings: String, appVersion: String, now: Long, out: OutputStream) {
            fun count(table: String) = db.query("SELECT COUNT(*) FROM $table").use { it.moveToFirst(); it.getLong(0) }
            ZipOutputStream(out.buffered()).use { zip ->
                val writer = zip.bufferedWriter()
                fun entry(name: String, block: () -> Unit) {
                    zip.putNextEntry(ZipEntry(name))
                    block()
                    writer.flush()
                    zip.closeEntry()
                }
                entry(MANIFEST) {
                    writer.write(
                        "$KEY_FORMAT=$FORMAT_VERSION\nAppVersion=$appVersion\nDatabaseVersion=${db.version}\n" +
                            "$KEY_DATE=$now\n$KEY_FEEDS=${count("feeds")}\n$KEY_EPISODES=${count("episodes")}\n"
                    )
                }
                for (table in TABLES) entry(table.entry) {
                    val json = JsonWriter(writer)
                    json.beginArray()
                    db.query("SELECT * FROM `${table.name}` WHERE ${table.where}").use { while (it.moveToNext()) json.row(it) }
                    json.endArray()
                }
                entry(SETTINGS) { writer.write(settings) }
            }
        }

        private fun JsonWriter.row(c: Cursor) {
            beginObject()
            for (i in 0 until c.columnCount) when (c.getType(i)) {
                Cursor.FIELD_TYPE_NULL    -> Unit   // left out
                Cursor.FIELD_TYPE_INTEGER -> name(c.getColumnName(i)).value(c.getLong(i))
                Cursor.FIELD_TYPE_FLOAT   -> name(c.getColumnName(i)).value(c.getDouble(i))
                else                      -> name(c.getColumnName(i)).value(c.getString(i))
            }
            endObject()
        }

        private fun JsonReader.row(): Row {
            val row = mutableMapOf<String, Any?>()
            beginObject()
            while (hasNext()) {
                row[nextName()] = when (peek()) {
                    JsonToken.NUMBER  -> nextString().let { it.toLongOrNull() ?: it.toDouble() }
                    JsonToken.STRING  -> nextString()
                    JsonToken.BOOLEAN -> if (nextBoolean()) 1L else 0L   // version 1
                    JsonToken.NULL    -> { nextNull(); null }
                    else              -> throw BackupException(DAMAGED)
                }
            }
            endObject()
            return row
        }

        /** Opens [file], or throws a [BackupException] when it is no backup that this version can restore. */
        fun open(file: File): BackupArchive {
            val zip = try {
                ZipFile(file)
            } catch (e: ZipException) {
                throw BackupException("This file is not a backup of this app, or it is damaged.", e)
            }
            try {
                val manifest = zip.getEntry(MANIFEST)?.let { entry ->
                    zip.getInputStream(entry).use { it.readBytes().toString(Charsets.UTF_8) }
                }.orEmpty().lines().filter { "=" in it }
                    .associate { it.substringBefore("=").trim() to it.substringAfter("=").trim() }
                if ("BeyondPodVersion" in manifest || zip.getEntry("beyondpod.db.autobak") != null) throw BackupException(
                    "This is a backup of the original BeyondPod, which cannot be restored here. " +
                        "Export your podcasts as OPML in the original app and import that file instead."
                )
                val version = manifest[KEY_FORMAT]?.toIntOrNull()?.takeIf { it >= 1 }
                    ?: throw BackupException("This file is not a backup of this app.")
                if (version > FORMAT_VERSION) throw BackupException(
                    "This backup was made by a newer version of the app. Update the app first, then restore it."
                )
                return BackupArchive(zip, manifest)
            } catch (e: Throwable) {
                zip.close()
                throw e
            }
        }

        /** Turns everything that a damaged file can cause into one message. */
        private inline fun <T> orDamaged(block: () -> T): T = try {
            block()
        } catch (e: Exception) {
            when (e) {
                is MalformedJsonException, is EOFException, is ZipException, is JSONException, is NumberFormatException,
                is IllegalStateException, is SQLiteConstraintException -> throw BackupException(DAMAGED, e)
                else -> throw e
            }
        }
    }
}
