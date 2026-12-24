package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.dao.EpisodeDao
import com.wittrplayer.app.data.local.dao.FeedDao
import com.wittrplayer.app.data.local.entity.BookProgress
import com.wittrplayer.app.data.local.entity.FeedEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import javax.inject.Inject

/**
 * A subfolder in the view of a folder.
 *
 * @param path its place in the folder entry
 * @param book the book that it is, or null when it only holds other folders
 * @param booksBelow how many books are in folders below it
 * @param progress of the book and those below it together
 */
data class FolderRow(val name: String, val path: String, val book: FeedEntity?, val booksBelow: Int, val progress: BookProgress?)

/** @param book can also be the folder entry itself, for the files directly in it */
data class ContinueBook(val book: FeedEntity, val progress: BookProgress)

/**
 * One level of a folder entry.
 *
 * @param entry the folder entry
 * @param continueWith the book on this level or below it that was played last and is not finished
 * @param own the files directly in this folder, or null without any
 */
data class FolderLevel(
    val entry: FeedEntity, val rows: List<FolderRow>, val continueWith: ContinueBook?, val books: Int, val total: BookProgress?, val own: BookProgress?
)

/** What the view of a folder shows. The levels follow from the places of the books, so nothing is stored for a folder that only holds others. */
class BookFolder @Inject constructor(private val feeds: FeedDao, private val episodes: EpisodeDao) {

    /** Null when the entry is gone. */
    fun level(entryId: Long, path: String): Flow<FolderLevel?> =
        combine(feeds.getFolderWithBooks(entryId), episodes.getBookProgress(entryId)) { all, progress ->
            val entry = all.firstOrNull { it.id == entryId }
            entry?.let { levelOf(it, all - it, progress.associateBy { one -> one.feedId }, path) }
        }.conflate().flowOn(Dispatchers.Default)

    companion object {
        fun levelOf(entry: FeedEntity, books: List<FeedEntity>, progress: Map<Long, BookProgress>, path: String): FolderLevel {
            val start = if (path.isEmpty()) "" else "$path/"
            val below = books.filter { it.place.startsWith(start) && it.place.length > start.length }
            val rows = below.groupBy { it.place.removePrefix(start).substringBefore('/') }.map { (name, group) ->
                val book = group.firstOrNull { it.place == start + name }
                FolderRow(name, start + name, book, group.size - if (book == null) 0 else 1, sum(group.mapNotNull { progress[it.id] }))
            }.map { NaturalKey(it.name) to it }.sortedBy { it.first }.map { it.second }
            val own = if (path.isEmpty()) entry else books.firstOrNull { it.place == path }
            val here = below + listOfNotNull(own)
            return FolderLevel(
                entry, rows, lastPlayed(here, progress), below.size, sum(here.mapNotNull { progress[it.id] }), own?.let { progress[it.id] }
            )
        }

        /**
         * The book to continue: the one that was played last, of those that are begun and not finished. Books from before the app kept
         * the time come after the others, in the order of the folder.
         */
        fun lastPlayed(books: List<FeedEntity>, progress: Map<Long, BookProgress>): ContinueBook? = books
            .mapNotNull { book -> progress[book.id]?.takeIf { !it.isFinished && (it.isStarted || book.lastPlayedAt != null) }?.let { ContinueBook(book, it) } }
            .sortedBy { FilePathKey(it.book.place) }
            .maxByOrNull { it.book.lastPlayedAt ?: 0L }

        private val FeedEntity.place: String get() = pathInFolder ?: title

        private fun sum(all: List<BookProgress>): BookProgress? = all.reduceOrNull(BookProgress::plus)
    }
}
