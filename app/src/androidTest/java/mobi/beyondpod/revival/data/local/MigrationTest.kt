package mobi.beyondpod.revival.data.local

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Builds the old database from its exported schema, then opens it with Room. Room itself checks the migrated
 * tables against the entities and throws if they differ. (Room's own MigrationTestHelper needs a newer
 * kotlinx-serialization than the app ships.)
 */
@RunWith(AndroidJUnit4::class)
class MigrationTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val dbName = "migration-test.db"

    @Before
    @After
    fun deleteTestDatabase() {
        context.deleteDatabase(dbName)
    }

    private fun createDatabase(version: Int): SQLiteDatabase {
        val json = instrumentation.context.assets
            .open("${BeyondPodDatabase::class.java.name}/$version.json")
            .bufferedReader().use { it.readText() }
        val schema = JSONObject(json).getJSONObject("database")
        val db = context.openOrCreateDatabase(dbName, 0, null)

        val entities = schema.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            val table = entity.getString("tableName")
            db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
            val indices = entity.optJSONArray("indices") ?: continue
            for (j in 0 until indices.length()) {
                db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
            }
        }
        val setup = schema.getJSONArray("setupQueries")
        for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
        db.version = version
        return db
    }

    /** Inserts a row, filling required columns that [values] does not name with an empty value. */
    private fun SQLiteDatabase.insertRow(table: String, values: Map<String, String>) {
        val row = values.toMutableMap()
        rawQuery("PRAGMA table_info(`$table`)", null).use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1)
                val required = c.getInt(3) == 1 && c.isNull(4)
                if (required && name !in row) row[name] = if (c.getString(2) == "TEXT") "''" else "0"
            }
        }
        execSQL("INSERT INTO `$table` (${row.keys.joinToString { "`$it`" }}) VALUES (${row.values.joinToString()})")
    }

    @Test
    fun migrate5To6_marksOnlyDownloadsOfManualFeeds() {
        createDatabase(5).use { db ->
            db.insertRow("feeds", mapOf("id" to "1", "downloadStrategy" to "'MANUAL'"))
            db.insertRow("feeds", mapOf("id" to "2", "downloadStrategy" to "'GLOBAL'"))
            db.insertRow("episodes", mapOf("id" to "10", "feedId" to "1", "downloadState" to "'DOWNLOADED'"))
            db.insertRow("episodes", mapOf("id" to "11", "feedId" to "1", "downloadState" to "'NOT_DOWNLOADED'"))
            db.insertRow("episodes", mapOf("id" to "20", "feedId" to "2", "downloadState" to "'DOWNLOADED'"))
        }

        val room = Room.databaseBuilder(context, BeyondPodDatabase::class.java, dbName)
            .addMigrations(*BeyondPodDatabase.ALL_MIGRATIONS)
            .build()
        try {
            val flags = buildMap {
                room.openHelper.writableDatabase.query("SELECT id, isManualDownload FROM episodes").use { c ->
                    while (c.moveToNext()) put(c.getLong(0), c.getInt(1))
                }
            }
            assertEquals(mapOf(10L to 1, 11L to 0, 20L to 0), flags)
        } finally {
            room.close()
        }
    }

    @Test
    fun migrate6To7_keepsEpisodesAndStartsWithoutPendingReplays() {
        createDatabase(6).use { db ->
            db.insertRow("feeds", mapOf("id" to "1", "downloadStrategy" to "'GLOBAL'"))
            db.insertRow("episodes", mapOf(
                "id" to "10", "feedId" to "1", "downloadState" to "'DOWNLOADED'", "playState" to "'PLAYED'",
                "isManualDownload" to "1"
            ))
        }

        val room = Room.databaseBuilder(context, BeyondPodDatabase::class.java, dbName)
            .addMigrations(*BeyondPodDatabase.ALL_MIGRATIONS)
            .build()
        try {
            room.openHelper.writableDatabase
                .query("SELECT id, playState, isManualDownload, replayPending FROM episodes").use { c ->
                    assertEquals(1, c.count)
                    c.moveToFirst()
                    assertEquals(listOf("10", "PLAYED", "1", "0"), (0..3).map { c.getString(it) })
                }
        } finally {
            room.close()
        }
    }

    /** Opens the old database with every migration, and returns the rows of [sql] as strings. */
    private fun migrateAndQuery(sql: String): List<List<String?>> {
        val room = Room.databaseBuilder(context, BeyondPodDatabase::class.java, dbName)
            .addMigrations(*BeyondPodDatabase.ALL_MIGRATIONS)
            .build()
        try {
            return room.openHelper.writableDatabase.query(sql).use { c ->
                buildList { while (c.moveToNext()) add((0 until c.columnCount).map { c.getString(it) }) }
            }
        } finally {
            room.close()
        }
    }

    private fun SQLiteDatabase.insertPlaylist(id: Int, name: String, sortOrder: Int, isDefault: Int = 1, field: String = "PLAY_STATE") =
        insertRow("smart_playlists", mapOf(
            "id" to "$id", "name" to "'$name'", "sortOrder" to "$sortOrder", "isDefault" to "$isDefault",
            "ruleMode" to "'FILTER_RULES'", "episodeSortOrder" to "'PUB_DATE_DESC'", "onEmptyAction" to "'DO_NOTHING'",
            "rulesJson" to "'[{\"field\":\"$field\",\"operator\":\"IS\",\"value\":\"true\"}]'"
        ))

    @Test
    fun migrate7To8_keepsOnlyTheRealMyEpisodesAsDefault() {
        createDatabase(7).use { db ->
            // Not the first row, so the choice cannot depend on the order of the table
            db.insertPlaylist(1, "New Episodes", sortOrder = 1)
            db.insertPlaylist(2, "In Progress", sortOrder = 2)
            db.insertPlaylist(3, "My Episodes", sortOrder = 0, field = "IS_IN_MY_EPISODES")
            db.insertPlaylist(4, "Downloaded", sortOrder = 3)
            db.insertPlaylist(5, "Starred", sortOrder = 4)
            db.insertPlaylist(6, "My Episodes", sortOrder = 0, isDefault = 0)   // made by the user
        }
        assertEquals(
            listOf("1" to "0", "2" to "0", "3" to "1", "4" to "0", "5" to "0", "6" to "0"),
            migrateAndQuery("SELECT id, isDefault FROM smart_playlists ORDER BY id").map { it[0] to it[1] }
        )
    }

    @Test
    fun migrate7To8_keepsTheOnlyDefault() {
        createDatabase(7).use { it.insertPlaylist(4, "My Episodes", sortOrder = 0) }
        assertEquals(listOf(listOf("4", "1")), migrateAndQuery("SELECT id, isDefault FROM smart_playlists"))
    }

    @Test
    fun migrate8To9_keepsTheUnplayedDownloadsOfMyEpisodesInTheOrderTheyWereAdded() {
        createDatabase(8).use { db ->
            db.insertPlaylist(1, "New Episodes", sortOrder = 1, isDefault = 0)
            db.insertPlaylist(3, "My Episodes", sortOrder = 0, field = "IS_IN_MY_EPISODES")
            db.insertRow("feeds", mapOf("id" to "1", "url" to "'u'", "title" to "'Feed'"))
            fun episode(id: Int, addedAt: Int, playState: String = "NEW", downloadState: String = "DOWNLOADED", replay: Int = 0) =
                db.insertRow("episodes", mapOf(
                    "id" to "$id", "feedId" to "1", "guid" to "'g$id'", "title" to "'E$id'", "url" to "'u$id'",
                    "playState" to "'$playState'", "downloadState" to "'$downloadState'", "replayPending" to "$replay",
                    "isInMyEpisodes" to "1", "addedToMyEpisodes" to "$addedAt"
                ))
            episode(1, addedAt = 30)
            episode(2, addedAt = 10, playState = "IN_PROGRESS")
            episode(3, addedAt = 20, playState = "PLAYED")
            episode(4, addedAt = 40, downloadState = "DELETED")
            episode(5, addedAt = 15, playState = "PLAYED", replay = 1)
            // A stale position from an older version
            db.insertRow("manual_playlist_episodes", mapOf("playlistId" to "3", "episodeId" to "4", "position" to "0"))
        }
        assertEquals(
            listOf(listOf("3", "2", "0", "1"), listOf("3", "5", "1", "1"), listOf("3", "1", "2", "1")),
            migrateAndQuery("SELECT playlistId, episodeId, position, isAutoAdded FROM manual_playlist_episodes ORDER BY position")
        )
        assertEquals(
            listOf("1", "2", "5"),
            migrateAndQuery("SELECT id FROM episodes WHERE isInMyEpisodes = 1 ORDER BY id").map { it[0] }
        )
        assertEquals(listOf(listOf("1")), migrateAndQuery("SELECT autoAddToMyEpisodes FROM feeds"))
    }

    @Test
    fun migrate9To10_letsEveryFeedFollowTheGlobalPlayOrder() {
        createDatabase(9).use { it.insertRow("feeds", mapOf("id" to "1", "url" to "'u'", "title" to "'Feed'")) }
        assertEquals(listOf(listOf("1", null)), migrateAndQuery("SELECT id, newerEpisodeNext FROM feeds"))
    }

    @Test
    fun migrate10To11_keepsFailedDownloadsWithoutAReason() {
        createDatabase(10).use { db ->
            db.insertRow("feeds", mapOf("id" to "1", "url" to "'u'", "title" to "'Feed'"))
            db.insertRow("episodes", mapOf("id" to "10", "feedId" to "1", "downloadState" to "'FAILED'"))
        }
        assertEquals(listOf(listOf("10", "FAILED", null)), migrateAndQuery("SELECT id, downloadState, downloadError FROM episodes"))
    }

    @Test
    fun migrate11To12_dropsTheUnusedTablesAndNothingElse() {
        createDatabase(11).use { db ->
            db.insertRow("feeds", mapOf("id" to "1", "url" to "'u'", "title" to "'Feed'"))
            db.insertRow("episodes", mapOf("id" to "10", "feedId" to "1", "guid" to "'g'", "title" to "'E'"))
            db.insertRow("sync_state", mapOf("id" to "1"))
        }
        assertEquals(listOf(listOf("10", "Feed")), migrateAndQuery("SELECT e.id, f.title FROM episodes e JOIN feeds f ON f.id = e.feedId"))
        assertEquals(
            listOf(
                "categories", "episodes", "feed_category_cross_ref", "feeds", "manual_playlist_episodes",
                "queue_snapshot_items", "queue_snapshots", "smart_playlists"
            ),
            migrateAndQuery(
                "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' " +
                    "AND name NOT IN ('android_metadata', 'room_master_table') ORDER BY name"
            ).map { it[0] }
        )
    }

    @Test
    fun migrate12To13_leavesTheLinkEmptyUntilTheNextRefresh() {
        createDatabase(12).use { db ->
            db.insertRow("feeds", mapOf("id" to "1", "url" to "'u'", "title" to "'Feed'"))
            db.insertRow("episodes", mapOf("id" to "10", "feedId" to "1"))
        }
        assertEquals(listOf(listOf("10", null)), migrateAndQuery("SELECT id, link FROM episodes"))
    }
}
