package com.wittrplayer.app.data.backup

import android.content.ContentValues
import android.database.Cursor
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteDatabase
import androidx.datastore.preferences.core.MutablePreferences
import androidx.sqlite.db.SupportSQLiteDatabase
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import com.google.gson.stream.MalformedJsonException
import com.wittrplayer.app.data.local.PlaylistRules
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.FolderFileNames
import com.wittrplayer.app.data.local.ListOrder
import com.wittrplayer.app.data.local.entity.EpisodeFilter
import com.wittrplayer.app.data.local.entity.EpisodeSortOrder
import com.wittrplayer.app.data.local.entity.FeedProblem
import com.wittrplayer.app.data.local.entity.OnEmptyAction
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.local.entity.PlaylistRuleMode
import com.wittrplayer.app.data.network.FeedUrl
import org.json.JSONException
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Why a backup cannot be made or restored, worded for the user. */
class BackupException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Reads everything, or throws a [BackupException] when that is more than [max] bytes. A damaged or made-up file can hold
 * a small part that unpacks to gigabytes.
 */
internal fun InputStream.readAtMost(max: Int): ByteArray {
    val bytes = java.io.ByteArrayOutputStream()
    copyAtMost(bytes, max.toLong())
    return bytes.toByteArray()
}

/** Copies everything to [out], or throws a [BackupException] when that is more than [max] bytes. */
internal fun InputStream.copyAtMost(out: java.io.OutputStream, max: Long) {
    val block = ByteArray(1 shl 16)
    var total = 0L
    while (true) {
        val read = read(block)
        if (read < 0) return
        total += read
        if (total > max) throw BackupException("This file is not a backup of this app, or it is damaged.")
        out.write(block, 0, read)
    }
}

/** What a backup says about itself. */
class Description(val createdAt: Long, val appVersion: String?, val feeds: Int?, val episodes: Int?)

/** One row of a table, by column. A value is a Long, a Double, a String or null. */
private typealias Row = MutableMap<String, Any?>

private const val DAMAGED = "This backup is damaged or incomplete. Nothing was changed."

/**
 * A full backup: a ZIP file with a manifest and one JSON file for each table, with its rows as they are in the database.
 *
 * Because rows are read by column name, a table can get a new column without a new format: an old backup leaves it at
 * its default, and an old app ignores it. The same goes for a table in LATER_TABLES. Raise [FORMAT_VERSION] for any other change. Every older version must stay
 * readable.
 *
 * Version 3 holds the database itself instead, as an older version of the app left it: the backup from before an update.
 * [BackupManager] turns it into version 2 with the migrations, and only that can be restored.
 *
 * Version 1 was made by builds before 2026-12-20. It has no episodes, only the state of each one by feed address and GUID.
 */
class BackupArchive private constructor(private val zip: ZipFile, manifest: Map<String, String>) : Closeable {

    val formatVersion = manifest.getValue(KEY_FORMAT).toInt()
    val createdAt: Long? = manifest[KEY_DATE]?.toLongOrNull()
    val feedCount: Int? = manifest[KEY_FEEDS]?.toIntOrNull()
    val episodeCount: Int? = manifest[KEY_EPISODES]?.toIntOrNull()

    val appVersion: String? = manifest[KEY_APP]
    private val databaseVersion = manifest[KEY_DATABASE]?.toIntOrNull() ?: 0
    val isDatabase: Boolean get() = formatVersion == FORMAT_DATABASE

    override fun close() = zip.close()

    /** Copies the database of a version 3 backup to [file], and checks that it is not damaged. */
    fun extractDatabase(file: File) = orDamaged {
        val entry = zip.getEntry(DATABASE) ?: throw BackupException(DAMAGED)
        zip.getInputStream(entry).use { input -> file.outputStream().use { input.copyAtMost(it, MAX_FILE_BYTES) } }
        UpdateBackup.openSafely(file).use { requireHealthy(it) }
    }

    /** The settings as they are in the file. */
    fun settingsText(): String {
        val entry = zip.getEntry(SETTINGS) ?: throw BackupException(DAMAGED)
        return zip.getInputStream(entry).use { it.readAtMost(MAX_TEXT_BYTES).toString(Charsets.UTF_8) }
    }

    /** The settings in this backup. They replace all current ones, except for version 1, which never held any. */
    fun settings(): (MutablePreferences) -> Unit = orDamaged {
        SettingsBackup.parse(settingsText(), replace = formatVersion > 1)
    }

    /** Replaces everything in [db] by this backup. Call it in a transaction, because it throws when a row is unusable. */
    fun restoreInto(db: SupportSQLiteDatabase, files: FileCheck) = orDamaged {
        TABLES.asReversed().forEach { db.execSQL("DELETE FROM `${it.name}`") }
        LATER_TABLES.forEach { db.execSQL("DELETE FROM `${it.name}`") }
        db.execSQL("DELETE FROM import_items")   // the last import was into the library that is replaced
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

            val addresses = Inserter("former_addresses", SQLiteDatabase.CONFLICT_IGNORE)
            rowsIfAny(FORMER_ADDRESSES) { row ->
                val feedId = row.long("feedId").let { mergedFeeds[it] ?: it }
                row["feedId"] = feedId
                if (feedId in knownFeeds) addresses.insert(row)
            }
            val removed = Inserter("removed_books", SQLiteDatabase.CONFLICT_IGNORE)
            rowsIfAny(REMOVED_BOOKS) { removed.insert(it) }
            if (databaseVersion < 20) FolderFileNames.fillIn(db)   // as the migration does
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
                    if (databaseVersion < 16) followGlobalSettings(row)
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
            if (databaseVersion < 18) ListOrder.numberAsShown(db)   // as the migration does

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

        /** As the migration to version 16 does: null now means the global setting, which the old defaults were equal to. */
        private fun followGlobalSettings(feed: Row) {
            feed["maxTrackAgeDays"] = null
            for ((column, default) in listOf("autoAddToMyEpisodes" to 1L, "skipIntroSeconds" to 0L, "skipOutroSeconds" to 0L)) {
                if (feed.long(column) == default) feed[column] = null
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
            // About a download on the phone that made the backup
            row["downloadId"] = null
            row["downloadRetryAt"] = null
            for (column in listOf("downloadMobileAllowed", "downloadAttempts", "downloadRetries")) row[column] = 0L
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

    /** For a table that not every backup has. */
    private inline fun rowsIfAny(entry: String, block: (Row) -> Unit) { if (zip.getEntry(entry) != null) rows(entry, block) }

    companion object {
        const val FORMAT_VERSION = 2
        const val FORMAT_DATABASE = 3

        private const val MANIFEST = "BackupManifest.txt"
        private const val KEY_FORMAT = "BackupFormatVersion"
        private const val KEY_APP = "AppVersion"
        private const val KEY_DATABASE = "DatabaseVersion"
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
        private const val FORMER_ADDRESSES = "former_addresses.json"
        private const val REMOVED_BOOKS = "removed_books.json"
        private const val SETTINGS = "settings.json"
        private const val DATABASE = "database.db"                 // version 3 only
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

        /** Since database version 20. A backup without them is complete, and an app that does not know them ignores them. */
        private val LATER_TABLES = listOf(Table("former_addresses", FORMER_ADDRESSES), Table("removed_books", REMOVED_BOOKS))

        private inline fun <reified E : Enum<E>> names(): Set<String> = enumValues<E>().map { it.name }.toSet()

        /** Room ends the app when it reads a value that is not one of these. */
        private val ENUMS: Map<String, Set<String>> = mapOf(
            "feeds.downloadStrategy" to names<DownloadStrategy>(),
            "feeds.problem" to names<FeedProblem>(),
            "feeds.episodeSortOrder" to names<EpisodeSortOrder>(),
            "feeds.episodeFilter" to names<EpisodeFilter>(),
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
                    writer.write(manifest(FORMAT_VERSION, appVersion, db.version, now, count("feeds"), count("episodes")))
                }
                for (table in TABLES + LATER_TABLES) entry(table.entry) {
                    val json = JsonWriter(writer)
                    json.beginArray()
                    db.query("SELECT * FROM `${table.name}` WHERE ${table.where}").use { while (it.moveToNext()) json.row(it) }
                    json.endArray()
                }
                entry(SETTINGS) { writer.write(settings) }
            }
        }

        private fun manifest(format: Int, appVersion: String, dbVersion: Int, now: Long, feeds: Long, episodes: Long) =
            "$KEY_FORMAT=$format\n$KEY_APP=$appVersion\n$KEY_DATABASE=$dbVersion\n" +
                "$KEY_DATE=$now\n$KEY_FEEDS=$feeds\n$KEY_EPISODES=$episodes\n"

        /** Writes a version 3 backup of [database], a copy that nothing else uses. */
        fun writeDatabase(database: File, settings: String, appVersion: String, now: Long, out: OutputStream) {
            val manifest = UpdateBackup.openSafely(database).use { db ->
                // Everything into the one file
                db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
                db.rawQuery("PRAGMA journal_mode = DELETE", null).use { it.moveToFirst() }
                requireHealthy(db)
                fun count(table: String) = DatabaseUtils.queryNumEntries(db, table)
                manifest(FORMAT_DATABASE, appVersion, db.version, now, count("feeds"), count("episodes"))
            }
            ZipOutputStream(out.buffered()).use { zip ->
                fun entry(name: String, content: InputStream) {
                    zip.putNextEntry(ZipEntry(name))
                    content.use { it.copyTo(zip) }
                    zip.closeEntry()
                }
                entry(MANIFEST, manifest.byteInputStream())
                entry(SETTINGS, settings.byteInputStream())
                entry(DATABASE, database.inputStream())
            }
        }

        private fun requireHealthy(db: SQLiteDatabase) {
            val result = db.rawQuery("PRAGMA quick_check(1)", null).use { if (it.moveToFirst()) it.getString(0) else "nothing" }
            if (result != "ok") throw SQLiteDatabaseCorruptException("The database is damaged")
        }

        /** Reads all of [file], and throws when it is not a complete backup of this app. */
        fun check(file: File) = orDamaged {
            val isDatabase = open(file).use { it.settings(); it.isDatabase }
            val found = mutableSetOf<String>()
            ZipInputStream(file.inputStream().buffered()).use { zip ->
                // Unlike ZipFile, this compares the checksum of each entry at its end
                val buffer = ByteArray(16_384)
                while (true) {
                    val entry = zip.nextEntry ?: break
                    while (zip.read(buffer) != -1) Unit
                    found += entry.name
                }
            }
            val needed = listOf(MANIFEST, SETTINGS) + if (isDatabase) listOf(DATABASE) else TABLES.map { it.entry }
            if (!found.containsAll(needed)) throw BackupException(DAMAGED)
        }

        /** The manifest and the settings are a few thousand bytes. */
        private const val MAX_TEXT_BYTES = 1024 * 1024
        /** A backup holds no audio: the largest are tens of megabytes. Whatever is larger was picked by mistake. */
        const val MAX_FILE_BYTES = 1024L * 1024 * 1024

        /** What [input] says about itself. Reads only the start, where every backup of this app has its manifest. */
        fun describe(input: InputStream): Description? {
            ZipInputStream(input.buffered()).use { zip ->
                if (zip.nextEntry?.name != MANIFEST) return null
                val manifest = parseManifest(zip.readAtMost(MAX_TEXT_BYTES).toString(Charsets.UTF_8))
                return Description(
                    manifest[KEY_DATE]?.toLongOrNull() ?: return null, manifest[KEY_APP],
                    manifest[KEY_FEEDS]?.toIntOrNull(), manifest[KEY_EPISODES]?.toIntOrNull()
                )
            }
        }

        private fun parseManifest(text: String): Map<String, String> =
            text.lines().filter { "=" in it }.associate { it.substringBefore("=").trim() to it.substringAfter("=").trim() }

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
                val manifest = parseManifest(zip.getEntry(MANIFEST)?.let { entry ->
                    zip.getInputStream(entry).use { it.readAtMost(MAX_TEXT_BYTES).toString(Charsets.UTF_8) }
                }.orEmpty())
                if ("BeyondPodVersion" in manifest || zip.getEntry("beyondpod.db.autobak") != null) throw BackupException(
                    "This is a backup of the original BeyondPod, which cannot be restored here. " +
                        "Export your podcasts as OPML in the original app and import that file instead."
                )
                val version = manifest[KEY_FORMAT]?.toIntOrNull()?.takeIf { it >= 1 }
                    ?: throw BackupException("This file is not a backup of this app.")
                // A database of a newer app cannot go back. The rows of a table can.
                val isNewerDatabase = version == FORMAT_DATABASE &&
                    (manifest[KEY_DATABASE]?.toIntOrNull() ?: Int.MAX_VALUE) > WittrPlayerDatabase.VERSION
                if (version > FORMAT_DATABASE || isNewerDatabase) throw BackupException(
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
                is IllegalStateException, is SQLiteConstraintException, is SQLiteDatabaseCorruptException -> throw BackupException(DAMAGED, e)
                else -> throw e
            }
        }
    }
}
