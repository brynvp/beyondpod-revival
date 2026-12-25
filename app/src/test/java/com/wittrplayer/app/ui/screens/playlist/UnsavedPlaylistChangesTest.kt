package com.wittrplayer.app.ui.screens.playlist

import androidx.lifecycle.SavedStateHandle
import com.wittrplayer.app.data.local.entity.SmartPlaylistEntity
import com.wittrplayer.app.data.repository.CategoryRepository
import com.wittrplayer.app.data.repository.EpisodeRepository
import com.wittrplayer.app.data.repository.FeedRepository
import com.wittrplayer.app.data.repository.PlaylistRepository
import com.wittrplayer.app.ui.navigation.Screen
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Leaving the playlist editor asks "Discard changes?" only when there is something to lose. */
@OptIn(ExperimentalCoroutinesApi::class)
class UnsavedPlaylistChangesTest {

    private val playlist = SmartPlaylistEntity(id = 7, name = "Mornings")
    private val playlists = mockk<PlaylistRepository>(relaxed = true) {
        every { getPlaylistFlow(7) } returns flowOf(playlist)
        coEvery { getPlaylistById(7) } returns playlist
    }
    private val feeds = mockk<FeedRepository>(relaxed = true) { every { getAllFeeds() } returns flowOf(emptyList()) }
    private val categories = mockk<CategoryRepository>(relaxed = true) { every { getAllCategories() } returns flowOf(emptyList()) }

    @Before
    fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun reset() = Dispatchers.resetMain()

    private fun editor() = SmartPlaylistDetailViewModel(
        SavedStateHandle(mapOf(Screen.Playlist.ARG_PLAYLIST_ID to 7L)), playlists, mockk<EpisodeRepository>(relaxed = true), feeds, categories,
        mockk(relaxed = true)
    )

    @Test
    fun `an editor that was only looked at has nothing to lose`() = assertFalse(editor().hasUnsavedChanges)

    @Test
    fun `every kind of change counts, and changing it back does not`() {
        val editor = editor()
        editor.onNameChange("Evenings")
        assertTrue(editor.hasUnsavedChanges)
        editor.onNameChange("Mornings")
        assertFalse(editor.hasUnsavedChanges)
        editor.addBlock()
        assertTrue(editor.hasUnsavedChanges)
        editor.removeBlock(0)
        assertFalse(editor.hasUnsavedChanges)
        editor.toggleMode()
        assertTrue(editor.hasUnsavedChanges)
        editor.toggleMode()
        editor.onAutoPlayChange(true)
        assertTrue(editor.hasUnsavedChanges)
    }

    @Test
    fun `after saving there is nothing to lose, until the next change`() {
        val editor = editor()
        editor.onMaxItemsChange("25")
        editor.savePlaylist()
        assertFalse(editor.hasUnsavedChanges)
        editor.onMaxItemsChange("30")
        assertTrue(editor.hasUnsavedChanges)
    }
}
