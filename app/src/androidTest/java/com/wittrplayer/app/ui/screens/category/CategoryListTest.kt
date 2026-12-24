package com.wittrplayer.app.ui.screens.category

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.wittrplayer.app.data.local.entity.CategoryEntity
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Categories can be moved without dragging. */
class CategoryListTest {

    @get:Rule val compose = createComposeRule()

    @Test
    fun theMenu_movesACategoryUpAndDown() {
        val stored = mutableListOf<String>()
        val categories = listOf("One", "Two", "Three").mapIndexed { i, name -> CategoryEntity(id = i + 1L, name = name, sortOrder = i + 1) }
        compose.setContent { CategoryList(categories, onReorder = { list -> stored += list.joinToString("") { it.name.take(2) } }, onRename = {}, onDelete = {}) }
        fun choose(category: String, action: String) {
            compose.onNodeWithContentDescription("Options for $category").performClick()
            compose.onNodeWithText(action).performClick()
        }
        choose("One", "Move down")
        choose("Three", "Move up")
        assertEquals(listOf("TwOnTh", "TwThOn"), stored)
        compose.onNodeWithContentDescription("Options for Two").performClick()
        compose.onAllNodesWithText("Move up").assertCountEquals(0)   // it is the first one now
    }
}
