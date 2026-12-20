package mobi.beyondpod.revival.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import mobi.beyondpod.revival.data.local.BeyondPodDatabase
import mobi.beyondpod.revival.data.local.entity.SmartPlaylistEntity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The stored playlists, against a real (in-memory) database. */
@RunWith(AndroidJUnit4::class)
class PlaylistRepositoryTest {

    private val db = Room.inMemoryDatabaseBuilder(
        InstrumentationRegistry.getInstrumentation().targetContext, BeyondPodDatabase::class.java
    ).build()
    private val repository = PlaylistRepositoryImpl(db.smartPlaylistDao(), db.episodeDao(), db.feedDao())

    @After
    fun close() = db.close()

    private suspend fun playlists() = db.smartPlaylistDao().getAllPlaylistsList()

    @Test
    fun onlyMyEpisodesIsTheDefault_andItCannotBeDeleted() = runBlocking {
        repository.seedDefaultPlaylistsIfNeeded()
        assertEquals(
            listOf("My Episodes", "New Episodes", "In Progress", "Downloaded", "Starred"), playlists().map { it.name }
        )
        val myEpisodes = playlists().single { it.isDefault }
        assertEquals("My Episodes", myEpisodes.name)

        for (playlist in listOf(myEpisodes, myEpisodes.copy(isDefault = false))) {
            assertTrue(runCatching { repository.deletePlaylist(playlist) }.exceptionOrNull() is IllegalStateException)
        }
        playlists().filterNot { it.isDefault }.forEach { repository.deletePlaylist(it) }
        repository.seedDefaultPlaylistsIfNeeded()   // deleted ones do not come back
        assertEquals(listOf(myEpisodes), playlists())
    }

    @Test
    fun savingAPlaylist_neverChangesWhichOneIsMyEpisodes() = runBlocking {
        repository.seedDefaultPlaylistsIfNeeded()
        val myEpisodes = repository.getMyEpisodesPlaylist()!!
        val id = repository.createPlaylist(SmartPlaylistEntity(name = "A", sortOrder = -1, isDefault = true))
        repository.updatePlaylist(repository.getPlaylistById(id)!!.copy(name = "B", isDefault = true))
        repository.updatePlaylist(myEpisodes.copy(isDefault = false))

        assertEquals("B", repository.getPlaylistById(id)!!.name)
        assertEquals(listOf(myEpisodes.id), playlists().filter { it.isDefault }.map { it.id })
    }
}
