package com.wittrplayer.app.ui.components

import android.net.Uri
import androidx.work.WorkManager
import com.google.gson.Gson
import com.wittrplayer.app.data.repository.DownloadTestBed
import com.wittrplayer.app.data.repository.FolderChoice
import com.wittrplayer.app.data.repository.FolderFile
import com.wittrplayer.app.data.repository.PodcastSearchRepository
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.domain.usecase.feed.DeleteFeedUseCase
import com.wittrplayer.app.domain.usecase.feed.StopFeedUpdatesUseCase
import com.wittrplayer.app.service.FeedUpdateScheduler
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Removing several entries with one confirmation, with the real repositories and real files of the user. */
class RemoveSeveralTest {

    private val bed = DownloadTestBed()
    private val feedDao = bed.db.feedDao()
    private val own = File(bed.context.cacheDir, "own-books").apply { deleteRecursively() }
    private val viewModel = FeedFixViewModel(
        bed.feeds, PodcastSearchRepository(OkHttpClient(), Gson()), DeleteFeedUseCase(bed.feeds), StopFeedUpdatesUseCase(bed.feeds, bed.downloads),
        FeedUpdateScheduler(WorkManager.getInstance(bed.context), bed.settings)
    )

    init {
        for (name in listOf("A/1.mp3", "A/2.mp3", "B/1.mp3")) File(own, name).apply { parentFile!!.mkdirs() }.writeText("audio of the user, $name")
        bed.folderList = { uri ->
            File(Uri.parse(uri).path!!).listFiles().orEmpty().map {
                FolderFile(Uri.fromFile(it).toString(), it.name, if (it.isDirectory) android.provider.DocumentsContract.Document.MIME_TYPE_DIR else "audio/mpeg", it.length(), 1L)
            }
        }
    }

    @After
    fun close() {
        own.deleteRecursively()
        bed.close()
    }

    private fun ownFiles() = own.walk().filter { it.isFile }.associate { it.path to it.readText() }

    /** Two podcasts, the second with a protected episode, and a folder with two books. */
    private suspend fun fill(isBookProtected: Boolean): List<FeedEntity> {
        val plain = bed.addFeed(FeedEntity(url = "https://example.com/a", title = "Plain"))
        val kept = bed.addFeed(FeedEntity(url = "https://example.com/b", title = "Kept"))
        bed.addEpisode(plain, 1)
        bed.episodes.updateIsProtected(bed.addEpisode(kept, 2), true)
        val folder = bed.folderFeeds.add(bed.folderFeeds.look(Uri.fromFile(own).toString(), "Audiobooks"), FolderChoice.AS_FOLDER).feedIds.single()
        val book = feedDao.getBooksIn(folder).first()
        if (isBookProtected) bed.episodes.updateIsProtected(bed.episodes.getEpisodeIds(book.id).first(), true)
        return listOf(plain, kept, folder).map { feedDao.getFeedById(it)!! }
    }

    private suspend fun question(feeds: List<FeedEntity>): FeedFix.RemoveSeveral {
        viewModel.askToRemove(feeds)
        return withTimeout(5_000) { while (viewModel.fix.value == null) delay(20); viewModel.fix.value as FeedFix.RemoveSeveral }
    }

    private suspend fun remove(question: FeedFix.RemoveSeveral, keepsProtected: Boolean) {
        var isDone = false
        viewModel.remove(question, keepsProtected) { isDone = true }
        withTimeout(10_000) { while (!isDone) delay(20) }
    }

    @Test
    fun keepingTheProtectedOnes_removesTheRest_andStopsTheirUpdates() = runBlocking {
        val before = ownFiles()
        val feeds = fill(isBookProtected = true)
        val question = question(feeds)
        assertEquals("also the one inside a book of the folder", mapOf(feeds[1].id to 1, feeds[2].id to 1), question.protectedEpisodes)
        assertEquals("nothing goes before the answer", 5, feedDao.getAllFeedsList().size)
        remove(question, keepsProtected = true)
        assertEquals(listOf("A", "Audiobooks", "B", "Kept"), feedDao.getAllFeedsList().map { it.title }.sorted())
        for (feed in feeds.drop(1)) assertEquals(feed.title, true, feedDao.getFeedById(feed.id)!!.isUpdateStopped)
        assertEquals(before, ownFiles())
    }

    @Test
    fun removingAllAnyway_takesTheProtectedOnesToo_butNoFileOfTheUser() = runBlocking {
        val before = ownFiles()
        remove(question(fill(isBookProtected = true)), keepsProtected = false)
        assertEquals(emptyList<FeedEntity>(), feedDao.getAllFeedsList())
        assertEquals(0, bed.episodes.getFolderFiles().size)
        assertEquals(before, ownFiles())
    }

    @Test
    fun withoutProtectedEpisodes_allGo() = runBlocking {
        val before = ownFiles()
        val feeds = fill(isBookProtected = false).filter { it.title != "Kept" }
        val question = question(feeds)
        assertEquals(emptyMap<Long, Int>(), question.protectedEpisodes)
        remove(question, keepsProtected = false)
        assertEquals(listOf("Kept"), feedDao.getAllFeedsList().map { it.title })
        assertEquals(before, ownFiles())
    }

    @Test
    fun anEpisodeProtectedAfterTheQuestion_isAskedAbout_andNotDeleted() = runBlocking {
        val feeds = fill(isBookProtected = false).filter { it.title != "Kept" }
        val question = question(feeds)
        bed.episodes.updateIsProtected(bed.episodes.getEpisodeIds(feeds[0].id).first(), true)
        viewModel.remove(question, keepsProtected = false) {}
        withTimeout(10_000) { while (viewModel.fix.value == null) delay(20) }
        assertEquals(FeedFix.Remove(feeds[0], 1), viewModel.fix.value)
        assertEquals(listOf("Kept", "Plain"), feedDao.getAllFeedsList().map { it.title }.sorted())
    }

    /** "Select" inside a folder: the ticked books go with one question, the folder and its other books stay. */
    @Test
    fun severalBooksOfAFolder_goTogether_andTheFolderKeepsTheRest() = runBlocking {
        File(own, "C/1.mp3").apply { parentFile!!.mkdirs() }.writeText("audio of the user, C/1.mp3")
        val before = ownFiles()
        val folder = fill(isBookProtected = false).last()
        val books = feedDao.getBooksIn(folder.id).sortedBy { it.title }
        assertEquals(listOf("A", "B", "C"), books.map { it.title })

        remove(question(books.take(2)), keepsProtected = false)

        assertEquals(listOf("C"), feedDao.getBooksIn(folder.id).map { it.title })
        assertEquals("Audiobooks", feedDao.getFeedById(folder.id)!!.title)
        assertEquals(listOf("Kept", "Plain"), feedDao.getAllFeedsList().filter { !it.isVirtualFeed }.map { it.title }.sorted())
        assertEquals("no file of the user is touched", before, ownFiles())
    }
}
