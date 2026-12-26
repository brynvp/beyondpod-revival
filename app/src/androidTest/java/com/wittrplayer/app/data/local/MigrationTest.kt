package com.wittrplayer.app.data.local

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

    private fun createDatabase(version: Int) = createOldDatabase(context, dbName, version)

    @Test
    fun migrate5To6_marksOnlyDownloadsOfManualFeeds() {
        createDatabase(5).use { db ->
            db.insertRow("feeds", mapOf("id" to "1", "downloadStrategy" to "'MANUAL'"))
            db.insertRow("feeds", mapOf("id" to "2", "downloadStrategy" to "'GLOBAL'"))
            db.insertRow("episodes", mapOf("id" to "10", "feedId" to "1", "downloadState" to "'DOWNLOADED'"))
            db.insertRow("episodes", mapOf("id" to "11", "feedId" to "1", "downloadState" to "'NOT_DOWNLOADED'"))
            db.insertRow("episodes", mapOf("id" to "20", "feedId" to "2", "downloadState" to "'DOWNLOADED'"))
        }

        val room = Room.databaseBuilder(context, WittrPlayerDatabase::class.java, dbName)
            .addMigrations(*WittrPlayerDatabase.ALL_MIGRATIONS)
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

        val room = Room.databaseBuilder(context, WittrPlayerDatabase::class.java, dbName)
            .addMigrations(*WittrPlayerDatabase.ALL_MIGRATIONS)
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
        val room = Room.databaseBuilder(context, WittrPlayerDatabase::class.java, dbName)
            .addMigrations(*WittrPlayerDatabase.ALL_MIGRATIONS)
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
        // On, which version 16 makes "follow the global setting"
        assertEquals(listOf(listOf(null)), migrateAndQuery("SELECT autoAddToMyEpisodes FROM feeds"))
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
                "categories", "episodes", "feed_category_cross_ref", "feeds", "former_addresses", "import_items", "manual_playlist_episodes",
                "queue_snapshot_items", "queue_snapshots", "removed_books", "smart_playlists"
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

    private fun SQLiteDatabase.insertFeed(id: Int, url: String, values: Map<String, String> = emptyMap()) =
        insertRow("feeds", mapOf("id" to "$id", "url" to "'$url'", "title" to "'Feed $id'") + values)

    private fun SQLiteDatabase.insertEpisode(id: Int, feedId: Int, guid: String, values: Map<String, String> = emptyMap()) =
        insertRow("episodes", mapOf(
            "id" to "$id", "feedId" to "$feedId", "guid" to "'$guid'", "title" to "'E$id'", "url" to "'https://a.example/$guid.mp3'",
            "playState" to "'NEW'", "downloadState" to "'NOT_DOWNLOADED'"
        ) + values)

    @Test
    fun migrate13To14_mergesFeedsWithTheSameAddress() {
        createDatabase(13).use { db ->
            for (id in 1..3) db.insertRow("categories", mapOf("id" to "$id", "name" to "'C$id'"))
            db.insertFeed(1, "http://Example.com/feed/")
            db.insertFeed(2, "https://example.com/feed", mapOf("primaryCategoryId" to "1", "maxEpisodesToKeep" to "7"))
            db.insertFeed(3, "https://example.com/Feed")   // capitals in a path can matter
            for ((feed, category, primary) in listOf(Triple(1, 2, 1), Triple(1, 3, 0), Triple(2, 1, 1))) db.insertRow(
                "feed_category_cross_ref", mapOf("feedId" to "$feed", "categoryId" to "$category", "isPrimary" to "$primary")
            )
            db.execSQL("UPDATE feeds SET primaryCategoryId = 2, secondaryCategoryId = 3 WHERE id = 1")

            db.insertEpisode(10, 1, "a")
            db.insertEpisode(11, 1, "only-in-1", mapOf("isStarred" to "1"))
            db.insertEpisode(20, 2, "a", mapOf("playState" to "'PLAYED'", "playCount" to "2"))
            db.insertEpisode(21, 2, "b", mapOf("playState" to "'IN_PROGRESS'", "playPosition" to "5000"))
            db.insertEpisode(30, 3, "a")

            db.insertPlaylist(1, "Blocks", sortOrder = 0, isDefault = 0)
            db.execSQL("UPDATE smart_playlists SET rulesJson = ? WHERE id = 1", arrayOf(
                """[{"source":"FEED","sourceId":1,"count":3},{"source":"CATEGORY","sourceId":1},{"source":"FEED","sourceId":3}]"""
            ))
            db.insertPlaylist(2, "Rules", sortOrder = 1, isDefault = 0)
            db.execSQL("UPDATE smart_playlists SET rulesJson = ? WHERE id = 2", arrayOf(
                """[{"field":"FEED_ID","operator":"IS","value":"1"},{"field":"CATEGORY_ID","operator":"IS","value":"1"}]"""
            ))
        }
        // The feed that was used most stays, with its settings. Its own primary category stays the primary one
        assertEquals(
            listOf(listOf("2", "7", "1", "2", "//example.com/feed"), listOf("3", null, null, null, "//example.com/Feed")),
            migrateAndQuery("SELECT id, maxEpisodesToKeep, primaryCategoryId, secondaryCategoryId, urlKey FROM feeds ORDER BY id")
        )
        assertEquals(
            listOf(listOf("2", "1", "1"), listOf("2", "2", "0"), listOf("2", "3", "0")),
            migrateAndQuery("SELECT feedId, categoryId, isPrimary FROM feed_category_cross_ref ORDER BY categoryId")
        )
        assertEquals(
            listOf(
                listOf("11", "2", "NEW", "0", "1"), listOf("20", "2", "PLAYED", "2", "0"),
                listOf("21", "2", "IN_PROGRESS", "0", "0"), listOf("30", "3", "NEW", "0", "0")
            ),
            migrateAndQuery("SELECT id, feedId, playState, playCount, isStarred FROM episodes ORDER BY id")
        )
        val (blocks, rules) = migrateAndQuery("SELECT rulesJson FROM smart_playlists ORDER BY id").map { org.json.JSONArray(it[0]) }
        assertEquals(listOf(2, 1, 3), (0..2).map { blocks.getJSONObject(it).getInt("sourceId") })
        assertEquals(3, blocks.getJSONObject(0).getInt("count"))
        assertEquals(listOf("2", "1"), (0..1).map { rules.getJSONObject(it).getString("value") })
    }

    @Test
    fun migrate13To14_mergesEpisodesWithoutLosingAnything() {
        val file = java.io.File(context.cacheDir, "merge-test.mp3").apply { writeText("audio") }
        createDatabase(13).use { db ->
            db.insertFeed(1, "https://example.com/feed")
            // Played and starred on one, the file on the other
            db.insertEpisode(1, 1, "a", mapOf(
                "playState" to "'PLAYED'", "playCount" to "2", "lastPlayed" to "900", "isStarred" to "1", "playPosition" to "40", "playedFraction" to "0.5"
            ))
            db.insertEpisode(2, 1, "a", mapOf(
                "downloadState" to "'DOWNLOADED'", "localFilePath" to "'${file.path}'", "downloadId" to "77", "playCount" to "1",
                "lastPlayed" to "100", "isProtected" to "1", "isInMyEpisodes" to "1", "addedToMyEpisodes" to "5"
            ))
            // A file that is gone counts for less than a download that is running
            db.insertEpisode(3, 1, "b", mapOf("downloadState" to "'DOWNLOADED'", "localFilePath" to "'/gone.mp3'", "playPosition" to "9", "playState" to "'IN_PROGRESS'"))
            db.insertEpisode(4, 1, "b", mapOf("downloadState" to "'DOWNLOADING'", "downloadId" to "78", "isArchived" to "1"))
            // The user downloaded a second copy to hear it again
            db.insertEpisode(5, 1, "c", mapOf("playState" to "'PLAYED'"))
            db.insertEpisode(6, 1, "c", mapOf("downloadState" to "'DOWNLOADED'", "localFilePath" to "'${file.path}'", "isManualDownload" to "1"))
            // No GUID: not duplicates of each other
            db.insertEpisode(7, 1, "", mapOf("url" to "'https://a.example/7.mp3'"))
            db.insertEpisode(8, 1, "", mapOf("url" to "'https://a.example/8.mp3'"))
            db.insertEpisode(9, 1, "", mapOf("url" to "''"))
            db.insertEpisode(10, 1, "", mapOf("url" to "''"))

            db.insertPlaylist(3, "My Episodes", sortOrder = 0, field = "IS_IN_MY_EPISODES")
            db.insertPlaylist(4, "Other", sortOrder = 1, isDefault = 0)
            for ((playlist, episode, position) in listOf(
                Triple(3, 1, 0), Triple(3, 7, 1), Triple(3, 2, 2), Triple(4, 4, 0), Triple(4, 3, 1), Triple(4, 5, 2)
            )) db.insertRow("manual_playlist_episodes", mapOf(
                "playlistId" to "$playlist", "episodeId" to "$episode", "position" to "$position", "isAutoAdded" to if (episode == 2) "0" else "1"
            ))
            db.insertRow("queue_snapshots", mapOf("id" to "1", "isActive" to "1", "currentItemIndex" to "1"))
            for ((position, episode) in listOf(1, 3, 7, 5).withIndex()) db.insertRow("queue_snapshot_items", mapOf(
                "id" to "${position + 1}", "snapshotId" to "1", "episodeId" to "$episode", "position" to "$position"
            ))
        }
        val columns = "id, playState, playCount, lastPlayed, isStarred, isProtected, playPosition, isInMyEpisodes, downloadState, downloadId, isArchived, replayPending"
        assertEquals(
            listOf(
                listOf("2", "PLAYED", "3", "900", "1", "1", "40", "1", "DOWNLOADED", "77", "0", "0"),
                listOf("4", "IN_PROGRESS", "0", null, "0", "0", "9", "0", "DOWNLOADING", "78", "0", "0"),
                listOf("6", "PLAYED", "0", null, "0", "0", "0", "0", "DOWNLOADED", null, "0", "1")
            ),
            migrateAndQuery("SELECT $columns FROM episodes WHERE id < 7 ORDER BY id")
        )
        assertEquals(
            listOf("https://a.example/7.mp3", "https://a.example/8.mp3", "no-guid-9", "no-guid-10"),
            migrateAndQuery("SELECT guid FROM episodes WHERE id > 6 ORDER BY id").map { it[0] }
        )
        assertEquals(
            listOf(
                listOf("3", "2", "0", "0"), listOf("3", "7", "1", "1"), listOf("4", "4", "0", "1"), listOf("4", "6", "2", "1")
            ),
            migrateAndQuery("SELECT playlistId, episodeId, position, isAutoAdded FROM manual_playlist_episodes ORDER BY playlistId, position")
        )
        assertEquals(
            listOf("2", "4", "7", "6"), migrateAndQuery("SELECT episodeId FROM queue_snapshot_items ORDER BY position").map { it[0] }
        )
        file.delete()
    }

    @Test
    fun migrate13To14_refusesDuplicatesFromThenOn() {
        createDatabase(13).use { db ->
            db.insertFeed(1, "https://example.com/feed")
            db.insertEpisode(1, 1, "a")
        }
        migrateAndQuery("SELECT 1")
        context.openOrCreateDatabase(dbName, 0, null).use { db ->
            fun refused(sql: String) = org.junit.Assert.assertThrows(android.database.sqlite.SQLiteConstraintException::class.java) { db.execSQL(sql) }
            db.insertFeed(2, "https://example.com/other", mapOf("urlKey" to "'//example.com/other'"))
            refused("UPDATE feeds SET urlKey = '//example.com/feed' WHERE id = 2")
            db.insertEpisode(2, 2, "a")   // the same GUID in another feed is fine
            refused("UPDATE episodes SET feedId = 1 WHERE id = 2")
        }
    }

    @Test
    fun migrate14To15_startsWithoutPlaybackErrors() {
        createDatabase(14).use { db ->
            db.insertRow("feeds", mapOf("id" to "1", "url" to "'u'", "urlKey" to "'u'"))
            db.insertRow("episodes", mapOf("id" to "10", "feedId" to "1"))
        }
        assertEquals(listOf(listOf("10", null)), migrateAndQuery("SELECT id, playbackError FROM episodes"))
    }

    @Test
    fun migrate15To16_keepsWhatWasSetAndLetsTheRestFollowTheGlobalSettings() {
        createDatabase(15).use { db ->
            db.insertRow("categories", mapOf("id" to "5", "name" to "'News'"))
            db.insertRow("feeds", mapOf(
                "id" to "1", "url" to "'u1'", "urlKey" to "'u1'", "title" to "'One'", "primaryCategoryId" to "5", "downloadStrategy" to "'MANUAL'",
                "downloadCount" to "3", "autoAddToMyEpisodes" to "1", "skipIntroSeconds" to "0", "skipOutroSeconds" to "0", "maxTrackAgeDays" to "99999"
            ))
            db.insertRow("feeds", mapOf(
                "id" to "2", "url" to "'u2'", "urlKey" to "'u2'", "title" to "'Two'", "downloadStrategy" to "'GLOBAL'",
                "autoAddToMyEpisodes" to "0", "skipIntroSeconds" to "30", "skipOutroSeconds" to "15", "maxTrackAgeDays" to "30"
            ))
            db.insertRow("feed_category_cross_ref", mapOf("feedId" to "1", "categoryId" to "5"))
            db.insertRow("episodes", mapOf("id" to "10", "feedId" to "1", "guid" to "'a'"))
            db.insertRow("episodes", mapOf("id" to "20", "feedId" to "2", "guid" to "'b'"))
        }
        assertEquals(
            listOf(
                listOf("1", "One", "MANUAL", "3", null, null, null, null, null, "10", "5"),
                listOf("2", "Two", "GLOBAL", null, "0", null, "30", "15", null, "20", null)
            ),
            migrateAndQuery("""
                SELECT f.id, f.title, downloadStrategy, downloadCount, autoAddToMyEpisodes, autoDeletePlayed, skipIntroSeconds, skipOutroSeconds,
                    maxTrackAgeDays, e.id, c.categoryId
                FROM feeds f JOIN episodes e ON e.feedId = f.id LEFT JOIN feed_category_cross_ref c ON c.feedId = f.id ORDER BY f.id
            """)
        )
    }

    @Test
    fun migrate16To17_startsWithoutAProblemAndWithoutAnImport() {
        createDatabase(16).use { db ->
            db.insertRow("feeds", mapOf(
                "id" to "1", "url" to "'u'", "urlKey" to "'u'", "title" to "'One'", "lastUpdateFailed" to "1", "lastUpdateError" to "'its address no longer works (error 410)'"
            ))
            db.insertRow("episodes", mapOf("id" to "10", "feedId" to "1", "guid" to "'a'", "description" to "'Notes'", "isProtected" to "1", "localFilePath" to "'/x'"))
        }
        assertEquals(
            listOf(listOf("One", "its address no longer works (error 410)", null, null, null, "10", "Notes", "1", "/x", null)),
            migrateAndQuery("""
                SELECT f.title, lastUpdateError, problem, failingSince, problemCheckedAt, e.id, e.description, e.isProtected, e.localFilePath, descriptionLinks
                FROM feeds f JOIN episodes e ON e.feedId = f.id
            """)
        )
        assertEquals(listOf(listOf("0")), migrateAndQuery("SELECT COUNT(*) FROM import_items"))
    }

    @Test
    fun migrate17To18_keepsEverythingInItsPlace() {
        createDatabase(17).use { db ->
            // Shown by name, capitals first. One was given a place by an earlier build.
            listOf("5" to "'b'", "6" to "'C'", "7" to "'a'").forEach { (id, name) -> db.insertRow("categories", mapOf("id" to id, "name" to name)) }
            db.insertRow("categories", mapOf("id" to "8", "name" to "'A'", "sortOrder" to "3"))
            listOf("1" to "'y'", "2" to "'X'", "3" to "'x'").forEach { (id, title) ->
                db.insertRow("feeds", mapOf("id" to id, "url" to "'u$id'", "urlKey" to "'u$id'", "title" to title, "primaryCategoryId" to "5"))
            }
        }
        assertEquals(listOf(listOf("6", "1"), listOf("7", "2"), listOf("5", "3"), listOf("8", "4")), migrateAndQuery("SELECT id, sortOrder FROM categories ORDER BY sortOrder"))
        assertEquals(
            listOf(listOf("2", "1", "5"), listOf("3", "2", "5"), listOf("1", "3", "5")), migrateAndQuery("SELECT id, sortOrder, primaryCategoryId FROM feeds ORDER BY sortOrder")
        )
    }

    @Test
    fun migrate18To19_keepsThePodcasts() {
        createDatabase(18).use { db ->
            db.insertRow("feeds", mapOf("id" to "1", "url" to "'u'", "urlKey" to "'u'", "title" to "'One'", "sortOrder" to "4", "autoUpdate" to "0"))
        }
        assertEquals(listOf(listOf("1", "One", "4", "0")), migrateAndQuery("SELECT id, title, sortOrder, autoUpdate FROM feeds"))
        assertEquals(listOf(listOf("0")), migrateAndQuery("SELECT COUNT(*) FROM former_addresses"))
    }

    @Test
    fun migrate19To20_givesFilesTheirNames_andKeepsPositions() {
        val folder = "content://docs/tree/primary%3ABooks"
        createDatabase(19).use { db ->
            db.insertRow("feeds", mapOf("id" to "1", "url" to "'$folder'", "urlKey" to "'$folder'", "title" to "'Books'", "isVirtualFeed" to "1", "virtualFeedFolderPath" to "'$folder'"))
            db.insertRow("feeds", mapOf("id" to "2", "url" to "'u'", "urlKey" to "'u'", "title" to "'Podcast'", "episodeSortOrder" to "'PUB_DATE_ASC'"))
            db.insertRow("former_addresses", mapOf("urlKey" to "'old'", "feedId" to "2"))
            val guids = listOf("'$folder/document/primary%3ABooks%2FPart%202.mp3'", "'content://downloads/tree/x/document/msf%3A12'", "'https://example.com/3.mp3'")
            guids.forEachIndexed { i, guid ->
                db.insertRow("episodes", mapOf("id" to "${i + 10}", "feedId" to if (i < 2) "1" else "2", "guid" to guid, "playPosition" to "${i}00", "playState" to "'IN_PROGRESS'"))
            }
        }
        assertEquals(
            listOf(listOf("10", "Part 2.mp3", "0", "IN_PROGRESS"), listOf("11", null, "100", "IN_PROGRESS"), listOf("12", null, "200", "IN_PROGRESS")),
            migrateAndQuery("SELECT id, filePath, playPosition, playState FROM episodes ORDER BY id")
        )
        assertEquals(
            listOf(listOf("1", null, null, "0"), listOf("2", "PUB_DATE_ASC", null, "0")),
            migrateAndQuery("SELECT id, episodeSortOrder, folderRoot, includesSubfolders FROM feeds ORDER BY id")
        )
        assertEquals(listOf(listOf("old", "2")), migrateAndQuery("SELECT * FROM former_addresses"))
        assertEquals(listOf(listOf("0")), migrateAndQuery("SELECT COUNT(*) FROM removed_books"))
    }

    @Test
    fun migrate20To21_putsNothingInAFolder_andKeepsPositions() {
        createDatabase(20).use { db ->
            for (id in 1..2) db.insertRow("feeds", mapOf(
                "id" to "$id", "url" to "'u$id'", "urlKey" to "'u$id'", "title" to "'Book $id'", "isVirtualFeed" to "1", "folderRoot" to "'root'",
                "sortOrder" to "$id", "episodeSortOrder" to "'TITLE_ASC'"
            ))
            db.insertRow("episodes", mapOf(
                "id" to "10", "feedId" to "2", "guid" to "'g'", "playPosition" to "700", "playState" to "'IN_PROGRESS'", "isProtected" to "1", "filePath" to "'1.mp3'"
            ))
        }
        assertEquals(
            (1..2).map { listOf("$it", "Book $it", "root", "$it", "TITLE_ASC", null, null, null, null) },
            migrateAndQuery("SELECT id, title, folderRoot, sortOrder, episodeSortOrder, inFolder, pathInFolder, lastPlayedAt, lastPlayedEpisodeId FROM feeds ORDER BY id")
        )
        assertEquals(
            listOf(listOf("10", "2", "700", "IN_PROGRESS", "1", "1.mp3")),
            migrateAndQuery("SELECT id, feedId, playPosition, playState, isProtected, filePath FROM episodes")
        )
    }

    /** The numbers of downloads in Android's DownloadManager stay, for SystemDownloads. */
    @Test
    fun migrate21To22_keepsDownloadsAsTheyAre() {
        val states = listOf("DOWNLOADED" to "5", "DOWNLOADING" to "6", "DOWNLOADING" to "NULL", "FAILED" to "7")
        createDatabase(21).use { db ->
            db.insertRow("feeds", mapOf("id" to "1", "url" to "'u'", "urlKey" to "'u'", "title" to "'Podcast'"))
            states.forEachIndexed { i, (state, dmId) -> db.insertRow("episodes", mapOf(
                "id" to "${i + 1}", "feedId" to "1", "guid" to "'g$i'", "downloadState" to "'$state'", "downloadId" to dmId,
                "localFilePath" to if (i == 0) "'/1.mp3'" else "NULL", "isManualDownload" to "1", "isProtected" to "1", "playPosition" to "700"
            )) }
        }
        assertEquals(
            states.mapIndexed { i, (state, dmId) ->
                listOf(state, dmId.takeIf { it != "NULL" }, if (i == 0) "/1.mp3" else null, "1", "1", "700", "0", "0", null)
            },
            migrateAndQuery("SELECT downloadState, downloadId, localFilePath, isManualDownload, isProtected, playPosition, " +
                "downloadMobileAllowed, downloadAttempts, downloadRetryAt FROM episodes ORDER BY id")
        )
    }

    /** Nothing is known yet about the version of a feed, so the first update fetches each in full. */
    @Test
    fun migrate23To24_knowsNoVersionOfAnyFeedYet_andKeepsTheRest() {
        createDatabase(23).use { db ->
            db.insertRow("feeds", mapOf(
                "id" to "1", "url" to "'u'", "urlKey" to "'u'", "title" to "'Podcast'", "lastUpdated" to "500", "sortOrder" to "3",
                "problem" to "'NOT_FOUND'", "primaryCategoryId" to "7"
            ))
        }
        assertEquals(
            listOf(listOf("1", "u", "Podcast", "500", "3", "NOT_FOUND", "7", null, null, null)),
            migrateAndQuery("SELECT id, url, title, lastUpdated, sortOrder, problem, primaryCategoryId, etag, lastModified, lastFullFetchAt FROM feeds")
        )
    }

    /**
     * No podcast has a filter or a link for support yet. What the servers said about the stored versions is forgotten, so the next
     * update fetches every feed in full and finds the links.
     */
    @Test
    fun migrate24To25_showsEveryEpisode_andFetchesEveryFeedInFullOnce_andKeepsTheRest() {
        createDatabase(24).use { db ->
            db.insertRow("feeds", mapOf(
                "id" to "1", "url" to "'u'", "urlKey" to "'u'", "title" to "'Podcast'", "lastUpdated" to "500", "sortOrder" to "3",
                "episodeSortOrder" to "'TITLE_ASC'", "primaryCategoryId" to "7", "etag" to "'\"v1\"'", "lastModified" to "'yesterday'", "lastFullFetchAt" to "400"
            ))
        }
        assertEquals(
            listOf(listOf("1", "u", "Podcast", "500", "3", "TITLE_ASC", "7", "400", null, null, null, null, null)),
            migrateAndQuery("SELECT id, url, title, lastUpdated, sortOrder, episodeSortOrder, primaryCategoryId, lastFullFetchAt, etag, lastModified, " +
                "episodeFilter, fundingUrl, fundingText FROM feeds")
        )
    }

    /** No failed download has been tried again by a feed update yet, as far as the new counter knows. */
    @Test
    fun migrate22To23_countsRetriesFromZero_andKeepsTheRest() {
        createDatabase(22).use { db ->
            db.insertRow("feeds", mapOf("id" to "1", "url" to "'u'", "urlKey" to "'u'", "title" to "'Podcast'"))
            listOf("FAILED", "DOWNLOADED", "DOWNLOADING").forEachIndexed { i, state -> db.insertRow("episodes", mapOf(
                "id" to "${i + 1}", "feedId" to "1", "guid" to "'g$i'", "downloadState" to "'$state'", "downloadError" to "'the server does not answer'",
                "isManualDownload" to "1", "isProtected" to "1", "playPosition" to "700", "downloadAttempts" to "2", "downloadMobileAllowed" to "1"
            )) }
        }
        assertEquals(
            listOf("FAILED", "DOWNLOADED", "DOWNLOADING").map { listOf(it, "the server does not answer", "1", "1", "700", "2", "1", "0") },
            migrateAndQuery("SELECT downloadState, downloadError, isManualDownload, isProtected, playPosition, downloadAttempts, " +
                "downloadMobileAllowed, downloadRetries FROM episodes ORDER BY id")
        )
    }
}
