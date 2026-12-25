package com.wittrplayer.app.data.repository

import kotlinx.coroutines.flow.Flow
import com.wittrplayer.app.data.local.entity.CategoryEntity

interface CategoryRepository {
    fun getAllCategories(): Flow<List<CategoryEntity>>

    /** Adds a category after the others. Returns the one that is there already when it has the same name, whatever the capitals. */
    suspend fun createCategory(category: CategoryEntity): Long
    /** @throws CategoryExistsException when another category has this name. Nothing changes then: ask, and use [mergeCategories]. */
    suspend fun renameCategory(id: Long, name: String)

    /** The podcasts of category [from] join category [into], playlists that named it follow, and [from] goes. No podcast is removed. */
    suspend fun mergeCategories(from: Long, into: Long)

    /** Stores the user's own order. */
    suspend fun reorder(ids: List<Long>)

    /** Once: categories that are added later go to the end again. */
    suspend fun sortByName()

    /** The same for the podcasts in every category. */
    suspend fun sortPodcastsByName()

    /**
     * Safe category deletion — feeds are NEVER deleted or cascaded.
     * The deletion sequence (§7.3):
     *   1. DELETE feed_category_cross_ref WHERE categoryId = deletedCategoryId
     *   2. NULL primaryCategoryId on feeds where it matched
     *   3. NULL secondaryCategoryId on feeds where it matched
     *   4. DELETE categories WHERE id = deletedCategoryId
     * Feeds with no remaining category appear under "Uncategorized" in the navigator.
     */
    suspend fun deleteCategory(categoryId: Long)

}

/** Another category, [existing], has the name already, whatever the capitals. There are never two with the same name. */
class CategoryExistsException(val existing: CategoryEntity) : Exception("There is already a category \"${existing.name}\".")
