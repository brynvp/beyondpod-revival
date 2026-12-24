package com.wittrplayer.app.data.repository

import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wittrplayer.app.data.local.entity.EpisodeSortOrder
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.PlayState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Folders with audio in subfolders. The files exist only as a list of paths below "Books". */
@RunWith(AndroidJUnit4::class)
class BookFoldersTest {

    private val bed = DownloadTestBed()
    private val feedDao = bed.db.feedDao()
    private val folders = bed.folderFeeds
    private val files = sortedSetOf<String>()
    private var isGone = false

    private fun tree(path: String) = "content://docs/tree/${Uri.encode("primary:$path")}"

    init {
        bed.folderList = { uri ->
            if (isGone) throw FolderUnavailableException(FolderUnavailableException.NO_ACCESS)
            val path = Uri.decode(FolderReader.documentKey(uri).substringAfter('/')).removePrefix("primary:")
            files.filter { it.startsWith("$path/") }.map { it.removePrefix("$path/") }.groupBy { it.substringBefore('/') }.map { (name, below) ->
                val type = if (below.any { '/' in it }) DocumentsContract.Document.MIME_TYPE_DIR else if (name.endsWith(".jpg")) "image/jpeg" else "audio/mpeg"
                FolderFile("${FolderReader.treeOf(uri)}/document/${Uri.encode("primary:$path/$name")}", name, type, 1L, 1_000L)
            }
        }
    }

    @After
    fun close() = bed.close()

    private suspend fun look(path: String) = folders.look(tree(path), path.substringAfterLast('/'))
    private suspend fun add(path: String, choice: FolderChoice? = null) = folders.add(look(path), choice)

    /** Every entry with its files in the order shown. */
    private suspend fun shown(): Map<String, List<String?>> = feedDao.getFolderFeeds().associate { feed ->
        feed.title to FeedSort.sort(bed.episodeRepository.getSummariesForFeed(feed.id).first(), FeedSort.of(feed)).map { it.filePath }
    }

    private suspend fun episode(name: String) = feedDao.getFolderFeeds().flatMap { bed.episodes.getEpisodesForFeedList(it.id) }.single { it.guid.endsWith(Uri.encode(name)) }

    private fun fill() { files += listOf("Books/Guide/2.mp3", "Books/Guide/10.mp3", "Books/Guide/cover.jpg", "Books/Dune/CD1/1.mp3", "Books/Dune/CD2/1.mp3", "Books/loose.mp3") }

    private val separate = mapOf("Books" to listOf("loose.mp3"), "Dune" to listOf("CD1/1.mp3", "CD2/1.mp3"), "Guide" to listOf("2.mp3", "10.mp3"))

    @Test
    fun separateBooks_oneEntryForEachFolder() = runBlocking {
        fill()
        val plan = look("Books")
        assertEquals(listOf(true, 5, 4), listOf(plan.needsChoice, plan.files.size, plan.folderCount))
        assertEquals("nothing is stored before the answer", emptyMap<String, List<String?>>(), shown())
        val added = folders.add(plan, FolderChoice.SEPARATE_BOOKS)
        assertEquals(listOf(3, 5), listOf(added.books, added.files))
        assertEquals(separate, shown())
    }

    @Test
    fun everythingAsOne_goesByFolderAndThenByFile() = runBlocking {
        fill()
        add("Books", FolderChoice.EVERYTHING_AS_ONE)
        val all = listOf("loose.mp3", "Dune/CD1/1.mp3", "Dune/CD2/1.mp3", "Guide/2.mp3", "Guide/10.mp3")
        assertEquals(mapOf("Books" to all), shown())

        files += "Books/Emma/1.mp3"
        val id = feedDao.getFolderFeeds().single().id
        assertEquals(FolderScan(added = 1), bed.feeds.scanFolderFeed(id).getOrThrow())
        assertEquals(mapOf("Books" to all.take(3) + "Emma/1.mp3" + all.drop(3)), shown())
        assertEquals("the same choice again", false, look("Books").needsChoice)
        assertEquals(0, add("Books").files)
    }

    @Test
    fun aSingleBook_needsNoQuestion() = runBlocking {
        fill()
        assertEquals(listOf(false, false), listOf(look("Books/Guide").needsChoice, look("Books/Dune").needsChoice))
        add("Books/Dune")
        assertEquals(mapOf("Dune" to separate["Dune"]), shown())
    }

    @Test
    fun aFolderWithoutAudio_addsNothing() = runBlocking {
        files += "Books/Guide/cover.jpg"
        val plan = look("Books")
        assertEquals(0, plan.files.size)
        assertEquals(0, folders.add(plan).feedIds.size)
        assertEquals(0, feedDao.getFolderFeeds().size)
    }

    @Test
    fun addingAgainAndOverlapping_addsOnlyWhatIsNew_andKeepsPositions() = runBlocking {
        fill()
        add("Books/Guide")
        val heard = episode("/2.mp3")
        bed.episodes.updatePlayPositionAndFraction(heard.id, 500L, 0.25f)
        val done = episode("/10.mp3")
        bed.episodes.updatePlayState(done.id, PlayState.PLAYED)

        assertEquals(listOf(2, 3), add("Books", FolderChoice.SEPARATE_BOOKS).run { listOf(books, this.files) })
        assertEquals(separate, shown())
        repeat(2) { assertEquals(0, add("Books").files) }
        assertEquals(0, add("Books/Guide").files)
        assertEquals(0, add("Books/Dune/CD1").files)
        assertEquals(separate, shown())
        assertEquals(500L, bed.episode(heard.id).playPosition)
        assertEquals(PlayState.PLAYED, bed.episode(done.id).playState)
    }

    @Test
    fun theFolderAbove_asOne_leavesTheBookThatIsThereAlone() = runBlocking {
        fill()
        add("Books/Guide")
        add("Books", FolderChoice.EVERYTHING_AS_ONE)
        val expected = mapOf("Guide" to separate["Guide"], "Books" to listOf("loose.mp3", "Dune/CD1/1.mp3", "Dune/CD2/1.mp3"))
        assertEquals(expected, shown())
        feedDao.getFolderFeeds().forEach { assertEquals(FolderScan(), bed.feeds.scanFolderFeed(it.id).getOrThrow()) }
        assertEquals(expected, shown())
    }

    @Test
    fun newSubfolders_areFound_butRemovedBooksStayAway() = runBlocking {
        fill()
        add("Books", FolderChoice.SEPARATE_BOOKS)
        files += listOf("Books/Emma/1.mp3", "Books/Guide/11.mp3")
        val roots = feedDao.getFolderFeeds().mapNotNull { it.folderRoot }
        assertEquals(1, folders.addNewBooks(roots))
        assertEquals(0, folders.addNewBooks(roots))
        assertEquals(separate + ("Emma" to listOf("1.mp3")), shown())
        feedDao.getFolderFeeds().forEach { bed.feeds.scanFolderFeed(it.id).getOrThrow() }
        assertEquals(listOf("2.mp3", "10.mp3", "11.mp3"), shown()["Guide"])

        bed.feeds.deleteFeed(feedDao.getFolderFeeds().single { it.title == "Dune" }.id, deleteDownloads = true)
        assertEquals(0, folders.addNewBooks(roots))
        assertEquals(setOf("Books", "Emma", "Guide"), shown().keys)
        add("Books")   // the user asks for it again
        assertEquals(setOf("Books", "Emma", "Guide", "Dune"), shown().keys)

        feedDao.getFolderFeeds().forEach { bed.feeds.deleteFeed(it.id, deleteDownloads = true) }
        assertEquals("nothing of a folder without books is remembered", 0, feedDao.getRemovedBooks().size)
    }

    @Test
    fun aSingleBook_doesNotAddBooksLater() = runBlocking {
        files += "Books/1.mp3"
        add("Books")
        files += "Books/Dune/1.mp3"
        assertEquals(0, folders.addNewBooks(feedDao.getFolderFeeds().mapNotNull { it.folderRoot }))
        assertEquals(FolderScan(), bed.feeds.scanFolderFeed(feedDao.getFolderFeeds().single().id).getOrThrow())
        assertEquals("adding it again asks", true, look("Books").needsChoice)
    }

    @Test
    fun theEmptyEntryOfEarlierVersions_makesWayForTheBooks() = runBlocking {
        fill()
        files -= "Books/loose.mp3"
        feedDao.upsertFeed(FeedEntity(url = tree("Books"), title = "Books", isVirtualFeed = true, virtualFeedFolderPath = tree("Books")))
        add("Books", FolderChoice.SEPARATE_BOOKS)
        assertEquals(separate - "Books", shown())
    }

    @Test
    fun lostAccess_isSaid_andKeepsPositions_untilTheFolderIsAddedAgain() = runBlocking {
        fill()
        add("Books/Guide")
        val feed = feedDao.getFolderFeeds().single()
        val heard = episode("/2.mp3")
        bed.episodes.updatePlayPosition(heard.id, 500L)
        val before = bed.episodes.getEpisodesForFeedList(feed.id)

        isGone = true
        assertTrue(bed.feeds.scanFolderFeed(feed.id).isFailure)
        assertEquals(FolderUnavailableException.NO_ACCESS, FeedHealth.describe(feedDao.getFeedById(feed.id)!!))
        assertEquals("Folder not available", FeedHealth.label(feedDao.getFeedById(feed.id)!!))
        assertEquals(before, bed.episodes.getEpisodesForFeedList(feed.id))
        assertTrue(runCatching { look("Books") }.exceptionOrNull() is FolderUnavailableException)

        // Access through the folder above works as well
        isGone = false
        add("Books", FolderChoice.SEPARATE_BOOKS)
        val again = feedDao.getFeedById(feed.id)!!
        assertEquals(null, FeedHealth.describe(again))
        assertEquals(tree("Books"), FolderReader.treeOf(again.virtualFeedFolderPath!!))
        bed.episode(heard.id).run {
            assertEquals(500L, playPosition)
            assertEquals(tree("Books"), FolderReader.treeOf(localFilePath!!))
        }
    }

    @Test
    fun cancelling_storesNothing() = runBlocking {
        fill()
        assertTrue(runCatching { folders.look(tree("Books"), "Books") { _, _ -> throw CancellationException() } }.isFailure)
        val plan = look("Books")
        val stopped = runCatching { folders.add(plan, FolderChoice.SEPARATE_BOOKS) { done, _ -> if (done == 3) throw CancellationException() } }
        assertTrue(stopped.exceptionOrNull() is CancellationException)
        assertEquals(0, feedDao.getFolderFeeds().size)
        assertEquals(0, bed.episodes.getFolderFiles().size)
    }

    @Test
    fun sorting_leavesMyEpisodesAlone_andLastsForThatFolderOnly() = runBlocking {
        fill()
        PlaylistRepositoryImpl(bed.db.smartPlaylistDao(), bed.episodes, feedDao).seedDefaultPlaylistsIfNeeded()
        add("Books", FolderChoice.SEPARATE_BOOKS)
        val guide = feedDao.getFolderFeeds().single { it.title == "Guide" }
        bed.episodeRepository.addToMyEpisodes(episode("/10.mp3").id)
        bed.episodeRepository.addToMyEpisodes(episode("/2.mp3").id)
        val mine = bed.episodes.getMyEpisodesSummaries().first()
        bed.feeds.setEpisodeSortOrder(guide.id, EpisodeSortOrder.TITLE_ASC)
        assertEquals(EpisodeSortOrder.TITLE_ASC, FeedSort.of(feedDao.getFeedById(guide.id)))
        assertEquals(1, feedDao.getFolderFeeds().count { it.episodeSortOrder != null })
        assertEquals(mine, bed.episodes.getMyEpisodesSummaries().first())
    }
}
