package com.wittrplayer.app.ui.screens.downloads

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.repository.DownloadTestBed
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The two clean-up actions of the Downloads screen, with real files. They say what goes before the user confirms, and a protected
 * episode never goes (rule 4), also when it was protected after the question.
 */
@RunWith(AndroidJUnit4::class)
class DownloadCleanUpTest {

    private val bed = DownloadTestBed()
    private val folder = File(bed.context.cacheDir, "cleanup-${System.nanoTime()}").apply { mkdirs() }
    private val viewModel = DownloadsViewModel(bed.downloads, bed.episodeRepository, bed.feeds, bed.context)

    @After
    fun close() {
        folder.deleteRecursively()
        bed.close()
    }

    private suspend fun feed(title: String, isFolder: Boolean = false) =
        bed.db.feedDao().upsertFeed(FeedEntity(url = "https://example.com/$title", title = title, isVirtualFeed = isFolder, autoUpdate = false))

    private suspend fun download(feedId: Long, name: String, played: Boolean = false, isProtected: Boolean = false, replay: Boolean = false): Long {
        val file = File(folder, "$name.mp3").apply { writeBytes(ByteArray(2_000_000)) }
        return bed.episodes.insertEpisodes(listOf(EpisodeEntity(
            feedId = feedId, guid = name, title = name, url = "https://example.com/$name.mp3", downloadState = DownloadStateEnum.DOWNLOADED,
            localFilePath = file.path, fileSizeBytes = file.length(), downloadedAt = 1, isProtected = isProtected, replayPending = replay,
            playState = if (played) PlayState.PLAYED else PlayState.NEW
        ))).single()
    }

    private fun has(name: String) = File(folder, "$name.mp3").exists()
    private suspend fun state(id: Long) = bed.episodes.getEpisodeById(id)!!.downloadState
    private suspend fun downloaded() = bed.downloads.getDownloadedSummaries().first()
    private suspend fun sizes() = bed.downloads.getDownloadSizes().first()

    @Test
    fun deletePlayedDownloads_takesOnlyWhatWasPlayed_andNeverAProtectedEpisode() = runBlocking {
        val a = feed("A")
        val b = feed("B")
        val book = feed("Book", isFolder = true)
        val played = download(a, "played", played = true)
        val protectedOne = download(a, "protected", played = true, isProtected = true)
        val unplayed = download(b, "unplayed")
        val again = download(b, "again", played = true, replay = true)
        val own = download(book, "own", played = true)

        val cleanUp = DownloadGroups.played(downloaded(), sizes())
        assertEquals(listOf(played), cleanUp.episodeIds)
        assertEquals("1 episode, 2 MB", cleanUp.amount)
        assertEquals(1, cleanUp.kept)

        assertEquals(1, viewModel.delete(cleanUp))
        assertFalse(has("played"))
        assertEquals(DownloadStateEnum.DELETED, state(played))
        for (name in listOf("protected", "unplayed", "again", "own")) assertTrue(name, has(name))
        for (id in listOf(protectedOne, unplayed, again, own)) assertEquals(DownloadStateEnum.DOWNLOADED, state(id))
        assertEquals(PlayState.PLAYED, bed.episodes.getEpisodeById(played)!!.playState)   // what was played is kept
    }

    @Test
    fun deleteAllDownloadsOfAPodcast_leavesOtherPodcastsAndProtectedEpisodes() = runBlocking {
        val a = feed("A")
        val b = feed("B")
        val one = download(a, "one")
        val two = download(a, "two", played = true)
        val kept = download(a, "kept", isProtected = true)
        val other = download(b, "other")

        val group = DownloadGroups.of(downloaded(), sizes(), emptyMap(), GroupSort.NAME).first { it.feedId == a }
        val cleanUp = DownloadGroups.all(group, sizes())
        assertEquals(setOf(one, two), cleanUp.episodeIds.toSet())
        assertEquals("2 episodes, 4 MB", cleanUp.amount)
        assertEquals(1, cleanUp.kept)

        assertEquals(2, viewModel.delete(cleanUp))
        assertFalse(has("one") || has("two"))
        assertTrue(has("kept") && has("other"))
        assertEquals(listOf(DownloadStateEnum.DOWNLOADED, DownloadStateEnum.DOWNLOADED), listOf(state(kept), state(other)))
    }

    @Test
    fun anEpisodeProtectedAfterTheQuestion_stays() = runBlocking {
        val a = feed("A")
        val one = download(a, "one", played = true)
        val late = download(a, "late", played = true)
        val cleanUp = DownloadGroups.played(downloaded(), sizes())
        assertEquals(setOf(one, late), cleanUp.episodeIds.toSet())

        bed.episodeRepository.setProtected(late, true)
        assertEquals(1, viewModel.delete(cleanUp))
        assertTrue(has("late"))
        assertEquals(DownloadStateEnum.DOWNLOADED, state(late))
        assertFalse(has("one"))
    }
}
