package com.wittrplayer.app.data.repository

import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wittrplayer.app.data.local.entity.CategoryEntity
import com.wittrplayer.app.data.local.entity.EpisodeSortOrder
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.local.entity.RemovedBookEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** "Add as a folder": one entry that holds the books in its subfolders. The files exist only as a list of paths below "Books". */
@RunWith(AndroidJUnit4::class)
class FolderViewTest {

    private val bed = DownloadTestBed()
    private val feedDao = bed.db.feedDao()
    private val folders = bed.folderFeeds
    private val view = BookFolder(feedDao, bed.episodes)
    private val play = PlayFeed(feedDao, bed.episodes, bed.settings)
    private val files = sortedSetOf<String>()
    private val emptyFolders = mutableSetOf<String>()
    private var isGone = false

    private fun tree(path: String) = "content://docs/tree/${Uri.encode("primary:$path")}"

    init {
        bed.folderList = { uri ->
            if (isGone) throw FolderUnavailableException(FolderUnavailableException.MISSING)
            val path = Uri.decode(FolderReader.documentKey(uri).substringAfter('/')).removePrefix("primary:")
            (files + emptyFolders.map { "$it/" }).filter { it.startsWith("$path/") }.map { it.removePrefix("$path/") }.filter { it.isNotEmpty() }
                .groupBy { it.substringBefore('/') }.map { (name, below) ->
                    val type = if (below.any { '/' in it }) DocumentsContract.Document.MIME_TYPE_DIR else "audio/mpeg"
                    FolderFile("${FolderReader.treeOf(uri)}/document/${Uri.encode("primary:$path/$name")}", name, type, 1L, 1_000L + (name.substringBefore('.').toLongOrNull() ?: 0L))   // later parts are newer
                }
        }
    }

    @After
    fun close() = bed.close()

    private suspend fun look(path: String) = folders.look(tree(path), path.substringAfterLast('/'))
    private suspend fun entry() = feedDao.getFolderFeeds().single { it.isBookFolder }
    private suspend fun book(title: String) = feedDao.getFolderFeeds().single { it.title == title }
    private suspend fun parts(feed: FeedEntity) = bed.episodes.getEpisodesForFeedList(feed.id).sortedBy { FilePathKey(it.filePath.orEmpty()) }
    private suspend fun level(path: String = "") = view.level(entry().id, path).first()!!
    private suspend fun names(path: String = "") = level(path).rows.map { it.name }
    private suspend fun scan() = bed.feeds.scanFolderFeed(entry().id).getOrThrow()
    private suspend fun inList() = feedDao.getAllFeedsList().filter { it.inFolder == null }.map { it.title }
    private fun fill(books: Int = 9) { for (n in 1..books) for (part in 1..3) files += "Books/Book $n/$part.mp3" }

    /** Everything about the episodes, and about the entries except where they are shown. */
    private suspend fun state() = feedDao.getFolderFeeds().filter { !it.isBookFolder }
        .map { it.copy(inFolder = null, pathInFolder = null, folderRoot = null, virtualFeedFolderPath = null) to bed.episodes.getEpisodesForFeedList(it.id).map { e -> e.copy(localFilePath = null, url = "") } }

    @Test
    fun nestedFolders_atAnyLevel_withDiscsAsParts() = runBlocking {
        files += listOf(
            "Books/loose.mp3", "Books/Adams/Guide/2.mp3", "Books/Adams/Guide/10.mp3", "Books/Adams/Series/Two/Deep/1.mp3", "Books/Herbert/Dune/CD1/1.mp3",
            "Books/Herbert/Dune/CD2/1.mp3", "Books/Herbert/Dune/Disc 3/1.mp3", "Books/Book 10/1.mp3", "Books/Book 2/1.mp3", "Books/Book 2/Extra/1.mp3"
        )
        val plan = look("Books")
        assertEquals(true, plan.needsChoice)
        val added = folders.add(plan, FolderChoice.AS_FOLDER)
        assertEquals(listOf(entry().id), added.feedIds)
        assertEquals(10, added.files)
        assertEquals("one entry in the list", listOf("Books"), inList())
        assertEquals(listOf("Adams", "Book 2", "Book 10", "Herbert"), names())
        assertEquals(listOf("loose.mp3"), parts(entry()).map { it.filePath })
        assertEquals(listOf("Guide", "Series"), names("Adams"))
        assertEquals(listOf("Two"), names("Adams/Series"))
        assertEquals(listOf("Deep"), names("Adams/Series/Two"))
        assertEquals(listOf("Dune"), names("Herbert"))
        assertEquals(listOf("CD1/1.mp3", "CD2/1.mp3", "Disc 3/1.mp3"), parts(book("Dune")).map { it.filePath })
        val both = level().rows.single { it.name == "Book 2" }
        assertEquals("a book that holds another", listOf("Book 2", 1, 2), listOf(both.book?.title, both.booksBelow, both.progress?.files))
        assertEquals(listOf("Extra"), names("Book 2"))
        assertNull(level().rows.single { it.name == "Adams" }.book)
        assertEquals("the same choice again", 0, folders.add(look("Books")).files)
    }

    @Test
    fun movingNineBooks_keepsEverythingAboutThem() = runBlocking {
        fill()
        val category = bed.db.categoryDao().addAtEnd(CategoryEntity(name = "Audiobooks"))
        folders.add(look("Books"), FolderChoice.SEPARATE_BOOKS)
        assertEquals(9, inList().size)
        feedDao.getFolderFeeds().forEach { feedDao.updatePrimaryCategory(it.id, category) }
        val third = book("Book 3")
        val (a, b, c) = parts(third)
        bed.episodes.updatePlayState(a.id, PlayState.PLAYED)
        bed.episodes.updatePlayState(b.id, PlayState.IN_PROGRESS)
        bed.episodes.updatePlayPositionAndFraction(b.id, 700L, 0.7f)
        bed.db.openHelper.writableDatabase.execSQL("UPDATE episodes SET isProtected = 1 WHERE id = ${c.id}")
        bed.feeds.setEpisodeSortOrder(third.id, EpisodeSortOrder.PUB_DATE_DESC)
        val before = state()

        val plan = look("Books")
        assertEquals(listOf(true, 9), listOf(plan.needsChoice, plan.booksToMove))
        val everything = feedDao.getAllFeedsList() to before
        val refused = runCatching { folders.add(plan, FolderChoice.AS_FOLDER) }.exceptionOrNull()
        assertEquals(9, (refused as BooksInListException).count)
        assertEquals("no changes nothing", everything, feedDao.getAllFeedsList() to state())

        folders.add(plan, FolderChoice.AS_FOLDER, moveBooks = true)
        assertEquals(listOf("Books"), inList())
        assertEquals(category, entry().primaryCategoryId)
        assertEquals((1..9).map { "Book $it" }, names())
        assertEquals(before, state())
        assertEquals("Book 3", level().continueWith?.book?.title)
        assertEquals("nothing is left to move", listOf(FolderChoice.AS_FOLDER, 0, false), look("Books").run { listOf(earlierChoice, booksToMove, needsChoice) })
        assertEquals(FolderScan(), scan())
        assertEquals(before, state())
    }

    @Test
    fun foldersInsideEachOther_becomeOne() = runBlocking {
        fill(2)
        files += listOf("Books/Adams/One/1.mp3", "Books/Adams/Two/1.mp3", "Books/Adams/x.mp3", "Books/Whole/A/1.mp3", "Books/Whole/B/1.mp3")
        folders.add(look("Books/Adams"), FolderChoice.AS_FOLDER)
        folders.add(look("Books/Whole"), FolderChoice.EVERYTHING_AS_ONE)
        val plan = look("Books")
        assertEquals(4, plan.booksToMove)
        folders.add(plan, FolderChoice.AS_FOLDER, moveBooks = true)
        assertEquals(listOf("Books"), inList())
        assertEquals(listOf("Adams", "Book 1", "Book 2", "Whole"), names())
        assertEquals(listOf("One", "Two"), names("Adams"))
        assertEquals("a folder that was added as one stays one book", emptyList<String>(), names("Whole"))
        assertEquals(2, parts(book("Whole")).size)
        assertEquals("a part of it needs no entry of its own", entry().id, look("Books/Adams").insideFolder)
        folders.add(look("Books/Adams"))
        assertEquals(listOf("Books"), inList())
    }

    @Test
    fun eachBook_hasItsOwnPlaceAndOrder_andStopsAtItsEnd() = runBlocking {
        fill(3)
        folders.add(look("Books"), FolderChoice.AS_FOLDER)
        assertEquals("none was begun, so there is nothing to continue", PlayChoice.OpenFolder, play.choose(entry()))
        val one = book("Book 1")
        val two = book("Book 2")
        bed.feeds.recordStarted(one.id, parts(one)[1].id)
        bed.episodes.updatePlayState(parts(one)[1].id, PlayState.IN_PROGRESS)
        feedDao.recordStarted(two.id, parts(two)[0].id, System.currentTimeMillis() + 1_000)
        bed.episodes.updatePlayState(parts(two)[0].id, PlayState.PLAYED)
        assertEquals("only the rest of the book played last", PlayChoice.Play(parts(two).drop(1).map { it.id }), play.choose(entry()))
        assertEquals("the other one goes on where it was", PlayChoice.Play(parts(one).drop(1).map { it.id }), play.choose(book("Book 1")))

        bed.feeds.setEpisodeSortOrder(one.id, EpisodeSortOrder.PUB_DATE_DESC)
        val shown = FeedSort.sort(bed.episodes.getFolderSummaries(one.id), FeedSort.of(book("Book 1")))
        assertEquals(parts(one).map { it.id }.reversed(), shown.map { it.id })
        assertEquals(PlayChoice.Play(parts(one).take(2).reversed().map { it.id }), play.choose(book("Book 1")))
        assertEquals("the order of one book only", null, book("Book 2").episodeSortOrder)
        assertNull("nothing after the last part, not even the next book", FeedPlayOrder.nextInFolder(shown.last().id, shown))

        parts(two).forEach { bed.episodes.updatePlayState(it.id, PlayState.PLAYED) }
        assertEquals("a finished book is not continued", "Book 1", level().continueWith?.book?.title)
        assertEquals(PlayChoice.NothingLeft, play.choose(book("Book 2")))
        assertEquals(1f, level().rows[1].progress?.fraction)
    }

    @Test
    fun aRescan_findsNewFilesAndFolders_andMissingOnesKeepTheirPositions() = runBlocking {
        fill(3)
        folders.add(look("Books"), FolderChoice.AS_FOLDER)
        files += listOf("Books/Book 1/4.mp3", "Books/New/Deeper/1.mp3")
        assertEquals(FolderScan(added = 2, books = 1), scan())
        assertEquals(listOf("Book 1", "Book 2", "Book 3", "New"), names())
        assertEquals("the update for separate books leaves it alone", 0, folders.addNewBooks(listOf(tree("Books"))))

        val heard = parts(book("Book 2"))[0]
        bed.episodes.updatePlayPositionAndFraction(heard.id, 500L, 0.5f)
        val before = parts(book("Book 2"))
        val away = files.filter { it.startsWith("Books/Book 2/") }
        files -= away.toSet()
        scan()
        assertEquals("Folder not available", FeedHealth.label(book("Book 2")))
        assertNull(FeedHealth.describe(entry()))
        assertEquals(before, parts(book("Book 2")))
        files += away
        assertEquals(FolderScan(), scan())
        assertNull(FeedHealth.describe(book("Book 2")))
        assertEquals(500L, bed.episode(heard.id).playPosition)

        isGone = true
        assertTrue(bed.feeds.scanFolderFeed(entry().id).isFailure)
        assertEquals(5, feedDao.getFolderFeeds().count { FeedHealth.label(it) == "Folder not available" })
        assertEquals(before, parts(book("Book 2")))
        isGone = false
        scan()
        assertEquals(0, feedDao.getFolderFeeds().count { FeedHealth.label(it) != null })
    }

    @Test
    fun aRemovedBook_staysAway_andTheEntryTakesAllItsBooksWithIt() = runBlocking {
        fill(3)
        folders.add(look("Books"), FolderChoice.AS_FOLDER)
        val onPhone = files.toList()
        bed.feeds.deleteFeed(book("Book 2").id, deleteDownloads = true)
        assertEquals(FolderScan(), scan())
        assertEquals(listOf("Book 1", "Book 3"), names())
        folders.add(look("Books"))
        assertEquals("the user asked for it again", 3, names().size)

        bed.db.openHelper.writableDatabase.execSQL("UPDATE episodes SET isProtected = 1 WHERE id = ${parts(book("Book 3"))[0].id}")
        val refused = runCatching { bed.feeds.deleteFeed(entry().id, deleteDownloads = true) }.exceptionOrNull()
        assertEquals("a protected episode in a book counts", 1, (refused as ProtectedEpisodesException).count)
        assertEquals(4, feedDao.getFolderFeeds().size)
        bed.feeds.deleteFeed(entry().id, deleteDownloads = true, includingProtected = true)
        assertEquals(0, feedDao.getFolderFeeds().size)
        assertEquals(0, bed.episodes.getFolderFiles().size)
        assertEquals(emptyList<RemovedBookEntity>(), feedDao.getRemovedBooks().map { RemovedBookEntity(it, "") })
        assertEquals(onPhone, files.toList())
    }

    @Test
    fun hundredsOfBooks_areOneEntry_andQuick() = runBlocking {
        for (author in 1..20) for (book in 1..20) for (part in 1..10) files += "Books/Author $author/Book $book/$part.mp3"
        var progress = 0
        val plan = folders.look(tree("Books"), "Books") { _, found -> progress = found }
        assertEquals(4_000, progress)
        val stopped = runCatching { folders.add(plan, FolderChoice.AS_FOLDER) { done, _ -> if (done == 5) throw CancellationException() } }
        assertTrue(stopped.exceptionOrNull() is CancellationException)
        assertEquals("cancelling stores nothing", 0, feedDao.getFolderFeeds().size)

        assertEquals(listOf(400, 4_000), folders.add(plan, FolderChoice.AS_FOLDER).run { listOf(books, this.files) })
        assertEquals(listOf("Books"), inList())
        assertEquals((1..20).map { "Author $it" }, names())
        val started = System.nanoTime()
        assertEquals((1..20).map { "Book $it" }, names("Author 7"))
        val ms = (System.nanoTime() - started) / 1_000_000
        assertTrue("a level took $ms ms", ms < 1_000)
        assertEquals(FolderScan(), scan())
        assertNotNull(level("Author 7").total)
        bed.feeds.deleteFeed(entry().id, deleteDownloads = true)
        assertEquals(0, bed.episodes.getFolderFiles().size)
    }
}
