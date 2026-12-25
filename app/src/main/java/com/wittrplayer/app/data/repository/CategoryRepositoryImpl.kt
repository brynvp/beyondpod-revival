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
import com.wittrplayer.app.data.local.entity.RuleField
import com.wittrplayer.app.data.local.entity.SmartPlaylistRule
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

    override suspend fun renameCategory(id: Long, name: String) = db.withTransaction {
        val clean = Opml.cleanName(name)
        // Creating and importing treat the same name as one category, so renaming must not make two
        categoryDao.getAllCategoriesList().firstOrNull { it.id != id && Opml.nameKey(it.name) == Opml.nameKey(clean) }
            ?.let { throw CategoryExistsException(it) }
        categoryDao.rename(id, clean)
    }

    override suspend fun mergeCategories(from: Long, into: Long) = db.withTransaction {
        if (from == into) return@withTransaction
        val gone = categoryDao.getCategoryById(from) ?: return@withTransaction
        categoryDao.getCategoryById(into) ?: return@withTransaction
        feedDao.moveToCategory(from, into)
        movePlaylistsToCategory(from, into)
        categoryDao.deleteCategory(gone)
    }

    /** Playlists that took episodes from category [from] take them from [into], so they show what they showed and more, never less. */
    private suspend fun movePlaylistsToCategory(from: Long, into: Long) {
        smartPlaylistDao.getAllPlaylistsList().forEach { playlist ->
            val moved = runCatching {
                when (playlist.ruleMode) {
                    PlaylistRuleMode.SEQUENTIAL_BLOCKS -> gson.toJson(
                        gson.fromJson(playlist.rulesJson, Array<SmartPlaylistBlock>::class.java)
                            .map { if (it.source == BlockSource.CATEGORY && it.sourceId == from) it.copy(sourceId = into) else it }
                    )
                    PlaylistRuleMode.FILTER_RULES -> gson.toJson(
                        gson.fromJson(playlist.rulesJson, Array<SmartPlaylistRule>::class.java)
                            .map { if (it.field == RuleField.CATEGORY_ID && it.value.trim() == from.toString()) it.copy(value = into.toString()) else it }
                    )
                }
            }.getOrElse { return@forEach }
            if (moved != playlist.rulesJson) smartPlaylistDao.upsertPlaylist(playlist.copy(rulesJson = moved))
        }
    }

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
