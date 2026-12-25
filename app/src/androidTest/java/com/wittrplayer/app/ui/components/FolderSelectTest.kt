package com.wittrplayer.app.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.espresso.Espresso
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.repository.FolderLevel
import com.wittrplayer.app.data.repository.FolderRow
import com.wittrplayer.app.ui.theme.WittrPlayerTheme
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** "Select" in the menu of a book inside a folder: tick several, and remove them with one question. */
class FolderSelectTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val entry = FeedEntity(id = 1, url = "content://x/tree", title = "Audiobooks", isVirtualFeed = true, pathInFolder = "")
    private val books = (2L..4L).map { FeedEntity(id = it, url = "content://x/tree/$it", title = "Book $it", isVirtualFeed = true, inFolder = 1, pathInFolder = "Book $it") }
    private val level = FolderLevel(
        entry, books.map { FolderRow(it.title, it.pathInFolder!!, it, 0, null) } + FolderRow("Shelf", "Shelf", null, 2, null),
        continueWith = null, books = 5, total = null, own = null
    )
    private val events = mutableListOf<String>()

    @Before
    fun show() = compose.setContent {
        WittrPlayerTheme {
            val menu = FeedMenu(play = {}, update = {}, edit = {}, remove = { events += "remove ${it.id}" })
            val selecting = rememberFolderSelection(books, menu) { all -> events += "remove " + all.map { it.id } }
            Column {
                if (selecting.isSelecting) {
                    Text("${selecting.books.size} selected")
                    RemoveSelectedButton(selecting.books.size) { selecting.selection.remove(selecting.books) }
                    StopSelectingButton(selecting.selection.stop)
                }
                LazyColumn { folderRows(level, selecting.menu, onContinue = {}, selection = selecting.selection) { events += "open ${it.path}" } }
            }
        }
    }

    private fun select(title: String) {
        compose.onNodeWithContentDescription("Options for $title").performClick()
        compose.onNodeWithText("Select").performClick()
    }

    @Test
    fun selectTicksBooks_andRemovesThemTogether() {
        select("Book 2")
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        compose.onNodeWithText("Book 2").assertIsOn()
        compose.onNodeWithText("Book 3").assertIsOff().performClick()   // while selecting, a tap ticks
        compose.onNodeWithText("2 selected").assertIsDisplayed()
        compose.onNodeWithText("Book 3").performClick().assertIsOff()
        compose.onNodeWithText("Book 4").performClick()
        compose.onNodeWithContentDescription("Remove selected").performClick()
        assertEquals(listOf("remove [2, 4]"), events)
    }

    @Test
    fun aFolderThatOnlyHoldsOthers_stillOpens_andBackStopsSelecting() {
        select("Book 2")
        compose.onNodeWithText("Shelf").performClick()
        assertEquals(listOf("open Shelf"), events)
        Espresso.pressBack()
        compose.onNodeWithText("1 selected").assertDoesNotExist()
        compose.onNodeWithText("Book 2").performClick()
        assertEquals(listOf("open Shelf", "open Book 2"), events)
    }
}
