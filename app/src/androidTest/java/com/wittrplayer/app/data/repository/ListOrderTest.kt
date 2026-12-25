package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.BlockEpisodeOrder
import com.wittrplayer.app.data.local.entity.BlockSource
import com.wittrplayer.app.data.local.entity.CategoryEntity
import com.wittrplayer.app.data.local.entity.FeedCategoryCrossRef
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.SmartPlaylistBlock
import com.wittrplayer.app.data.local.entity.SmartPlaylistEntity
import org.junit.Assert.assertTrue
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.gson.Gson
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/** Podcast lists of several apps, and the user's own order of categories and podcasts. */
@RunWith(AndroidJUnit4::class)
class ListOrderTest {

    private val bed = DownloadTestBed().apply { feeds.fetcher.patienceMs = listOf(1_000) }
    private val feedDao = bed.db.feedDao()
    private val categories = CategoryRepositoryImpl(bed.db, bed.db.categoryDao(), feedDao, bed.db.smartPlaylistDao(), Gson())
    private val beyondPod = listOf(
        "News", "Sports", "Entertainment", "Science and Technology", "Business and Finance", "Popular", "iTunes Subscribed Feeds", "History"
    )

    @After
    fun close() = bed.close()

    private fun fixture(name: String) = javaClass.getResource("/opml/$name")!!.readText()
    private suspend fun import(name: String) = bed.feeds.importFromOpml(fixture(name)).getOrThrow()
    private suspend fun names() = categories.getAllCategories().first().map { it.name }

    /** As the list of podcasts shows them: each category with its podcasts, then the rest. */
    private suspend fun shown(): List<Pair<String?, List<String>>> {
        val feeds = feedDao.getAllFeedsList()
        return categories.getAllCategories().first().map { c -> c.name to feeds.filter { it.primaryCategoryId == c.id }.map { it.title } } +
            (null to feeds.filter { it.primaryCategoryId == null }.map { it.title })
    }

    private fun opml(body: String) = "<opml version=\"2.0\"><body>$body</body></opml>"
    private fun entry(name: String, address: String = "https://example.com/$name") = "<outline type=\"rss\" text=\"$name\" xmlUrl=\"$address\"/>"
    private fun group(name: String, vararg entries: String) = "<outline text=\"$name\">${entries.joinToString("")}</outline>"

    /** Creating and importing treat the same name as one category. Renaming must not make two: the user is asked to merge. */
    @Test
    fun renamingToTheNameOfAnotherCategory_changesNothing_andAMergeMovesThePodcasts() = runBlocking {
        val news = categories.createCategory(CategoryEntity(name = "News"))
        val sport = categories.createCategory(CategoryEntity(name = "Sport"))
        val later = categories.createCategory(CategoryEntity(name = "Later"))
        suspend fun podcast(name: String, primary: Long?, secondary: Long? = null): Long {
            val id = feedDao.upsertFeed(FeedEntity(url = "https://example.com/$name", title = name, primaryCategoryId = primary, secondaryCategoryId = secondary))
            listOfNotNull(primary?.let { it to true }, secondary?.let { it to false })
                .forEach { (category, isPrimary) -> feedDao.insertFeedCategoryRef(FeedCategoryCrossRef(id, category, isPrimary)) }
            return id
        }
        val a = podcast("A", news)
        val b = podcast("B", sport)
        val c = podcast("C", sport, news)     // in both
        val d = podcast("D", later, sport)
        val playlist = bed.db.smartPlaylistDao().upsertPlaylist(SmartPlaylistEntity(
            name = "Sport first", rulesJson = Gson().toJson(listOf(SmartPlaylistBlock(3, BlockSource.CATEGORY, sport, BlockEpisodeOrder.NEWEST)))
        ))

        val refused = runCatching { categories.renameCategory(sport, " news ") }.exceptionOrNull()
        assertEquals(news, (refused as CategoryExistsException).existing.id)
        assertEquals(listOf("News", "Sport", "Later"), names())
        categories.renameCategory(sport, "sport")   // its own name in other capitals is no clash
        assertEquals(listOf("News", "sport", "Later"), names())

        categories.mergeCategories(from = sport, into = news)
        assertEquals("the place and the name of the one that stays", listOf("News", "Later"), names())
        suspend fun places(id: Long) = feedDao.getFeedById(id)!!.run { primaryCategoryId to secondaryCategoryId }
        assertEquals(listOf(news to null, news to null, news to null, later to news), listOf(a, b, c, d).map { places(it) })
        assertEquals(
            listOf(listOf(news to true), listOf(news to true), listOf(news to true), listOf(later to true, news to false)),
            listOf(a, b, c, d).map { id -> feedDao.getCategoriesForFeed(id).map { it.categoryId to it.isPrimary }.sortedBy { !it.second } }
        )
        assertEquals("no podcast is removed", 4, feedDao.getAllFeedsList().size)
        assertTrue("the playlist follows", "\"sourceId\":$news" in bed.db.smartPlaylistDao().getAllPlaylistsList().single { it.name == "Sport first" }.rulesJson)
        assertTrue(playlist >= 0)
    }

    @Test
    fun theOrderOfBeyondPod_isKept() = runBlocking {
        import("beyondpod.opml")
        assertEquals(beyondPod, names())
        assertEquals(listOf("Z 3", "A 3"), shown().single { it.first == "Science and Technology" }.second)
        assertEquals("nothing is without a category", emptyList<String>(), shown().last().second)
    }

    @Test
    fun flatListsOfOtherApps_haveNoCategories() = runBlocking {
        assertEquals(OpmlResult(3, 3), import("antennapod.opml"))
        assertEquals(listOf(null to listOf("Zebra Talk", "Apples & Pears", "Middle Ground")), shown())
        assertEquals("Zebra Talk is known by its address", OpmlResult(2, 1), import("pocketcasts.opml"))
        assertEquals(emptyList<String>(), names())
    }

    @Test
    fun anAwkwardFile_accountsForEveryEntry() = runBlocking {
        assertEquals(OpmlResult(10, 8), import("awkward.opml"))
        assertEquals(
            listOf(
                "Technology" to listOf("In Both", "Only a Title"), "Phones" to listOf("Pocket Computers"),
                "Science and Nature" to listOf("example.com", "Small Letters", "Bare Ampersand", "Dead Server"), "Empty Group" to emptyList(),
                null to listOf("Loose")
            ), shown()
        )
        val both = feedDao.getAllFeedsList().single { it.title == "In Both" }
        val ids = categories.getAllCategories().first().associate { it.name to it.id }
        assertEquals(ids["Technology"] to ids["Science and Nature"], both.primaryCategoryId to both.secondaryCategoryId)
        assertEquals(mapOf(ids["Technology"]!! to true, ids["Science and Nature"]!! to false), feedDao.getCategoriesForFeed(both.id).associate { it.categoryId to it.isPrimary })

        val progress = ImportStatus(bed.db.importDao(), feedDao, bed.settings).progress.first()!!
        assertEquals("8 still loading, 1 duplicate, 1 without a web address in the file", progress.counts)
        assertTrue("The file has no web address for “No Address”." in progress.notes)
    }

    @Test
    fun aPodcastWithoutAName_getsTheOneOfItsFeed() = runBlocking {
        bed.server.pages["/feed"] = "<rss version=\"2.0\"><channel><title>Its own name</title></channel></rss>"
        bed.feeds.importFromOpml(opml("<outline type=\"rss\" xmlUrl=\"${bed.server.url("/feed")}\"/>")).getOrThrow()
        val id = feedDao.getAllFeedsList().single().id
        bed.feeds.refreshFeed(id).getOrThrow()
        assertEquals("Its own name", feedDao.getFeedById(id)!!.title)
    }

    @Test
    fun slowAndFailedFeeds_doNotChangeTheOrder() = runBlocking {
        fun page(title: String) = "<rss version=\"2.0\"><channel><title>$title</title><item><title>Test episode</title><guid>1</guid>" +
            "<enclosure url=\"${bed.server.url("/1.mp3")}\" type=\"audio/mpeg\"/></item></channel></rss>"
        // The names in the feeds sort the other way round
        bed.server.pages["/c"] = page("A"); bed.server.pages["/b"] = page("B"); bed.server.pages["/a"] = page("C")
        bed.feeds.importFromOpml(opml(
            group("Z", entry("c", bed.server.url("/c")), entry("gone", bed.server.url("/missing")), entry("b", bed.server.url("/b"))) +
                group("A", entry("a", bed.server.url("/a")))
        )).getOrThrow()
        feedDao.getAllFeedsList().reversed().forEach { bed.feeds.refreshFeed(it.id) }
        assertEquals(listOf("Z" to listOf("A", "gone", "B"), "A" to listOf("C"), null to emptyList()), shown())
    }

    @Test
    fun podcastsThatTurnOutToBeOne_areWhereTheFirstOneWas_whicheverLoadsFirst() = runBlocking {
        for (isReversed in listOf(false, true)) {
            feedDao.getAllFeedsList().forEach { feedDao.deleteFeed(it) }
            bed.server.pages["/new"] = "<rss version=\"2.0\"><channel><title>One</title></channel></rss>"
            bed.server.redirects["/old"] = 301 to bed.server.url("/new")
            bed.feeds.importFromOpml(opml(
                group("First", entry("old", bed.server.url("/old")), entry("x")) + group("Second", entry("y"), entry("new", bed.server.url("/new")))
            )).getOrThrow()
            feedDao.getAllFeedsList().filter { it.title in listOf("old", "new") }.let { if (isReversed) it.reversed() else it }.forEach { bed.feeds.refreshFeed(it.id) }
            assertEquals("reversed: $isReversed", listOf("First" to listOf("One", "x"), "Second" to listOf("y"), null to emptyList()), shown())
        }
    }

    @Test
    fun importingAgain_keepsWhatIsThere_andAddsTheRestAfterIt() = runBlocking {
        val mine = categories.createCategory(CategoryEntity(name = "Mine"))
        val sports = categories.createCategory(CategoryEntity(name = "Sports"))
        val known = feedDao.upsertFeed(FeedEntity(url = "https://example.com/known", title = "Known"))
        bed.feeds.moveFeedToCategory(known, mine)
        val starter = feedDao.upsertFeed(FeedEntity(url = "https://example.com/starter", title = "Starter"))   // no category yet
        val first = feedDao.upsertFeed(FeedEntity(url = "https://example.com/first", title = "First"))
        bed.feeds.moveFeedToCategory(first, sports)

        bed.feeds.importFromOpml(opml(
            group("Zoo", entry("z"), entry("starter")) + group("Sports", entry("known"), entry("s"), entry("first"), entry("r")) + group("Art", entry("a")) + entry("loose")
        )).getOrThrow()

        assertEquals(
            listOf(
                "Mine" to listOf("Known"), "Sports" to listOf("First", "s", "r"), "Zoo" to listOf("z", "Starter"), "Art" to listOf("a"), null to listOf("loose")
            ), shown()
        )
        assertEquals(starter, feedDao.getFeedByUrl("https://example.com/starter")!!.id)
    }

    @Test
    fun newCategories_goToTheEnd_andTheSameNameIsTheSameCategory() = runBlocking {
        import("beyondpod.opml")
        val id = categories.createCategory(CategoryEntity(name = " Art\t and  Design "))
        assertEquals(beyondPod + "Art and Design", names())
        assertEquals(id, categories.createCategory(CategoryEntity(name = "Art and Design")))
        categories.renameCategory(id, "Aardvarks")
        assertEquals("a new name does not move it", beyondPod + "Aardvarks", names())
    }

    @Test
    fun movesByHand_surviveARestart_andSortingIsDoneOnce() = runBlocking {
        val name = "list-order-test.db"
        fun open() = Room.databaseBuilder(bed.context, WittrPlayerDatabase::class.java, name).build()
        bed.context.deleteDatabase(name)
        try {
            open().run {
                val repository = CategoryRepositoryImpl(this, categoryDao(), feedDao(), smartPlaylistDao(), Gson())
                val ids = listOf("b", "É", "a", "z").map { repository.createCategory(CategoryEntity(name = it)) }
                listOf("y", "X").forEach { feedDao().upsertFeed(FeedEntity(url = "https://example.com/$it", title = it)) }
                repository.reorder(listOf(ids[3], ids[1], ids[0], ids[2]))
                close()
            }
            open().run {
                val repository = CategoryRepositoryImpl(this, categoryDao(), feedDao(), smartPlaylistDao(), Gson())
                suspend fun names() = categoryDao().getAllCategoriesList().map { it.name }
                assertEquals(listOf("z", "É", "b", "a"), names())
                repository.sortByName()
                assertEquals(listOf("a", "b", "É", "z"), names())
                repository.createCategory(CategoryEntity(name = "aa"))
                assertEquals(listOf("a", "b", "É", "z", "aa"), names())
                assertEquals(listOf("y", "X"), feedDao().getAllFeedsList().map { it.title })
                repository.sortPodcastsByName()
                assertEquals(listOf("X", "y"), feedDao().getAllFeedsList().map { it.title })
                close()
            }
        } finally {
            bed.context.deleteDatabase(name)
        }
    }

    @Test
    fun deletingACategory_keepsItsPodcasts() = runBlocking {
        import("beyondpod.opml")
        val before = feedDao.getAllFeedsList().size
        categories.deleteCategory(categories.getAllCategories().first().single { it.name == "Sports" }.id)
        assertEquals(before, feedDao.getAllFeedsList().size)
        assertEquals(beyondPod - "Sports", names())
        assertEquals(listOf("Z 1", "A 1"), shown().last().second)
    }

    @Test
    fun anExport_bringsBackTheSamePodcastsCategoriesAndOrder() = runBlocking {
        import("awkward.opml")
        val ids = categories.getAllCategories().first().associate { it.name to it.id }
        categories.reorder(listOf("Empty Group", "Science and Nature", "Phones", "Technology").map(ids::getValue))   // "In Both" now comes first as a secondary
        bed.addFeed(FeedEntity(url = "content://folder", title = "Folder", isVirtualFeed = true))
        // A podcast whose main category is gone keeps the other one
        val title = feedDao.getAllFeedsList().single { it.title == "Loose" }
        bed.feeds.moveFeedToCategory(title.id, ids["Phones"], isPrimary = false)

        suspend fun state() = shown().map { (name, feeds) -> name to feeds.filterNot { it == "Folder" } } to feedDao.getAllFeedsList().filterNot { it.isVirtualFeed }.associate { feed ->
            val byId = categories.getAllCategories().first().associate { it.id to it.name }
            feed.url to listOf(feed.title, byId[feed.primaryCategoryId], byId[feed.secondaryCategoryId])
        }
        val before = state()
        val exported = bed.feeds.exportToOpml().getOrThrow()
        assertFalse("a folder on this phone means nothing elsewhere", "content://" in exported)

        feedDao.getAllFeedsList().forEach { feedDao.deleteFeed(it) }
        categories.getAllCategories().first().forEach { categories.deleteCategory(it.id) }
        bed.feeds.importFromOpml(exported).getOrThrow()
        assertEquals(before, state())
        assertNotNull(before.second.values.single { it[0] == "In Both" }[2])
    }
}
