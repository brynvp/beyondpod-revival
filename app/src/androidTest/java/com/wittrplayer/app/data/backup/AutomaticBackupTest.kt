package com.wittrplayer.app.data.backup

import android.content.ContentValues
import android.content.ContextWrapper
import android.os.Build
import android.os.Environment
import android.provider.MediaStore.MediaColumns
import androidx.core.net.toUri
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import com.wittrplayer.app.BuildConfig
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.createOldDatabase
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.isFinished
import com.wittrplayer.app.data.local.insertRow
import com.wittrplayer.app.data.repository.DownloadTestBed
import com.wittrplayer.app.data.repository.PlaylistRepositoryImpl
import com.wittrplayer.app.data.settings.AppSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/** The four automatic backups (§7.9), in a folder of the test and in Download. */
@RunWith(AndroidJUnit4::class)
class AutomaticBackupTest {

    private val bed = DownloadTestBed()
    /** The app itself runs too, and its own backup work would take a file that waits at the normal place. */
    private val context = object : ContextWrapper(bed.context) {
        override fun getNoBackupFilesDir() = File(super.getNoBackupFilesDir(), "test").apply { mkdirs() }
    }
    private val place = File(context.cacheDir, "automatic-backup-test").apply { deleteRecursively() }
    private val picked = File(place, "picked")
    private val inApp = File(place, "in-app")
    private val undoFolder = File(context.filesDir, "restore_undo")
    private val waiting = UpdateBackup.waitingFile(context)
    private val oldDatabase = "before-update-test.db"
    private var isFolderBroken = false

    private val storage = object : BackupStorage(context) {
        override fun folder(prefs: Preferences): BackupFolder =
            if (isFolderBroken) throw BackupException("No folder")
            else FileFolder(if (prefs[AppSettings.AUTO_BACKUP_FOLDER] == null) place else picked)
        override val appFolder get() = FileFolder(inApp)
    }
    private val backups = BackupManager(
        context, bed.db, bed.settings, bed.downloadManager, bed.finished, DownloadedFiles(context, bed.db, bed.downloadManager),
        PlaylistRepositoryImpl(bed.db.smartPlaylistDao(), bed.episodes, bed.db.feedDao()),
        object : RestoreAppState {
            override suspend fun pause() = Unit
            override suspend fun resume() = Unit
        },
        storage
    )

    private val day = 86_400_000L
    private val installed = context.packageManager.getPackageInfo(context.packageName, 0).firstInstallTime
    private val three = listOf(BackupSlot.DAILY, BackupSlot.WEEKLY, BackupSlot.MONTHLY)

    @Before
    @After
    fun clean() {
        waiting.deleteRecursively()
        undoFolder.deleteRecursively()
        place.deleteRecursively()
        context.deleteDatabase(oldDatabase)
    }

    @After
    fun close() = bed.close()

    /** The number of podcasts in each backup. */
    private suspend fun podcasts() = backups.saved().mapValues { it.value.feeds }

    private suspend fun addFeed(n: Int) = bed.addFeed(FeedEntity(url = "https://example.com/$n", title = "Feed $n"))

    @Test
    fun theFirstStart_makesThreeBackups_andEachIsReplacedInItsOwnTime() = runBlocking {
        addFeed(1)
        backups.backUp(onlyMissing = true, now = installed + 1_000)
        assertEquals(three.map { it.fileName }.toSet(), place.list()!!.toSet())
        assertEquals(three.associateWith { 1 }, podcasts())
        assertEquals(installed + 1_000, bed.settings.data.first()[AppSettings.AUTO_BACKUP_LAST])

        addFeed(2)
        backups.backUp(onlyMissing = true, now = installed + 40 * day)   // what every app start does
        assertEquals(three.associateWith { 1 }, podcasts())
        backups.backUp(now = installed + 2 * day)
        assertEquals(mapOf(BackupSlot.DAILY to 2, BackupSlot.WEEKLY to 1, BackupSlot.MONTHLY to 1), podcasts())
        addFeed(3)
        backups.backUp(now = installed + 8 * day)
        assertEquals(mapOf(BackupSlot.DAILY to 3, BackupSlot.WEEKLY to 3, BackupSlot.MONTHLY to 1), podcasts())
        addFeed(4)
        backups.backUp(now = installed + 31 * day)
        assertEquals(three.associateWith { 4 }, podcasts())
        assertEquals(3, place.list()!!.size)
        assertEquals(installed + 31 * day, backups.saved().getValue(BackupSlot.MONTHLY).createdAt)
    }

    @Test
    fun anEmptyLibrary_neverReplacesABackupWithPodcasts() = runBlocking {
        backups.backUp(now = installed + 1_000)
        assertEquals(three.associateWith { 0 }, podcasts())
        addFeed(1)
        backups.backUpNow(now = installed + 2_000)
        assertEquals(1, podcasts()[BackupSlot.DAILY])

        bed.db.feedDao().getAllFeedsList().forEach { bed.db.feedDao().deleteFeed(it) }
        backups.backUp(now = installed + 100 * day)
        assertEquals(mapOf(BackupSlot.DAILY to 1, BackupSlot.WEEKLY to 0, BackupSlot.MONTHLY to 0), podcasts())
        assertThrows(BackupException::class.java) { runBlocking { backups.backUpNow() } }
        assertEquals(1, podcasts()[BackupSlot.DAILY])

        // Nobody knows what is in this one, so it stays
        File(place, BackupSlot.WEEKLY.fileName).writeText("unreadable")
        backups.backUp(now = installed + 200 * day)
        assertEquals("unreadable", File(place, BackupSlot.WEEKLY.fileName).readText())
    }

    @Test
    fun backupsOfAnotherInstallation_areNotReplacedRightAway() = runBlocking {
        addFeed(1)
        backups.backUp(now = installed + 1_000)
        bed.settings.edit { it.clear() }   // a new installation, which finds these files in the folder that the user picked
        addFeed(2)
        val now = installed + 60 * day
        backups.backUp(now = now)
        assertEquals(three.associateWith { 1 }, podcasts())
        assertEquals(installed + 1_000, bed.settings.data.first()[AppSettings.AUTO_BACKUP_LAST])
        backups.backUp(now = now + day)
        assertEquals(mapOf(BackupSlot.DAILY to 2, BackupSlot.WEEKLY to 1, BackupSlot.MONTHLY to 1), podcasts())
    }

    @Test
    fun anAutomaticBackup_canBeRestored() = runBlocking {
        addFeed(1)
        backups.backUpNow()
        addFeed(2)
        backups.restore(backups.inspect(BackupSlot.DAILY))
        assertEquals(listOf("Feed 1"), bed.db.feedDao().getAllFeedsList().map { it.title })
        backups.restore(backups.inspectUndo()!!)
        assertEquals(2, bed.db.feedDao().getAllFeedsList().size)
    }

    // ── Before an update ──────────────────────────────────────────────────────

    private fun oldDatabaseWithPodcasts() = createOldDatabase(context, oldDatabase, 5).use { db ->
        db.insertRow("feeds", mapOf("id" to "1", "url" to "'https://example.com/a'", "title" to "'A'", "downloadStrategy" to "'MANUAL'", "episodeSortOrder" to "NULL"))
        db.insertRow("feeds", mapOf("id" to "2", "url" to "'https://example.com/b'", "title" to "'B'", "downloadStrategy" to "'GLOBAL'", "episodeSortOrder" to "NULL"))
        db.insertRow("episodes", mapOf(
            "id" to "10", "feedId" to "1", "guid" to "'g'", "url" to "'https://example.com/g.mp3'", "title" to "'G'",
            "downloadState" to "'NOT_DOWNLOADED'", "playState" to "'PLAYED'", "isStarred" to "1"
        ))
    }

    /** Opens the old database like the app does, which migrates it. */
    private fun update() = WittrPlayerDatabase.build(context, oldDatabase, storage).run {
        val version = openHelper.writableDatabase.version
        close()
        version
    }

    /** The first part of [update], with the settings of the test instead of those of the app. */
    private fun backUpBeforeUpdate() =
        UpdateBackup(context, bed.settings, storage, context.getDatabasePath(oldDatabase), WittrPlayerDatabase.VERSION).run()

    @Test
    fun anUpdate_makesABackupBeforeTheMigrations_whichCanBeRestored() = runBlocking {
        oldDatabaseWithPodcasts()
        assertEquals(WittrPlayerDatabase.VERSION, update())

        val file = File(place, BackupSlot.BEFORE_UPDATE.fileName)
        assertEquals(listOf(file.name), place.list()!!.toList())
        assertFalse(waiting.exists())
        val extracted = File(place, "old.db")
        BackupArchive.open(file).use { it.extractDatabase(extracted) }
        assertEquals("the old version, untouched", 5, UpdateBackup.openSafely(extracted).use { it.version })
        assertTrue(extracted.delete())
        val saved = backups.saved().getValue(BackupSlot.BEFORE_UPDATE)
        assertEquals(listOf(BuildConfig.VERSION_NAME, 2, 1), listOf(saved.appVersion, saved.feeds, saved.episodes))

        // Nothing to do at the next start
        assertTrue(file.delete())
        update()
        assertFalse(file.exists())
    }

    @Test
    fun theBackupBeforeAnUpdate_bringsEverythingBack() = runBlocking {
        oldDatabaseWithPodcasts()
        update()
        addFeed(9)
        val info = backups.inspect(BackupSlot.BEFORE_UPDATE)
        assertEquals(listOf(2, 1, false), listOf(info.feeds, info.episodes, info.isFirstFormat))
        backups.restore(info)
        assertEquals(listOf("A", "B"), bed.db.feedDao().getAllFeedsList().map { it.title }.sorted())
        assertTrue(bed.episode(10).run { isStarred && isFinished })
        // What only the migrations know: the key of the address
        assertEquals(1L, bed.db.feedDao().getFeedByUrl("https://example.com/a")!!.id)
    }

    @Test
    fun aFolderThatDoesNotWork_doesNotStopTheUpdate_andTheBackupFollowsLater() = runBlocking {
        oldDatabaseWithPodcasts()
        isFolderBroken = true
        assertEquals(WittrPlayerDatabase.VERSION, update())
        assertTrue(waiting.isFile)
        assertEquals("it can be restored already", 2, backups.saved().getValue(BackupSlot.BEFORE_UPDATE).feeds)
        assertEquals(2, backups.inspect(BackupSlot.BEFORE_UPDATE).also { backups.forget(it) }.feeds)
        assertThrows(BackupException::class.java) { runBlocking { backups.backUp() } }

        isFolderBroken = false
        backups.backUp()
        assertFalse(waiting.exists())
        assertTrue(File(place, BackupSlot.BEFORE_UPDATE.fileName).isFile)
    }

    @Test
    fun theBackupBeforeAnUpdate_isMadeWithAutomaticBackupOff() = runBlocking {
        bed.settings.edit { it[AppSettings.AUTO_BACKUP_ENABLED] = false }
        oldDatabaseWithPodcasts()
        isFolderBroken = true
        backUpBeforeUpdate()
        assertTrue(waiting.isFile)

        // The next start stores it
        assertThrows(BackupException::class.java) { runBlocking { backups.deliverUpdateBackup() } }
        isFolderBroken = false
        backups.deliverUpdateBackup()
        assertEquals(listOf(BackupSlot.BEFORE_UPDATE.fileName), place.list()!!.toList())
        assertNull(bed.settings.data.first()[AppSettings.UPDATE_BACKUP_PROBLEM])
        isFolderBroken = true
        backups.deliverUpdateBackup()   // nothing waits, so the folder does not matter
    }

    @Test
    fun aBackupBeforeAnUpdateThatFails_isReportedUntilOneWorks() = runBlocking {
        oldDatabaseWithPodcasts()
        waiting.mkdirs()                       // no file can be written there
        File(waiting, "x").writeText("x")
        backUpBeforeUpdate()
        assertEquals("the file could not be written", bed.settings.data.first()[AppSettings.UPDATE_BACKUP_PROBLEM])

        waiting.deleteRecursively()
        context.deleteDatabase(oldDatabase)
        oldDatabaseWithPodcasts()
        backUpBeforeUpdate()
        assertNull(bed.settings.data.first()[AppSettings.UPDATE_BACKUP_PROBLEM])
    }

    @Test
    fun accessToDownload_movesTheBackups_butNotOverThoseOfAnEarlierInstallation() = runBlocking {
        addFeed(1)
        backups.backUp(now = installed + 1_000)
        File(place, BackupSlot.WEEKLY.fileName).delete()
        val earlier = File(place, BackupSlot.DAILY.fileName).readBytes()
        addFeed(2)
        bed.settings.edit { it[AppSettings.AUTO_BACKUP_FOLDER] = "content://picked" }
        backups.backUp(now = installed + 2_000)
        picked.copyRecursively(inApp)          // as if these were made without access to Download
        bed.settings.edit { it.remove(AppSettings.AUTO_BACKUP_FOLDER) }

        backups.moveToDownload()
        assertEquals("the one that was missing", mapOf(BackupSlot.DAILY to 1, BackupSlot.WEEKLY to 2, BackupSlot.MONTHLY to 1), podcasts())
        val now = installed + 60 * day
        backups.backUp(now = now)
        assertTrue("it gets a full period", earlier.contentEquals(File(place, BackupSlot.DAILY.fileName).readBytes()))
        backups.backUp(now = now + day)
        assertEquals(2, podcasts()[BackupSlot.DAILY])
    }

    @Test
    @SdkSuppress(maxSdkVersion = Build.VERSION_CODES.P)
    fun onAndroid8And9_backupsGoToDownload_withThePermission() {
        val real = BackupStorage(context)
        assertTrue("run the tests with all permissions granted (adb install -g)", real.hasDownloadAccess)
        @Suppress("DEPRECATION")
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val before = File(downloads, "${BackupFile.APP_NAME}/Backups/${BackupSlot.MONTHLY.fileName}")
        org.junit.Assume.assumeFalse("leaves a real backup alone", before.exists())
        val valid = runBlocking {
            addFeed(1)
            backups.backUpNow()
            File(place, BackupSlot.DAILY.fileName)
        }
        val files = real.files(emptyPreferences())
        try {
            files.replace(BackupSlot.MONTHLY, valid)
            assertTrue(before.isFile)
        } finally {
            files.find(BackupSlot.MONTHLY)?.let(files::delete)
        }
        assertFalse(before.exists())
    }

    @Test
    fun anotherFolder_getsItsOwnBackups_andTheOneFromBeforeTheUpdate() = runBlocking {
        addFeed(1)
        bed.settings.edit { it[AppSettings.AUTO_BACKUP_FOLDER] = "content://picked" }
        backups.backUp(now = installed + 1_000)
        oldDatabaseWithPodcasts()
        backUpBeforeUpdate()
        assertEquals(BackupSlot.entries.map { it.fileName }.toSet(), picked.list()!!.toSet())

        backups.useFolder(null)
        assertNull(bed.settings.data.first()[AppSettings.AUTO_BACKUP_FOLDER])
        backups.backUp(onlyMissing = true)
        assertEquals(BackupSlot.entries.toSet(), backups.saved().keys)
        assertEquals(2, backups.saved().getValue(BackupSlot.BEFORE_UPDATE).feeds)
        assertEquals("the old folder keeps its files", 4, picked.list()!!.size)
    }

    @Test
    fun aDamagedOldDatabase_isNotDeleted() {
        oldDatabaseWithPodcasts()
        val file = context.getDatabasePath(oldDatabase)
        file.writeBytes(file.readBytes().also { it.fill(7, fromIndex = 4_096) })
        UpdateBackup(context, bed.settings, storage, file, WittrPlayerDatabase.VERSION).run()
        assertTrue(file.length() > 4_096)
        assertFalse(waiting.exists())
        assertNull(place.list())
    }

    // ── Download ──────────────────────────────────────────────────────────────

    private fun text(content: String) = File(context.cacheDir, "download-test.tmp").apply { writeText(content) }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.Q)
    fun theDownloadFolder_keepsOneFileForEachBackup() {
        val download = DownloadFolder(context, "Download/${BackupFile.APP_NAME}Test/Backups")
        download.list().forEach(download::delete)
        try {
            val safe = SafeBackupFiles(download, context.cacheDir) { if (it.length() == 0L) throw IOException() }
            safe.replace(BackupSlot.DAILY, text("one"))
            safe.replace(BackupSlot.WEEKLY, text("week"))
            safe.replace(BackupSlot.DAILY, text("two"))
            assertEquals(setOf(BackupSlot.DAILY.fileName, BackupSlot.WEEKLY.fileName), download.list().map { it.name }.toSet())
            assertEquals(2, download.list().size)
            val daily = safe.find(BackupSlot.DAILY)!!
            assertEquals("two", safe.read(daily).reader().readText())
            assertEquals("the name on disk", BackupSlot.DAILY.fileName, nameOnDisk(daily))

            // Android numbers a file when the name is taken, by a file from before the app was reinstalled for example
            context.contentResolver.update(daily.id.toUri(), ContentValues().apply {
                put(MediaColumns.DISPLAY_NAME, BackupSlot.DAILY.fileName.replace(".", " (1)."))
            }, null, null)
            assertEquals("two", safe.read(safe.find(BackupSlot.DAILY)!!).reader().readText())
            safe.replace(BackupSlot.DAILY, text("three"))
            assertEquals(2, download.list().size)
        } finally {
            download.list().forEach(download::delete)
        }
    }

    private fun nameOnDisk(item: BackupFolder.Item) =
        context.contentResolver.query(item.id.toUri(), arrayOf(MediaColumns.DISPLAY_NAME), null, null, null)!!
            .use { it.moveToFirst(); it.getString(0) }

    /** This runs on every first start, not only after Android restored the settings of another phone. */
    @Test
    fun theFirstStart_forgetsTheFolderOfAnotherPhone_butNotTheWelcome() = runBlocking {
        for (isDone in listOf(false, true)) {
            bed.settings.edit {
                it[AppSettings.ONBOARDING_DONE] = isDone
                it[AppSettings.ONBOARDING_STEP] = "DOWNLOADS"
                it[AppSettings.STARTER_FEED_DONE] = true
                it[AppSettings.AUTO_BACKUP_LAST] = 5L
            }
            backups.forgetFolderOfOtherPhone()
            with(bed.settings.data.first()) {
                assertEquals(isDone, this[AppSettings.ONBOARDING_DONE])
                assertEquals("DOWNLOADS", this[AppSettings.ONBOARDING_STEP])
                assertEquals(true, this[AppSettings.STARTER_FEED_DONE])
                assertNull(this[AppSettings.AUTO_BACKUP_LAST])
            }
        }
    }
}
