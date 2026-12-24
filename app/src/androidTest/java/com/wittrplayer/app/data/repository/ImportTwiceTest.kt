package com.wittrplayer.app.data.repository

import android.net.Uri
import androidx.datastore.preferences.core.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkManager
import com.google.gson.Gson
import com.wittrplayer.app.data.local.entity.CategoryEntity
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.domain.usecase.feed.ImportOpmlUseCase
import com.wittrplayer.app.service.FailureReasons
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The same podcast list twice, or lists of two apps with podcasts in common. */
@RunWith(AndroidJUnit4::class)
class ImportTwiceTest {

    private val bed = DownloadTestBed().apply { feeds.fetcher.patienceMs = listOf(1_000) }
    private val feedDao = bed.db.feedDao()
    private val categories = CategoryRepositoryImpl(bed.db.categoryDao(), feedDao, bed.db.smartPlaylistDao(), Gson())
    private val allKnown = "All podcasts in this file are already in your list."

    @After
    fun close() = bed.close()

    private fun url(path: String) = bed.server.url(path)

    private fun serve(path: String, title: String = "Title of $path", vararg guids: String = arrayOf("$path-1", "$path-2")) {
        bed.server.pages[path] = guids.withIndex().joinToString("", "<rss version=\"2.0\"><channel><title>$title</title>", "</channel></rss>") { (n, it) ->
            "<item><title>Test episode $it</title><guid>$it</guid><pubDate>0${n + 1} Dec 2026 10:00:00 GMT</pubDate>" +
                "<enclosure url=\"${url("/audio$n.mp3")}\" type=\"audio/mpeg\"/></item>"
        }
    }

    private fun opml(body: String) = "<opml version=\"2.0\"><body>$body</body></opml>"
    private fun entry(path: String, name: String = path, address: String = url(path)) = "<outline type=\"rss\" text=\"$name\" xmlUrl=\"$address\"/>"
    private fun group(name: String, vararg entries: String) = "<outline text=\"$name\">${entries.joinToString("")}</outline>"

    /** Imports a list, and does what FeedUpdateWorker does after it. */
    private suspend fun import(body: String): OpmlResult {
        val result = bed.feeds.importFromOpml(opml(body)).getOrThrow()
        if (result.added > 0) feedDao.getAllFeedsList().filter { it.lastUpdated == 0L && !it.isUpdateStopped }.forEach { feed ->
            bed.feeds.refreshFeed(feed.id).onSuccess { bed.downloads.autoDownloadNewEpisodes(feed.id, isManualRefresh = true) }.onFailure {
                val failure = FeedHealth.afterFailure(feed, it, FailureReasons.forFeed(it), true, false, System.currentTimeMillis())
                feedDao.recordFailure(feed.id, feed.url, feed.lastUpdated, failure.problem, failure.failingSince, failure.problemCheckedAt, failure.error)
            }
        }
        return result
    }

    private fun rows(sql: String): List<List<String?>> = bed.db.openHelper.writableDatabase.query(sql).use { c ->
        buildList { while (c.moveToNext()) add(List(c.columnCount) { c.getString(it) }) }
    }

    /** Every column of everything the user has. */
    private fun library() = listOf("feeds", "categories", "feed_category_cross_ref", "episodes", "smart_playlists", "manual_playlist_episodes")
        .associateWith { rows("SELECT * FROM $it ORDER BY 1, 2") }

    private suspend fun shown(): List<Pair<String?, List<String>>> {
        val feeds = feedDao.getAllFeedsList()
        val names = categories.getAllCategories().first()
        return (names.map { it.name to it.id } + (null to null)).map { (name, id) -> name to feeds.filter { it.primaryCategoryId == id }.map { it.title } }
    }

    private suspend fun progress() = ImportStatus(bed.db.importDao(), feedDao, bed.settings).progress.first()!!
    /** DownloadManager fetches in its own time, so its requests can only be counted once it is done. */
    private suspend fun awaitDownloads() =
        rows("SELECT downloadId FROM episodes WHERE downloadId IS NOT NULL").forEach { bed.awaitSystemDownload(it[0]!!.toLong()) }

    private fun audioRequests() = bed.server.requests.count { "audio" in it }

    @Test
    fun theSameFileTwice_changesNothing() = runBlocking {
        listOf("/a", "/b", "/target").forEach { serve(it) }
        serve("/new", "Moved")
        bed.server.redirects["/old"] = 301 to url("/new")
        bed.server.redirects["/same"] = 308 to url("/target")
        val file = group("News", entry("/a"), entry("/old"), entry("/target")) + group("Science", entry("/same"), entry("/b"), entry("/missing"))
        assertEquals(6, import(file).added)
        awaitDownloads()
        val before = library()
        val downloads = audioRequests()

        assertEquals(0, import(file).added)

        assertEquals(before, library())
        assertEquals("nothing is downloaded again", downloads, audioRequests())
        progress().run {
            assertEquals("6 already in your list", counts)
            assertEquals(listOf(allKnown), notes)
        }
    }

    @Test
    fun aFlatListAndThenOneWithCategories_putsThePodcastsInThem() = runBlocking {
        listOf("/a", "/b", "/c", "/d").forEach { serve(it) }
        import(entry("/a") + entry("/b") + entry("/c"))
        val episodes = library()["episodes"]
        assertEquals(1, import(group("Science", entry("/c"), entry("/d"), entry("/a"))).added)
        assertEquals(listOf("Science" to listOf("Title of /c", "Title of /d", "Title of /a"), null to listOf("Title of /b")), shown())
        assertEquals(episodes, library()["episodes"]!!.filter { row -> row in episodes!! })
        assertTrue(progress().notes.toString(), "2 podcasts were moved into a category." in progress().notes)
        assertEquals("1 ready, 2 already in your list", progress().counts)
        // Now they have one, so another list does not move them
        import(group("Other", entry("/a"), entry("/c")))
        assertEquals("a category that no podcast goes to is not added", listOf("Science", null), shown().map { it.first })
    }

    @Test
    fun aListWithCategoriesAndThenAFlatOne_leavesThemThere() = runBlocking {
        listOf("/a", "/b").forEach { serve(it) }
        import(group("News", entry("/b"), entry("/a")))
        val before = library()
        import(group("feeds", entry("/a"), entry("/b")))
        assertEquals(before, library())
        assertEquals(listOf(allKnown), progress().notes)
    }

    @Test
    fun theSameAddressInAnotherForm_isTheSamePodcast() = runBlocking {
        serve("/a")
        import(entry("/a") + entry("x", address = "https://Example.com/feed/"))
        val before = library()
        import(entry("/a", address = url("/a").replace("http://", "HTTPS://") + "/") + entry("x", address = "http://EXAMPLE.com/feed"))
        assertEquals(before, library())
    }

    /** The app does not know yet that the address in the file leads to a podcast in the list. */
    @Test
    fun anAddressThatRedirects_isThePodcastItLeadsTo() = runBlocking {
        serve("/new", "Show"); serve("/loose", "Loose"); serve("/fresh", "Fresh")
        listOf("/new", "/loose").forEach { bed.server.redirects["/old$it"] = 301 to url(it) }
        val mine = categories.createCategory(CategoryEntity(name = "Mine"))
        import(entry("/new") + entry("/loose"))
        val (show, loose) = feedDao.getAllFeedsList()
        bed.feeds.moveFeedToCategory(show.id, mine)
        bed.db.openHelper.writableDatabase.execSQL("UPDATE feeds SET autoUpdate = 0, playbackSpeed = 1.5 WHERE id = ${show.id}")
        val before = library()

        import(group("Other", entry("/old/new"), entry("/fresh"), entry("/old/loose")))

        val after = library()
        assertEquals("nothing about it changes", before["feeds"]!!.single { it[0] == "${show.id}" }, after["feeds"]!!.single { it[0] == "${show.id}" })
        assertEquals(listOf(mine), feedDao.getCategoriesForFeed(show.id).map { it.categoryId })
        assertEquals(before["episodes"], after["episodes"]!!.filter { it[1] in listOf("${show.id}", "${loose.id}") })
        assertEquals(listOf("Mine" to listOf("Show"), "Other" to listOf("Fresh", "Loose"), null to emptyList()), shown())
        assertEquals("1 ready, 2 already in your list", progress().counts)
        assertTrue("1 podcast was moved into a category." in progress().notes)
        assertTrue("only the new one is downloaded", rows("SELECT feedId FROM episodes WHERE downloadState != 'NOT_DOWNLOADED'").groupBy { it[0] }.all { it.value.size == 1 })

        // From now on the app knows the old address, also without a connection
        val known = library()
        bed.server.redirects.clear()
        assertEquals(0, import(entry("/old/new") + entry("/old/loose")).added)
        assertEquals(known, library())
    }

    @Test
    fun differentPodcastsWithTheSameName_areBothThere() = runBlocking {
        serve("/public", "The Show", "1", "2"); serve("/private/key", "The Show", "1", "2", "extra")
        import(entry("/public", "The Show"))
        assertEquals(1, import(entry("/private/key", "The Show")).added)
        assertEquals(listOf(2, 3), feedDao.getAllFeedsList().map { bed.episodes.getEpisodeIds(it.id).size })
        assertEquals("1 ready", progress().counts)
    }

    @Test
    fun playedDownloadedAndProtectedEpisodes_andAStoppedPodcast_stayAsTheyAre() = runBlocking {
        serve("/new", "Show", "1", "2", "3"); serve("/fresh")
        bed.server.redirects["/old"] = 301 to url("/new")
        bed.settings.edit { it[AppSettings.GLOBAL_MAX_KEEP] = 1 }
        import(group("News", entry("/old")))
        val feed = feedDao.getAllFeedsList().single()
        val ids = bed.episodes.getEpisodesForFeedList(feed.id).sortedBy { it.guid }.map { it.id }
        bed.downloads.enqueueDownload(ids[1], mobileAllowed = true)
        awaitDownloads()
        bed.downloads.recordFinishedDownloads()
        bed.db.openHelper.writableDatabase.run {
            execSQL("UPDATE episodes SET playState = 'PLAYED', playCount = 2, isStarred = 1 WHERE id = ${ids[0]}")
            execSQL("UPDATE episodes SET playState = 'IN_PROGRESS', playPosition = 4000, isProtected = 1 WHERE id = ${ids[1]}")
            execSQL("UPDATE feeds SET autoUpdate = 0, playbackSpeed = 1.5, maxEpisodesToKeep = 9, sortOrder = 40 WHERE id = ${feed.id}")
        }
        assertEquals(DownloadStateEnum.DOWNLOADED, bed.episode(ids[1]).downloadState)
        val before = library()
        val downloads = audioRequests()

        for (address in listOf("/old", "/new")) import(group("Other", entry(address)))
        assertEquals(before, library())
        assertEquals(downloads, audioRequests())

        // Also when the same file has a podcast that is new
        import(entry("/new") + entry("/fresh"))
        assertEquals(before["episodes"], library()["episodes"]!!.filter { it[1] == "${feed.id}" })
        assertEquals(before["feeds"], library()["feeds"]!!.filter { it[0] == "${feed.id}" })
        assertTrue(File(bed.episode(ids[1]).localFilePath!!).exists())
        assertTrue(bed.folder(feed.id).deleteRecursively())
        feedDao.getAllFeedsList().forEach { bed.folder(it.id).deleteRecursively() }
    }

    @Test
    fun categoryNames_ignoreCapitals() = runBlocking {
        categories.createCategory(CategoryEntity(name = "News"))
        bed.feeds.importFromOpml(opml(group("NEWS", entry("/a")) + group("Art", entry("/b")) + group("art", entry("/c")))).getOrThrow()
        assertEquals(listOf("News" to listOf("/a"), "Art" to listOf("/b", "/c"), null to emptyList()), shown())
        categories.createCategory(CategoryEntity(name = "ART"))
        assertEquals(3, shown().size)
    }

    @Test
    fun aSecondImportDuringTheFirst_isRefused() = runBlocking {
        listOf("/a", "/b").forEach { serve(it) }
        val status = ImportStatus(bed.db.importDao(), feedDao, bed.settings)
        val importer = OpmlImporter(ImportOpmlUseCase(bed.feeds), WorkManager.getInstance(bed.context), status, bed.context)
        val files = listOf("/a", "/b").map { path -> File(bed.context.cacheDir, "twice${path.drop(1)}.opml").apply { writeText(opml(entry(path))) } }
        importer.import(Uri.fromFile(files[0])).getOrThrow()

        val refusal = importer.import(Uri.fromFile(files[1])).exceptionOrNull()?.message
        assertEquals("Another import is still running. Try again when it is finished.", refusal)
        assertEquals(listOf("/a"), feedDao.getAllFeedsList().map { it.title })
        assertEquals("1 still loading", progress().counts)

        bed.feeds.refreshFeed(feedDao.getAllFeedsList().single().id).getOrThrow()
        importer.import(Uri.fromFile(files[1])).getOrThrow()
        assertEquals(2, feedDao.getAllFeedsList().size)
        // A podcast whose updates the user stopped before it loaded never loads, and holds up nothing
        bed.db.openHelper.writableDatabase.execSQL("UPDATE feeds SET autoUpdate = 0 WHERE lastUpdated = 0")
        assertEquals(allKnown, importer.import(Uri.fromFile(files[0])).getOrThrow())
        files.forEach { it.delete() }
    }

    /** The user found a dead podcast again. The old file still has the address that does not work. */
    @Test
    fun anOldFileAfterAReplacement_doesNotBringTheDeadPodcastBack() = runBlocking {
        listOf("/other", "/found", "/known").forEach { serve(it) }
        val file = entry("/other") + entry("/missing") + entry("/missing2")
        import(file)
        suspend fun idOf(path: String) = feedDao.getFeedByUrl(url(path))!!.id
        val replaced = idOf("/missing")
        assertEquals(replaced, bed.feeds.replaceAddress(replaced, url("/found")).getOrThrow())
        // The other one turns out to be in the list already, so the two become one
        import(entry("/known"))
        val merged = bed.feeds.replaceAddress(idOf("/missing2"), url("/known")).getOrThrow()
        val before = library()

        assertEquals(0, import(file).added)
        assertEquals(before, library())
        assertEquals("3 already in your list", progress().counts)
        assertEquals(replaced, feedDao.getFeedByFormerKey(com.wittrplayer.app.data.network.FeedUrl.key(url("/missing")))!!.id)
        assertEquals(merged, feedDao.getFeedByFormerKey(com.wittrplayer.app.data.network.FeedUrl.key(url("/missing2")))!!.id)
    }

    @Test
    fun anAddressChangedByHand_isRememberedOnlyWhenItDidNotWork() = runBlocking {
        listOf("/a", "/b", "/found").forEach { serve(it) }
        import(entry("/a") + entry("/missing"))
        suspend fun change(from: String, to: String) =
            bed.feeds.updateFeedProperties(feedDao.getFeedByUrl(url(from))!!.copy(url = url(to))).getOrThrow()
        change("/a", "/b")
        change("/missing", "/found")
        assertEquals("the first podcast works, so it can be added again", 1, import(entry("/a") + entry("/missing")).added)
    }
}
