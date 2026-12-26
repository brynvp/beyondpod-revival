package com.wittrplayer.app.data.backup

import android.net.Uri
import androidx.datastore.preferences.core.edit
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import com.wittrplayer.app.data.local.entity.CategoryEntity
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedCategoryCrossRef
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.NextEpisode
import com.wittrplayer.app.data.repository.nextEpisode
import com.wittrplayer.app.data.local.entity.EpisodeSortOrder
import com.wittrplayer.app.data.local.entity.FormerAddressEntity
import com.wittrplayer.app.data.local.entity.RemovedBookEntity
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.local.entity.QueueSnapshotEntity
import com.wittrplayer.app.data.local.entity.QueueSnapshotItemEntity
import com.wittrplayer.app.data.local.entity.SmartPlaylistEntity
import com.wittrplayer.app.data.repository.DownloadTestBed
import com.wittrplayer.app.data.repository.PlaylistRepositoryImpl
import com.wittrplayer.app.data.settings.AppSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Backs up, wipes and restores a database with a library of realistic size (§7.9). */
@RunWith(AndroidJUnit4::class)
class BackupTest {

    private val bed = DownloadTestBed()
    private val db = bed.db
    private val playlists = PlaylistRepositoryImpl(db.smartPlaylistDao(), bed.episodes, db.feedDao())
    private val backups = BackupManager(
        bed.context, db, bed.settings, bed.runner,
        DownloadedFiles(bed.context, db), playlists,
        object : RestoreAppState {
            override suspend fun pause() = Unit
            override suspend fun resume() = Unit
        },
        BackupStorage(bed.context)
    )
    private val folder = File(bed.context.cacheDir, "backup-test").apply { deleteRecursively(); mkdirs() }
    private val undoFolder = File(bed.context.filesDir, "restore_undo")
    private val backupFile = File(folder, "test.${BackupFile.EXTENSION}")
    private var feedId = 0L
    private lateinit var downloadFolder: File

    private val tables = listOf(
        "categories", "feeds", "feed_category_cross_ref", "smart_playlists", "episodes", "manual_playlist_episodes",
        "queue_snapshots", "queue_snapshot_items", "former_addresses", "removed_books"
    )

    /** Every row of [table], with every column. */
    private fun rows(table: String, columns: String = "*"): List<List<String?>> =
        db.openHelper.writableDatabase.query("SELECT $columns FROM $table").use { c ->
            buildList { while (c.moveToNext()) add(List(c.columnCount) { c.getString(it) }) }
        }.sortedBy { it.toString() }

    private fun everything() = tables.associateWith { rows(it) }

    private fun wipe() = runBlocking {
        db.withTransaction { tables.reversed().forEach { db.openHelper.writableDatabase.execSQL("DELETE FROM $it") } }
        bed.settings.edit { it.clear() }
        assertTrue(everything().values.all { it.isEmpty() })
    }

    private suspend fun export() = backups.exportTo(Uri.fromFile(backupFile))
    private suspend fun restore(file: File = backupFile) = backups.restore(backups.inspect(Uri.fromFile(file)))

    @Before
    fun fill() = runBlocking {
        undoFolder.deleteRecursively()
        playlists.seedDefaultPlaylistsIfNeeded()
        val news = db.categoryDao().upsertCategory(CategoryEntity(name = "News"))
        val culture = db.categoryDao().upsertCategory(CategoryEntity(name = "Society & Culture", sortOrder = 3))

        feedId = bed.addFeed(FeedEntity(url = "https://example.com/feed", title = "Feed", primaryCategoryId = news, secondaryCategoryId = culture))
        db.feedDao().insertFeedCategoryRef(FeedCategoryCrossRef(feedId, news, isPrimary = true))
        db.feedDao().insertFeedCategoryRef(FeedCategoryCrossRef(feedId, culture, isPrimary = false))
        val other = bed.addFeed(FeedEntity(url = "https://example.com/other", title = "\"Other\" ü 🎧", playbackSpeed = 1.75f, nextEpisode = NextEpisode.AS_SHOWN))
        db.feedDao().reorder(listOf(other, feedId))   // not the order of their names
        db.feedDao().setEpisodeSortOrder(other, EpisodeSortOrder.TITLE_ASC)
        db.feedDao().setEpisodeFilter(other, com.wittrplayer.app.data.local.entity.EpisodeFilter.UNPLAYED)
        db.feedDao().addFormerAddress(FormerAddressEntity("//example.com/dead", other))
        db.feedDao().addRemovedBook(RemovedBookEntity("docs/primary%3ABooks%2FDune", "docs/primary%3ABooks"))
        db.smartPlaylistDao().upsertPlaylist(SmartPlaylistEntity(
            name = "Mix", sortOrder = 9, playbackSpeedOverride = 1.25f,
            rulesJson = """[{"count":2,"source":"FEED","sourceId":$other,"order":"NEWEST","onlyDownloaded":false}]"""
        ))

        val states = PlayState.entries
        db.episodeDao().insertEpisodes((1..3_000).map { n ->
            val state = states[n % states.size]
            EpisodeEntity(
                feedId = if (n % 3 == 0) other else feedId, guid = "guid-$n", title = "Episode $n \"é\"", url = "https://example.com/$n.mp3",
                htmlDescription = "<p>Line 1\nLine 2 $n</p>", pubDate = 1_000_000L * n, duration = 60_000L * n, playState = state,
                playPosition = if (state == PlayState.IN_PROGRESS) 1_234L * n else 0L,
                playedFraction = if (state == PlayState.IN_PROGRESS) n / 3_001f else 0f,
                playCount = if (state == PlayState.PLAYED) n % 5 else 0, lastPlayed = if (state == PlayState.PLAYED) 5_000L + n else null,
                isStarred = n % 7 == 0, isProtected = n % 11 == 0, replayPending = n % 13 == 0, isArchived = n % 17 == 0,
                downloadState = if (n % 19 == 0) DownloadStateEnum.DELETED else DownloadStateEnum.NOT_DOWNLOADED
            )
        })
        // My Episodes in an order that follows from nothing else
        val myEpisodes = db.smartPlaylistDao().getMyEpisodesPlaylist()!!.id
        val ids = bed.episodes.getEpisodesForFeedList(feedId).map { it.id }
        val listed = listOf(ids[40], ids[2], ids[900], ids[17])
        listed.forEach { bed.episodeRepository.addToMyEpisodes(it) }
        db.queueSnapshotDao().replaceActiveSnapshot(
            QueueSnapshotEntity(sourcePlaylistId = myEpisodes, currentItemIndex = 2, currentItemPositionMs = 77L),
            listed.mapIndexed { i, id -> QueueSnapshotItemEntity(snapshotId = 0, episodeId = id, position = i, episodeTitleSnapshot = "T$i") }
        )
        bed.settings.edit {
            it[AppSettings.SKIP_BACK_SECONDS] = 15
            it[AppSettings.GLOBAL_PLAYBACK_SPEED] = 1.3f
            it[AppSettings.THEME] = "dark"
            it[AppSettings.COLOUR] = "PLUM"
            it[AppSettings.MY_EPISODES_ARTWORK] = "EPISODE"
            it[AppSettings.REMEMBER_CLOSED_CATEGORIES] = false
            it[AppSettings.SHOW_UNPLAYED_COUNTS] = true
            it[AppSettings.AUTOPLAY_NEWER_NEXT] = false
            it[AppSettings.NEXT_EPISODE] = NextEpisode.AS_SHOWN.name
            it[AppSettings.DOWNLOAD_ON_WIFI_ONLY] = false
        }
        downloadFolder = File(bed.context.getExternalFilesDir(null), "podcasts/$feedId").apply { mkdirs() }
        Unit
    }

    @After
    fun close() {
        folder.deleteRecursively()
        undoFolder.deleteRecursively()
        downloadFolder.deleteRecursively()
        bed.close()
    }

    @Test
    fun aRoundTrip_bringsEverythingBack() = runBlocking {
        // A folder entry with a book in it
        val shelf = db.feedDao().upsertFeed(FeedEntity(url = "content://docs/tree/b", title = "Books", isVirtualFeed = true, virtualFeedFolderPath = "content://docs/tree/b", pathInFolder = ""))
        val book = db.feedDao().upsertFeed(FeedEntity(url = "content://docs/tree/b/1", title = "Book 1", isVirtualFeed = true, virtualFeedFolderPath = "content://docs/tree/b/1", inFolder = shelf, pathInFolder = "Author/Book 1"))
        db.feedDao().recordStarted(book, episodeId = 7, now = 1_234L)
        val before = everything()
        val settings = bed.settings.data.first()
        val order = db.manualPlaylistDao().getPlaylistItems(db.smartPlaylistDao().getMyEpisodesPlaylist()!!.id)
        assertEquals(3_000, before.getValue("episodes").size)
        assertEquals(4, order.size)

        export()
        wipe()
        val info = backups.inspect(Uri.fromFile(backupFile))
        assertEquals(listOf(4, 3_000), listOf(info.feeds, info.episodes))
        backups.restore(info)

        for (table in tables) assertEquals(table, before.getValue(table), rows(table))
        assertEquals(settings, bed.settings.data.first())
        assertEquals(order, db.manualPlaylistDao().getPlaylistItems(db.smartPlaylistDao().getMyEpisodesPlaylist()!!.id))
        assertEquals(order.map { it.episodeId }, bed.episodes.getMyEpisodesOrdered().first().map { it.id })
        assertFalse(info.file.exists())
    }

    @Test
    fun aRestore_replacesWhatIsThere_andCanBeUndone() = runBlocking {
        export()
        val atBackup = everything()

        // Other data, which happens to use the same IDs
        wipe()
        playlists.seedDefaultPlaylistsIfNeeded()
        db.feedDao().upsertFeed(FeedEntity(url = "https://example.com/third", title = "Third"))
        bed.settings.edit { it[AppSettings.SKIP_SILENCE] = true; it[AppSettings.AUTO_BACKUP_FOLDER] = "content://mine" }
        val other = everything()

        restore()
        assertEquals(atBackup, everything())
        assertNull(bed.settings.data.first()[AppSettings.SKIP_SILENCE])              // replaced, not added to
        assertEquals("content://mine", bed.settings.data.first()[AppSettings.AUTO_BACKUP_FOLDER])   // belongs to this phone
        assertTrue(backups.lastRestoreTime() != null)

        backups.restore(backups.inspectUndo()!!)
        assertEquals(other, everything())
        assertEquals(true, bed.settings.data.first()[AppSettings.SKIP_SILENCE])
    }

    /** A yes or no in the settings, and 0 or 1 for a feed. */
    @Test
    fun aBackupFromBeforeInTheOrderShown_keepsTheChoices() = runBlocking {
        val other = bed.db.feedDao().getAllFeedsList().single { it.id != feedId }.id
        db.openHelper.writableDatabase.execSQL("UPDATE feeds SET newerEpisodeNext = 0 WHERE id = $other")
        db.openHelper.writableDatabase.execSQL("UPDATE feeds SET newerEpisodeNext = 1 WHERE id = $feedId")
        bed.settings.edit { it.remove(AppSettings.NEXT_EPISODE) }
        export()
        bed.settings.edit { it[AppSettings.NEXT_EPISODE] = NextEpisode.AS_SHOWN.name }
        restore()
        assertEquals(NextEpisode.OLDER, bed.settings.data.first().nextEpisode)
        assertEquals(NextEpisode.OLDER, db.feedDao().getFeedById(other)!!.nextEpisode)
        assertEquals(NextEpisode.NEWER, db.feedDao().getFeedById(feedId)!!.nextEpisode)

        // The same for a file with only settings, which adds to what is there
        bed.settings.edit { it[AppSettings.NEXT_EPISODE] = NextEpisode.AS_SHOWN.name }
        bed.settings.edit(SettingsBackup.parse("""{"autoplay_newer_next": false}""", replace = false))
        assertEquals(NextEpisode.OLDER, bed.settings.data.first().nextEpisode)
        bed.settings.edit(SettingsBackup.parse("""{"autoplay_newer_next": false, "next_episode_in_feed": "AS_SHOWN"}""", replace = false))
        assertEquals(NextEpisode.AS_SHOWN, bed.settings.data.first().nextEpisode)
    }

    /** Before the app was called WittrPlayer, its backups ended in .bpbak. A restore goes by what is in the file. */
    @Test
    fun aBackupFromBeforeTheRenameIsRestored() = runBlocking {
        export()
        val atBackup = everything()
        val old = File(folder, "BeyondPod_backup_20261220_120000.bpbak").apply { writeBytes(backupFile.readBytes()) }
        wipe()
        restore(old)
        assertEquals(atBackup, everything())
    }

    @Test
    fun downloads_countOnlyWhenTheirFileIsHere() = runBlocking {
        val all = bed.episodes.getEpisodesForFeedList(feedId)
        val here = File(downloadFolder, "here.mp3").apply { writeText("audio") }
        val gone = File(downloadFolder, "gone.mp3").apply { writeText("audio") }
        val notOurs = File(folder, "not-ours.mp3").apply { writeText("audio") }
        fun downloaded(i: Int, path: String) = all[i].copy(
            downloadState = DownloadStateEnum.DOWNLOADED, localFilePath = path, downloadId = 900_000L + i, downloadedAt = 5L, isProtected = true
        )
        bed.episodes.upsertEpisode(downloaded(0, here.path))
        bed.episodes.upsertEpisode(downloaded(1, gone.path))
        bed.episodes.upsertEpisode(downloaded(2, notOurs.path))
        bed.episodes.upsertEpisode(downloaded(3, File(downloadFolder, "../../../files/../../databases/wittrplayer.db").path))
        bed.episodes.upsertEpisode(all[4].copy(
            downloadState = DownloadStateEnum.DOWNLOADING, downloadId = 900_100L, downloadMobileAllowed = true, downloadAttempts = 2, downloadRetryAt = 5L
        ))
        bed.episodes.upsertEpisode(all[5].copy(downloadState = DownloadStateEnum.QUEUED))   // only marked for streaming
        export()
        assertTrue(gone.delete())
        restore()

        suspend fun state(i: Int) = bed.episode(all[i].id).let { Triple(it.downloadState, it.localFilePath, it.downloadId) }
        val none = Triple(DownloadStateEnum.NOT_DOWNLOADED, null, null)
        assertEquals(Triple(DownloadStateEnum.DOWNLOADED, here.path, null), state(0))
        assertEquals(listOf(none, none, none, none), (1..4).map { state(it) })
        assertEquals(Triple(DownloadStateEnum.QUEUED, null, null), state(5))
        assertEquals(listOf(false, 0, null), bed.episode(all[4].id).run { listOf(downloadMobileAllowed, downloadAttempts, downloadRetryAt) })
        assertTrue(notOurs.exists())
    }

    /** Android restores the database by itself after a new installation, without the audio. */
    @Test
    fun aDatabaseRestoredByAndroid_isCheckedOnce() = runBlocking {
        val marker = File(bed.context.noBackupFilesDir, "files_checked").apply { delete() }
        val here = File(downloadFolder, "here.mp3").apply { writeText("audio") }
        val (a, b, c) = bed.episodes.getEpisodesForFeedList(feedId)
        bed.episodes.upsertEpisode(a.copy(downloadState = DownloadStateEnum.DOWNLOADED, localFilePath = here.path))
        bed.episodes.upsertEpisode(b.copy(downloadState = DownloadStateEnum.DOWNLOADED, localFilePath = File(downloadFolder, "gone.mp3").path))
        bed.episodes.upsertEpisode(c.copy(downloadState = DownloadStateEnum.DOWNLOADING, downloadId = 900_200L))
        val files = DownloadedFiles(bed.context, db)

        files.checkAfterSystemRestore()
        assertEquals(listOf(DownloadStateEnum.DOWNLOADED, DownloadStateEnum.NOT_DOWNLOADED, DownloadStateEnum.NOT_DOWNLOADED),
            listOf(a, b, c).map { bed.episode(it.id).downloadState })
        assertEquals(listOf(here.path, null, null), listOf(a, b, c).map { bed.episode(it.id).localFilePath })
        assertNull(bed.episode(c.id).downloadId)
        assertTrue(marker.exists())

        // Not again: from now on the app itself keeps the states up to date
        bed.episodes.upsertEpisode(b.copy(downloadState = DownloadStateEnum.DOWNLOADING))
        files.checkAfterSystemRestore()
        assertEquals(DownloadStateEnum.DOWNLOADING, bed.episode(b.id).downloadState)
    }

    @Test
    fun replacedDownloads_stayForTheUndo() = runBlocking {
        export()
        val file = File(downloadFolder, "new.mp3").apply { writeText("audio") }
        val id = bed.episodes.getEpisodesForFeedList(feedId).first().id
        bed.episodes.updateDownloadState(id, DownloadStateEnum.DOWNLOADED, file.path)

        restore()
        assertEquals(DownloadStateEnum.NOT_DOWNLOADED, bed.episode(id).downloadState.takeIf { it != DownloadStateEnum.DELETED } ?: DownloadStateEnum.NOT_DOWNLOADED)
        backups.expireUndo()                       // too early to delete anything
        bed.downloads.runGlobalRetentionCleanup()
        assertTrue(file.exists())

        backups.restore(backups.inspectUndo()!!)
        assertEquals(file.path, bed.episode(id).localFilePath)

        // A week after a restore without undo, the file goes
        restore()
        assertTrue(File(undoFolder, "before_restore.${BackupFile.EXTENSION}").setLastModified(System.currentTimeMillis() - 8 * 86_400_000L))
        backups.expireUndo()
        assertFalse(file.exists())
        assertNull(backups.inspectUndo())
    }

    @Test
    fun folderFeeds_keepTheirEpisodesWithoutAccessToTheFolder() = runBlocking {
        val folderFeed = db.feedDao().upsertFeed(FeedEntity(
            url = "content://folder/tree/a", title = "Mine", isVirtualFeed = true, virtualFeedFolderPath = "content://folder/tree/a"
        ))
        bed.episodes.upsertEpisode(EpisodeEntity(
            feedId = folderFeed, guid = "content://folder/a.mp3", url = "content://folder/a.mp3", title = "Own file", playState = PlayState.PLAYED,
            downloadState = DownloadStateEnum.DOWNLOADED, localFilePath = "content://folder/a.mp3"
        ))
        export()
        restore()
        val episode = bed.episodes.getEpisodesForFeedList(folderFeed).single()
        assertEquals(PlayState.PLAYED, episode.playState)
        assertNull(episode.localFilePath)
    }

    private fun zip(vararg entries: Pair<String, String>) = File(folder, "other.zip").apply {
        ZipOutputStream(outputStream()).use { out ->
            entries.forEach { (name, text) -> out.putNextEntry(ZipEntry(name)); out.write(text.toByteArray()); out.closeEntry() }
        }
    }

    private fun refusal(file: File): String = assertThrows(BackupException::class.java) { runBlocking { restore(file) } }.message!!

    @Test
    fun filesThatCannotBeRestored_areRefusedAndChangeNothing() = runBlocking {
        val before = everything()
        val settings = bed.settings.data.first()
        export()
        val good = ZipFile(backupFile).use { zip ->
            zip.entries().toList().associate { entry -> entry.name to zip.getInputStream(entry).bufferedReader().readText() }
        }
        fun changed(name: String, change: (String) -> String) =
            zip(*good.map { (key, text) -> key to if (key == name) change(text) else text }.toTypedArray())

        assertTrue("newer version" in refusal(changed("BackupManifest.txt") { it.replace("FormatVersion=2", "FormatVersion=4") }))
        assertTrue("newer version" in refusal(changed("BackupManifest.txt") {
            it.replace("FormatVersion=2", "FormatVersion=3").replace(Regex("DatabaseVersion=\\d+"), "DatabaseVersion=9999")
        }))
        assertTrue("original BeyondPod" in refusal(zip("BackupManifest.txt" to "BeyondPodVersion=4.3.321\n", "beyondpod.db.autobak" to "x")))
        assertTrue("not a backup" in refusal(zip("readme.txt" to "hello")))
        assertTrue("not a backup" in refusal(File(folder, "text.txt").apply { writeText("hello") }))

        // The file is cut off, an episode is broken, a value is unknown, the settings are no settings, a part is missing
        val cut = File(folder, "cut.zip").apply { writeBytes(backupFile.readBytes().let { it.copyOf(it.size / 2) }) }
        assertTrue("damaged" in refusal(cut))
        assertTrue("damaged" in refusal(changed("episodes.json") { it.dropLast(500) }))
        assertTrue("damaged" in refusal(changed("episodes.json") { it.replaceFirst("\"IN_PROGRESS\"", "\"HALF\"") }))
        assertTrue("damaged" in refusal(changed("episodes.json") { it.replaceFirst("guid-2\"", "guid-1\"").replaceFirst("guid-4\"", "guid-1\"") }))
        assertTrue("damaged" in refusal(changed("settings.json") { "[]" }))
        assertTrue("damaged" in refusal(zip(*good.filterKeys { it != "queue.json" }.toList().toTypedArray())))

        assertEquals(before, everything())
        assertEquals(settings, bed.settings.data.first())
        assertNull(backups.inspectUndo())
        assertEquals(emptyList<String>(), bed.context.cacheDir.list()!!.filter { it.startsWith("restore") && it.endsWith(".tmp") })
    }

    @Test
    fun aBackupFromAnOlderOrNewerApp_fillsInMissingColumnsAndIgnoresUnknownOnes() = runBlocking {
        export()
        val entries = ZipFile(backupFile).use { zip ->
            zip.entries().toList().map { entry ->
                val text = zip.getInputStream(entry).bufferedReader().readText()
                entry.name to if (entry.name != "feeds.json") text else
                    text.replace(Regex("\"autoAddToMyEpisodes\":\\d,"), "\"addedLater\":\"x\",").replace(Regex("\"fingerprintType\":-?\\d+,"), "")
            }
        }
        restore(zip(*entries.toTypedArray()))
        assertEquals(setOf(listOf<String?>(null)), rows("feeds", "autoAddToMyEpisodes").toSet())
        assertEquals(2, db.feedDao().getAllFeedsList().size)
    }

    /** Up to database version 15 a feed had a value of its own for these, and no feed could follow the global setting. */
    @Test
    fun aBackupFromBeforeFeedsCouldFollowTheseSettings_letsUnchangedOnesFollowThem() = runBlocking {
        export()
        val entries = ZipFile(backupFile).use { zip ->
            zip.entries().toList().map { entry ->
                val text = zip.getInputStream(entry).bufferedReader().readText()
                var feed = 0
                entry.name to when (entry.name) {
                    "BackupManifest.txt" -> text.replace(Regex("DatabaseVersion=\\d+"), "DatabaseVersion=15")
                    "feeds.json" -> text.replace(Regex("\"(autoAddToMyEpisodes|skipIntroSeconds|skipOutroSeconds|maxTrackAgeDays)\":\\d+,"), "")
                        .replace(Regex("\"id\":\\d+,")) {
                            it.value + if (feed++ == 0) "\"autoAddToMyEpisodes\":1,\"skipIntroSeconds\":0,\"skipOutroSeconds\":0,\"maxTrackAgeDays\":99999,"
                                       else "\"autoAddToMyEpisodes\":0,\"skipIntroSeconds\":30,\"skipOutroSeconds\":0,\"maxTrackAgeDays\":99999,"
                        }
                    else -> text
                }
            }
        }
        restore(zip(*entries.toTypedArray()))
        assertEquals(
            setOf(listOf(null, null, null, null), listOf("0", "30", null, null)),
            rows("feeds", "autoAddToMyEpisodes, skipIntroSeconds, skipOutroSeconds, maxTrackAgeDays").toSet()
        )
    }

    /** What the never finished export of earlier builds wrote: entities as JSON, and episode states by address and GUID. */
    @Test
    fun theFirstFormat_stillRestores() = runBlocking {
        bed.server.pages["/old.rss"] = """<?xml version="1.0"?><rss version="2.0"><channel><title>Old</title>
            <item><title>One</title><guid>a|1</guid><enclosure url="http://example.com/1.mp3" type="audio/mpeg"/></item>
            <item><title>Two</title><guid>2</guid><enclosure url="http://example.com/2.mp3" type="audio/mpeg"/></item></channel></rss>"""
        val url = bed.server.url("/old.rss")
        fun feed(id: Int, url: String) = """{"id":$id,"url":"$url","title":"Old","description":"","author":"","website":"","language":"",
            "primaryCategoryId":4,"isVirtualFeed":false,"sortOrder":0,"priority":0,"hasAuthPassword":false,"downloadStrategy":"GLOBAL",
            "maxEpisodesToKeep":8,"allowCleanupForManual":false,"skipIntroSeconds":0,"skipOutroSeconds":0,"playbackVolumeBoost":0,
            "displayType":0,"showDescription":true,"useCustomImage":false,"lastUpdated":5,"lastUpdateFailed":false,"useGoogleProxy":false,
            "maxTrackAgeDays":99999,"fingerprintType":2,"audioSettingsSpeedIndex":-1,"createdAt":5,"isHidden":false,"gpodderSubscribed":true}"""
        fun playlist(id: Int, name: String, rules: String) = """{"id":$id,"name":"$name","sortOrder":$id,"isDefault":true,"ruleMode":"FILTER_RULES",
            "rulesJson":"${rules.replace("\"", "\\\"")}","maxItems":0,"episodeSortOrder":"PUB_DATE_DESC","autoPlay":false,"continueOnComplete":true,
            "onEmptyAction":"DO_NOTHING"}"""
        fun state(play: String, position: Int, starred: Boolean) =
            """{"playState":"$play","playPositionMs":$position,"isStarred":$starred,"isProtected":false,"playCount":2,"playedFraction":0.5}"""
        restore(zip(
            "BackupManifest.txt" to "BeyondPodRevivalVersion=5.0.0\nBackupFormatVersion=1\nBackupDate=5\nFeedCount=2\n",
            "feeds.json" to "[${feed(7, url)},${feed(8, "$url/")}]",
            "categories.json" to """[{"id":4,"name":"Old category","color":-1,"sortOrder":0,"isExpanded":true,"autoUpdate":true}]""",
            "smart_playlists.json" to "[" + playlist(1, "Feed 8", """[{"field":"FEED_ID","operator":"IS","value":"8"}]""") + "," +
                playlist(2, "My Episodes", """[{"field":"IS_IN_MY_EPISODES","operator":"IS","value":"true"}]""") + "]",
            "feed_categories.json" to """[{"feedId":7,"categoryId":4,"isPrimary":true},{"feedId":8,"categoryId":4,"isPrimary":true}]""",
            "episode_states.json" to """{"$url|a|1":${state("IN_PROGRESS", 900, true)},"$url/|2":${state("NEW", 0, false)}}""",
            "queue_snapshot.json" to """["http://example.com/1.mp3"]""", "settings.json" to "{}"
        ))
        assertEquals(listOf(listOf<String?>("7", "4", "8", "1")), rows("feeds", "id, primaryCategoryId, maxEpisodesToKeep, sortOrder"))
        assertEquals(listOf(listOf<String?>("7", "4")), rows("feed_category_cross_ref", "feedId, categoryId"))
        assertEquals("My Episodes", db.smartPlaylistDao().getMyEpisodesPlaylist()!!.name)
        assertTrue("\"7\"" in db.smartPlaylistDao().getPlaylistById(1)!!.rulesJson)
        assertEquals(15, bed.settings.data.first()[AppSettings.SKIP_BACK_SECONDS])   // it has no settings to restore

        // The next update brings the episodes, with their state
        bed.feeds.refreshFeed(7).getOrThrow()
        val (one, two) = bed.episodes.getEpisodesForFeedList(7).sortedBy { it.title }
        assertEquals(listOf("One", PlayState.IN_PROGRESS, 900L, true, 2), listOf(one.title, one.playState, one.playPosition, one.isStarred, one.playCount))
        assertEquals(PlayState.NEW, two.playState)
    }

    @Test
    fun theSettingsFile_worksOnItsOwn() = runBlocking {
        val json = SettingsBackup.toJson(bed.settings.data.first())
        bed.settings.edit { it[AppSettings.THEME] = "light"; it[AppSettings.COLOUR] = "BLUE"; it[AppSettings.SKIP_SILENCE] = true }
        val change = SettingsBackup.parse(json, replace = false)
        bed.settings.edit { change(it) }
        val prefs = bed.settings.data.first()
        assertEquals(listOf("dark", true, 1.3f), listOf(prefs[AppSettings.THEME], prefs[AppSettings.SKIP_SILENCE], prefs[AppSettings.GLOBAL_PLAYBACK_SPEED]))
        assertEquals("the colour of the app comes back with the theme", "PLUM", prefs[AppSettings.COLOUR])

        // A file from before streaming had its own setting
        val old = SettingsBackup.parse("""{"download_on_wifi_only":true}""", replace = false)
        bed.settings.edit { old(it) }
        assertEquals(true, bed.settings.data.first()[AppSettings.STREAM_ON_WIFI_ONLY])
        assertNotEquals(json, SettingsBackup.toJson(bed.settings.data.first()))
    }

    /** From a file that was changed by hand. "Older than -1 days" would delete every download. */
    @Test
    fun numbersThatNoSettingCanHave_areLeftOutOfARestore() {
        val prefs = androidx.datastore.preferences.core.mutablePreferencesOf(AppSettings.GLOBAL_MAX_KEEP to 3)
        SettingsBackup.parse(
            """{"global_delete_older_than_days": -1, "global_download_count": 2000000, "global_max_keep": 10, "skip_back_seconds": 0}""",
            replace = true
        )(prefs)
        assertEquals(null, prefs[AppSettings.GLOBAL_DELETE_OLDER_THAN_DAYS])
        assertEquals(null, prefs[AppSettings.GLOBAL_DOWNLOAD_COUNT])
        assertEquals(10, prefs[AppSettings.GLOBAL_MAX_KEEP])
        assertEquals(0, prefs[AppSettings.SKIP_BACK_SECONDS])
    }
}
