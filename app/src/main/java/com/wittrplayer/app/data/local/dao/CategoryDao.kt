package com.wittrplayer.app.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import com.wittrplayer.app.data.local.entity.CategoryEntity

@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories ORDER BY sortOrder ASC, name ASC")
    fun getAllCategories(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories ORDER BY sortOrder ASC, name ASC")
    suspend fun getAllCategoriesList(): List<CategoryEntity>

    /** Writes the whole row, with its place. Use [addAtEnd], [rename] and [reorder] in the app. */
    @Upsert
    suspend fun upsertCategory(category: CategoryEntity): Long

    @Delete
    suspend fun deleteCategory(category: CategoryEntity)

    @Query("SELECT * FROM categories WHERE id = :id")
    suspend fun getCategoryById(id: Long): CategoryEntity?

    @Insert
    suspend fun insertCategory(category: CategoryEntity): Long

    @Query("SELECT COALESCE(MAX(sortOrder), 0) + 1 FROM categories")
    suspend fun nextPlace(): Int

    @Transaction
    suspend fun addAtEnd(category: CategoryEntity): Long = insertCategory(category.copy(id = 0, sortOrder = nextPlace()))

    @Query("UPDATE categories SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    @Query("UPDATE categories SET sortOrder = :place WHERE id = :id")
    suspend fun setPlace(id: Long, place: Int)

    /** Puts the categories in the order of [ids]. One that is not in it, because it was added a moment ago, goes after them. */
    @Transaction
    suspend fun reorder(ids: List<Long>) {
        val rank = ids.withIndex().associate { (index, id) -> id to index }
        getAllCategoriesList().sortedBy { rank[it.id] ?: Int.MAX_VALUE }.forEachIndexed { index, category -> setPlace(category.id, index + 1) }
    }
}
