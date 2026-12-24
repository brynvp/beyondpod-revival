package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.WittrPlayerDatabase
import androidx.room.withTransaction
import com.google.gson.Gson
import com.wittrplayer.app.data.parser.Opml
import java.text.Collator
import kotlinx.coroutines.flow.Flow
import com.wittrplayer.app.data.local.dao.CategoryDao
import com.wittrplayer.app.data.local.dao.FeedDao
import com.wittrplayer.app.data.local.dao.SmartPlaylistDao
import com.wittrplayer.app.data.local.entity.BlockSource
import com.wittrplayer.app.data.local.entity.CategoryEntity
import com.wittrplayer.app.data.local.entity.PlaylistRuleMode
import com.wittrplayer.app.data.local.entity.SmartPlaylistBlock
import javax.inject.Inject

class CategoryRepositoryImpl @Inject constructor(
    private val db: WittrPlayerDatabase,
    private val categoryDao: CategoryDao,
    private val feedDao: FeedDao,
    private val smartPlaylistDao: SmartPlaylistDao,
    private val gson: Gson
) : CategoryRepository {

    override fun getAllCategories(): Flow<List<CategoryEntity>> = categoryDao.getAllCategories()

    override suspend fun createCategory(category: CategoryEntity): Long = db.withTransaction {   // or two taps make two
        val name = Opml.cleanName(category.name)
        categoryDao.getAllCategoriesList().firstOrNull { Opml.nameKey(it.name) == Opml.nameKey(name) }?.id
            ?: categoryDao.addAtEnd(category.copy(name = name))
    }

    override suspend fun renameCategory(id: Long, name: String) = categoryDao.rename(id, Opml.cleanName(name))

    override suspend fun reorder(ids: List<Long>) = categoryDao.reorder(ids)

    override suspend fun sortByName() = categoryDao.reorder(categoryDao.getAllCategoriesList().sortedWith(byName { it.name }).map { it.id })

    override suspend fun sortPodcastsByName() = feedDao.reorder(feedDao.getAllFeedsList().sortedWith(byName { it.title }).map { it.id })

    /** As in the user's language, so that capitals and accents do not matter. */
    private fun <T> byName(name: (T) -> String): Comparator<T> = Collator.getInstance().let { collator -> Comparator { a, b -> collator.compare(name(a), name(b)) } }

    /**
     * Safe category deletion — feeds are NEVER deleted (§7.3, CLAUDE.md rule #7).
     *
     * Sequence:
     *   1. Delete all feed_category_cross_ref rows for this category
     *   2. Null out primaryCategoryId on any feed that referenced this category
     *   3. Null out secondaryCategoryId on any feed that referenced this category
     *   4. Delete the CategoryEntity row
     *
     * After step 4, feeds with no remaining category membership appear under
     * "Uncategorized" in the navigator. No feeds or episodes are deleted.
     */
    override suspend fun deleteCategory(categoryId: Long) = db.withTransaction {   // all of it or nothing
        feedDao.deleteCrossRefsForCategory(categoryId)
        feedDao.nullifyPrimaryCategory(categoryId)
        feedDao.nullifySecondaryCategory(categoryId)
        val category = categoryDao.getCategoryById(categoryId) ?: return@withTransaction
        categoryDao.deleteCategory(category)
        prunePlaylistBlocksForCategory(categoryId)
    }

    /**
     * Remove any SmartPlaylistBlock entries whose sourceId matches [categoryId].
     * Called after deleting a category so SEQUENTIAL_BLOCKS playlists don't reference a ghost category.
     */
    private suspend fun prunePlaylistBlocksForCategory(categoryId: Long) {
        smartPlaylistDao.getAllPlaylistsList().forEach { playlist ->
            if (playlist.ruleMode != PlaylistRuleMode.SEQUENTIAL_BLOCKS) return@forEach
            val blocks = runCatching {
                gson.fromJson(playlist.rulesJson, Array<SmartPlaylistBlock>::class.java).toList()
            }.getOrElse { return@forEach }
            val pruned = blocks.filter { it.source != BlockSource.CATEGORY || it.sourceId != categoryId }
            if (pruned.size != blocks.size) {
                smartPlaylistDao.upsertPlaylist(playlist.copy(rulesJson = gson.toJson(pruned)))
            }
        }
    }

}
