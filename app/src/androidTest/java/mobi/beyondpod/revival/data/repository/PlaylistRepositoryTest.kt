package mobi.beyondpod.revival.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mobi.beyondpod.revival.data.local.BeyondPodDatabase
import mobi.beyondpod.revival.data.local.entity.CategoryEntity
import mobi.beyondpod.revival.data.local.entity.EpisodeEntity
import mobi.beyondpod.revival.data.local.entity.EpisodeSortOrder
import mobi.beyondpod.revival.data.local.entity.FeedCategoryCrossRef
import mobi.beyondpod.revival.data.local.entity.FeedEntity
import mobi.beyondpod.revival.data.local.entity.PlaylistRuleMode
import mobi.beyondpod.revival.data.local.entity.RuleField
import mobi.beyondpod.revival.data.local.entity.RuleOperator
import mobi.beyondpod.revival.data.local.entity.SmartPlaylistEntity
import mobi.beyondpod.revival.data.local.entity.SmartPlaylistRule
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The stored playlists, against a real (in-memory) database. */
@OptIn(ExperimentalCoroutinesApi::class)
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

    @Test
    fun theEpisodes_followChangesToThePlaylistAndToCategories() = runBlocking {
        val (news, sport) = listOf("News", "Sport").map { db.categoryDao().upsertCategory(CategoryEntity(name = it)) }
        suspend fun addFeed(title: String) = db.feedDao().upsertFeed(FeedEntity(url = title, title = title)).also {
            db.episodeDao().insertEpisodes(listOf(EpisodeEntity(feedId = it, guid = title, title = title, url = title)))
        }
        val a = addFeed("A")
        val b = addFeed("B")
        db.feedDao().insertFeedCategoryRef(FeedCategoryCrossRef(a, news, isPrimary = true))
        db.feedDao().insertFeedCategoryRef(FeedCategoryCrossRef(b, news, isPrimary = false))

        fun inCategory(id: Long) = Gson().toJson(listOf(SmartPlaylistRule(RuleField.CATEGORY_ID, RuleOperator.IS, "$id")))
        val id = repository.createPlaylist(SmartPlaylistEntity(
            name = "P", ruleMode = PlaylistRuleMode.FILTER_RULES, rulesJson = inCategory(news),
            episodeSortOrder = EpisodeSortOrder.FEED_TITLE_DESC
        ))
        val shown = Channel<List<String>>(Channel.UNLIMITED)
        val job = launch(Dispatchers.Default) {
            repository.getPlaylistFlow(id).distinctUntilChanged().flatMapLatest { repository.evaluateSmartPlaylist(it!!) }
                .map { list -> list.map { it.title } }.distinctUntilChanged().collect(shown::send)
        }
        suspend fun next() = withTimeout(10_000) { shown.receive() }
        assertEquals(listOf("B", "A"), next())

        repository.updatePlaylist(repository.getPlaylistById(id)!!.copy(maxItems = 1))
        assertEquals(listOf("B"), next())

        db.feedDao().deleteFeedCategoryRefByType(b, isPrimary = false)
        assertEquals(listOf("A"), next())

        repository.updatePlaylist(repository.getPlaylistById(id)!!.copy(rulesJson = inCategory(sport)))
        assertEquals(emptyList<String>(), next())
        job.cancel()
    }
}
