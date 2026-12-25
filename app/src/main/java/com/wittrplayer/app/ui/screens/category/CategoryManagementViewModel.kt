package com.wittrplayer.app.ui.screens.category

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.wittrplayer.app.data.local.entity.CategoryEntity
import com.wittrplayer.app.data.repository.CategoryExistsException
import com.wittrplayer.app.data.repository.CategoryRepository
import kotlinx.coroutines.NonCancellable
import com.wittrplayer.app.domain.usecase.category.CreateCategoryUseCase
import com.wittrplayer.app.domain.usecase.category.DeleteCategoryUseCase
import javax.inject.Inject

sealed interface CategoryManagementUiState {
    data object Loading : CategoryManagementUiState
    data class Success(val categories: List<CategoryEntity>) : CategoryManagementUiState
}

/**
 * ViewModel for CategoryManagementScreen.
 *
 * Deletion is safe — feeds are NEVER cascaded (CLAUDE.md rule #7, §7.3):
 *   [DeleteCategoryUseCase] removes cross-ref rows and nullifies primaryCategoryId /
 *   secondaryCategoryId on affected feeds. Those feeds then appear under "Uncategorized".
 */
@HiltViewModel
class CategoryManagementViewModel @Inject constructor(
    private val categoryRepository: CategoryRepository,
    private val createCategoryUseCase: CreateCategoryUseCase,
    private val deleteCategoryUseCase: DeleteCategoryUseCase
) : ViewModel() {

    val uiState: StateFlow<CategoryManagementUiState> = categoryRepository.getAllCategories()
        .map<List<CategoryEntity>, CategoryManagementUiState> { CategoryManagementUiState.Success(it) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = CategoryManagementUiState.Loading
        )

    // New category name input (used in create dialog)
    var newCategoryName by mutableStateOf("")
        private set

    fun onNewCategoryNameChange(value: String) { newCategoryName = value }

    /** Create a new category with the current [newCategoryName]. */
    fun createCategory() {
        val name = newCategoryName.trim()
        if (name.isBlank()) return
        viewModelScope.launch {
            createCategoryUseCase(CategoryEntity(name = name))
            newCategoryName = ""
        }
    }

    /** A rename to the name of another category: the two can only become one, and the user is asked first. */
    data class Merge(val from: CategoryEntity, val into: CategoryEntity)

    var mergeQuestion by mutableStateOf<Merge?>(null)
        private set

    /** Rename an existing category. */
    fun renameCategory(category: CategoryEntity, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isBlank() || trimmed == category.name) return
        viewModelScope.launch {
            try {
                categoryRepository.renameCategory(category.id, trimmed)
            } catch (e: CategoryExistsException) {
                mergeQuestion = Merge(category, e.existing)
            }
        }
    }

    fun answerMerge(merge: Boolean) {
        val question = mergeQuestion ?: return
        mergeQuestion = null
        // To the end, also when the user leaves the screen: half a merge would leave podcasts in a category that is going
        if (merge) viewModelScope.launch(NonCancellable) { categoryRepository.mergeCategories(question.from.id, question.into.id) }
    }

    /** Stores the order that the user made. */
    fun reorder(categories: List<CategoryEntity>) {
        viewModelScope.launch { categoryRepository.reorder(categories.map { it.id }) }
    }

    fun sortByName() { viewModelScope.launch { categoryRepository.sortByName() } }

    fun sortPodcastsByName() { viewModelScope.launch { categoryRepository.sortPodcastsByName() } }

    /**
     * Safely delete a category.
     *
     * Feeds in the deleted category are moved to Uncategorized — they are
     * NEVER deleted (§7.3, CLAUDE.md rule #7).
     */
    fun deleteCategory(categoryId: Long) {
        viewModelScope.launch {
            deleteCategoryUseCase(categoryId)
        }
    }

}
