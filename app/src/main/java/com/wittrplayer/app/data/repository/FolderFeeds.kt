package com.wittrplayer.app.data.repository

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedCategoryCrossRef
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.RemovedBookEntity
import com.wittrplayer.app.service.AppLog
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "WP.Folder"

/** What the user wants with a folder that has audio in subfolders. */
enum class FolderChoice { AS_FOLDER, SEPARATE_BOOKS, EVERYTHING_AS_ONE }

/**
 * What is in a folder that the user picked. Nothing is stored yet.
 *
 * @param earlierChoice what the user chose when they added this folder before
 * @param booksToMove how many books in it are in the list already, outside this folder. [FolderChoice.AS_FOLDER] moves them, after a question
 * @param insideFolder the folder entry that has the books of this folder already
 * @param folders the keys of all folders that were found, also those without audio
 */
class FolderPlan(
    val root: FolderNode, val files: List<FoundFile>, val earlierChoice: FolderChoice?, val booksToMove: Int = 0, val insideFolder: Long? = null,
    val folders: Set<String> = emptySet()
) {
    val books: List<Book> = AudioBooks.separate(files)
    val folderCount: Int = files.map { it.folder }.distinct().size

    /**
     * A single book, also one with its parts in subfolders, needs no question. Neither does a folder that was added before, except with
     * separate books: adding it again is how the user puts those in one folder.
     */
    val needsChoice: Boolean = insideFolder == null && 
        (earlierChoice == null || earlierChoice == FolderChoice.SEPARATE_BOOKS || (earlierChoice == FolderChoice.AS_FOLDER && booksToMove > 0)) &&
        books.any { it.folder !== root }
}

/** [count] books are in the list outside the folder. Nothing was stored: ask the user first whether they should move into it. */
class BooksInListException(val count: Int) : Exception("$count books are in the list already")

/** @param feedIds the entries that the folder has in the list now, also those that were there already */
class FolderAdded(val feedIds: List<Long>, val books: Int, val files: Int)

/**
 * The folders on the device that are in the list as podcasts. Their files belong to the user: nothing here changes or deletes one.
 *
 * A file is in the list once. It stays with the entry that has it already, whichever folder the user picks later, so its position
 * is never split. Files are compared by [FolderReader.documentKey].
 */
@Singleton
class FolderFeeds @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: WittrPlayerDatabase,
    private val reader: FolderReader
) {
    private val feeds = db.feedDao()
    private val episodes = db.episodeDao()

    /** One change at a time, or two scans could both add a file. */
    private val lock = Mutex()

    /** Reads the folder with all its subfolders. Can be cancelled. Throws [FolderUnavailableException]. */
    suspend fun look(treeUri: String, name: String, onProgress: (folders: Int, files: Int) -> Unit = { _, _ -> }): FolderPlan = withContext(Dispatchers.IO) {
        val root = FolderNode(treeUri, name)
        val seen = mutableSetOf<String>()
        val files = listAll(root, seen = seen, onProgress = onProgress)
        val key = FolderReader.documentKey(treeUri)
        val known = feeds.getFolderFeeds()
        val inside = known.folderAbove(root, files)
        FolderPlan(root, files, booksToMove = known.toMove(root, files).size, insideFolder = inside, folders = seen, earlierChoice = when {
            known.any { it.isBookFolder && it.folderKey == key } -> FolderChoice.AS_FOLDER
            known.any { it.includesSubfolders && it.folderKey == key }                  -> FolderChoice.EVERYTHING_AS_ONE
            known.any { feed -> feed.folderRoot?.let(FolderReader::documentKey) == key } -> FolderChoice.SEPARATE_BOOKS
            else -> null
        })
    }

    /**
     * Stores everything in one go, after the tags of all new files were read. Until then it can be cancelled, and nothing has changed.
     *
     * @param choice only for a plan that [FolderPlan.needsChoice]
     * @param moveBooks the user agreed to move the books that are in the list already. Without that, [FolderChoice.AS_FOLDER] throws
     * [BooksInListException] when there are any, and changes nothing
     */
    suspend fun add(
        plan: FolderPlan, choice: FolderChoice? = null, moveBooks: Boolean = false, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): FolderAdded =
        withContext(Dispatchers.IO) {
            plan.insideFolder?.let { folder -> return@withContext scan(folder, readTagsAgain = false).let { FolderAdded(listOf(folder), it.books, it.added) } }
            val decided = choice ?: plan.earlierChoice
            if (decided == FolderChoice.AS_FOLDER) return@withContext addAsFolder(plan, moveBooks, onProgress)
            val books = if (decided == FolderChoice.EVERYTHING_AS_ONE) listOf(AudioBooks.asOne(plan.root, plan.files)) else plan.books
            lock.withLock {
                val tags = readTags(newFiles(books.flatMap { it.files }), onProgress)
                withContext(NonCancellable) {
                    db.withTransaction {
                        if (decided == FolderChoice.SEPARATE_BOOKS) feeds.forgetRemovedBooks(FolderReader.documentKey(plan.root.uri))
                        store(plan.root, books, tags, decided, isUsersChoice = true)
                    }
                }
            }
        }

    private suspend fun addAsFolder(plan: FolderPlan, moveBooks: Boolean, onProgress: (Int, Int) -> Unit): FolderAdded = lock.withLock {
        val known = feeds.getFolderFeeds()
        val count = known.toMove(plan.root, plan.files).size
        if (count > 0 && !moveBooks) throw BooksInListException(count)
        val books = known.booksIn(plan.files)
        val tags = readTags(newFiles(books.flatMap { it.files }), onProgress)
        withContext(NonCancellable) {
            db.withTransaction {
                feeds.forgetRemovedBooks(FolderReader.documentKey(plan.root.uri))
                val (id, scan) = storeFolder(plan.root, books, plan.folders, tags, isUsersChoice = true)
                FolderAdded(listOfNotNull(id), scan.books, scan.added)
            }
        }
    }

    /**
     * Compares an entry with its folder: a new audio file becomes an episode, and an episode whose file is gone is marked as
     * deleted, until the file comes back. When the folder cannot be read, the entry says why and nothing else changes.
     */
    suspend fun scan(feedId: Long, readTagsAgain: Boolean): FolderScan = withContext(Dispatchers.IO) {
        lock.withLock {
            val feed = feeds.getFeedById(feedId) ?: return@withLock FolderScan()
            if (feed.isBookFolder) return@withLock scanFolder(feed)
            val root = FolderNode(feed.virtualFeedFolderPath ?: return@withLock FolderScan(), feed.title)
            val files = try {
                AudioBooks.asOne(root, listAll(root, opens = { feed.includesSubfolders || AudioBooks.isPart(it.name) })).files
            } catch (e: FolderUnavailableException) {
                feeds.setFolderProblem(feedId, e.message)
                throw e
            }
            val tags = readTags(if (readTagsAgain) files else newFiles(files))
            withContext(NonCancellable) { db.withTransaction { storeFiles(feedId, files, tags, owners()) } }
        }
    }

    /**
     * Looks through a folder entry and all its books at once: new files join their book, and new subfolders become books in it. Tags are
     * only read of new files, because there can be thousands. A book whose own folder is gone says so, and the rest goes on.
     */
    private suspend fun scanFolder(entry: FeedEntity): FolderScan {
        val root = FolderNode(entry.virtualFeedFolderPath ?: return FolderScan(), entry.title)
        val seen = mutableSetOf<String>()
        val files = try {
            listAll(root, seen = seen)
        } catch (e: FolderUnavailableException) {
            (feeds.getBooksIn(entry.id) + entry).forEach { feeds.setFolderProblem(it.id, e.message) }
            throw e
        }
        val books = feeds.getFolderFeeds().booksIn(files)
        val removed = feeds.getRemovedBooks().toSet()
        val tags = readTags(newFiles(books.filter { FolderReader.documentKey(it.folder.uri) !in removed }.flatMap { it.files }))
        return withContext(NonCancellable) { db.withTransaction { storeFolder(root, books, seen, tags, isUsersChoice = false).second } }
    }

    /**
     * Adds the books in subfolders that are new since the user added [roots] with separate books. A book that the user removed
     * from the list does not come back.
     *
     * @return how many
     */
    suspend fun addNewBooks(roots: Collection<String>): Int = withContext(Dispatchers.IO) {
        // A folder entry finds its new books itself
        val folderEntries = feeds.getFolderFeeds().filter { it.isBookFolder }.map { it.folderKey }.toSet()
        roots.distinctBy(FolderReader::documentKey).filter { FolderReader.documentKey(it) !in folderEntries }.sumOf { uri ->
            try {
                lock.withLock {
                    val root = FolderNode(uri, folderName(uri))
                    val removed = feeds.getRemovedBooks().toSet()
                    val known = feeds.getFolderFeeds().map { it.folderKey }.toSet()
                    val books = AudioBooks.separate(listAll(root))
                        .filter { book -> FolderReader.documentKey(book.folder.uri).let { it !in removed && it !in known } }
                    val tags = readTags(newFiles(books.flatMap { it.files }))
                    withContext(NonCancellable) {
                        db.withTransaction { store(root, books, tags, FolderChoice.SEPARATE_BOOKS, isUsersChoice = false).books }
                    }
                }
            } catch (e: IOException) {
                AppLog.w(TAG, "A folder with books cannot be read", e)   // each book says so itself
                0
            }
        }
    }

    /** Call it in the transaction that removes [feed] from the list, before that. */
    suspend fun rememberRemoval(feed: FeedEntity) {
        val root = FolderReader.documentKey(feed.folderRoot ?: return)
        val others = feeds.getFolderFeeds().filter { other -> other.id != feed.id && other.folderRoot?.let(FolderReader::documentKey) == root }
        // Without any book of the folder left, the app no longer looks there
        if (others.isEmpty()) feeds.forgetRemovedBooks(root) else feeds.addRemovedBook(RemovedBookEntity(feed.folderKey ?: return, root))
    }

    private suspend fun listAll(
        root: FolderNode, opens: (FolderNode) -> Boolean = { true }, seen: MutableSet<String> = mutableSetOf(), onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): List<FoundFile> {
        val job = currentCoroutineContext()
        return reader.listAll(root, opens, seen) { folders, files ->
            job.ensureActive()
            onProgress(folders, files)
        }
    }

    /** The books for a folder entry. A folder that the user added as one entry before stays one book. */
    private fun List<FeedEntity>.booksIn(files: List<FoundFile>): List<Book> {
        val whole = filter { it.includesSubfolders }.map { it.folderKey }.toSet()
        return AudioBooks.separate(files) { FolderReader.documentKey(it.uri) in whole }
    }

    /** The folder entry that has books of [root], but is not in it. */
    private fun List<FeedEntity>.folderAbove(root: FolderNode, files: List<FoundFile>): Long? {
        if (AudioBooks.separate(files).none { it.folder !== root }) return null   // a single book
        val folders = files.flatMap { AudioBooks.withParents(it.folder) }.distinct().map { FolderReader.documentKey(it.uri) }.toSet()
        val entries = filter { it.isBookFolder }.associateBy { it.id }
        return filter { it.folderKey in folders }.firstNotNullOfOrNull { book -> entries[book.inFolder]?.takeIf { it.folderKey !in folders } }?.id
    }

    /** The books in [root] that are in the list on their own, or in the entry of a folder below [root]. */
    private fun List<FeedEntity>.toMove(root: FolderNode, files: List<FoundFile>): List<FeedEntity> {
        val rootKey = FolderReader.documentKey(root.uri)
        val entry = firstOrNull { it.isBookFolder && it.folderKey == rootKey }
        val byKey = associateBy { it.folderKey }
        return booksIn(files).mapNotNull { byKey[FolderReader.documentKey(it.folder.uri)] }.filter { it.folderKey != rootKey && (entry == null || it.inFolder != entry.id) }
    }

    /** The files that no entry has yet. */
    private suspend fun newFiles(files: List<BookFile>): List<BookFile> {
        val known = owners()
        return files.filter { FolderReader.documentKey(it.file.uri) !in known }
    }

    /** Which entry has which file. */
    private suspend fun owners(): Map<String, Long> = episodes.getFolderFiles().associate { FolderReader.documentKey(it.guid) to it.feedId }

    /** Opening every file takes most of the time. */
    private suspend fun readTags(files: List<BookFile>, onProgress: (Int, Int) -> Unit = { _, _ -> }): Map<String, AudioTags> =
        files.withIndex().associate { (index, found) ->
            currentCoroutineContext().ensureActive()
            onProgress(index, files.size)
            found.file.uri to AudioTags.read(context, Uri.parse(found.file.uri))
        }

    private suspend fun store(root: FolderNode, books: List<Book>, tags: Map<String, AudioTags>, choice: FolderChoice?, isUsersChoice: Boolean): FolderAdded {
        val known = feeds.getFolderFeeds()
        val owners = owners()
        val folderRoot = root.uri.takeIf { choice == FolderChoice.SEPARATE_BOOKS }
        val ids = mutableListOf<Long>()
        var newBooks = 0
        var newFiles = 0
        for (book in books) {
            val key = FolderReader.documentKey(book.folder.uri)
            val existing = known.firstOrNull { it.folderKey == key }
            val id = if (existing != null) {
                // The user has just given access through this address. The one in the list may have lost it.
                feeds.setFolder(
                    existing.id, book.folder.uri, folderRoot?.takeIf { existing.pathInFolder == null } ?: existing.folderRoot,
                    existing.includesSubfolders || choice == FolderChoice.EVERYTHING_AS_ONE
                )
                existing.id
            } else {
                val new = book.files.filter { FolderReader.documentKey(it.file.uri) !in owners }
                if (new.isEmpty()) continue
                newBooks++
                feeds.upsertFeed(entryOf(book.folder, book.title, folderRoot).copy(includesSubfolders = choice == FolderChoice.EVERYTHING_AS_ONE))
            }
            ids += id
            // An entry for everything in a folder also has files that are not in this book
            val scan = if (existing?.includesSubfolders == true && choice != FolderChoice.EVERYTHING_AS_ONE) FolderScan()
            else storeFiles(id, book.files, tags, owners)
            newFiles += scan.added
        }
        // Until 2026-12-24 a folder with audio only in subfolders got an entry without anything in it
        if (isUsersChoice && books.none { it.folder === root }) {
            known.firstOrNull { it.folderKey == FolderReader.documentKey(root.uri) && !it.includesSubfolders }
                ?.takeIf { episodes.getEpisodeIds(it.id).isEmpty() }?.let { feeds.deleteFeed(it) }
        }
        return FolderAdded(ids.distinct(), newBooks, newFiles)
    }

    private fun entryOf(folder: FolderNode, title: String, folderRoot: String?) = FeedEntity(
        url              = folder.uri,
        title            = title.ifEmpty { "Local Folder" },
        isVirtualFeed    = true,
        virtualFeedFolderPath = folder.uri,
        folderRoot       = folderRoot,
        fingerprintType  = -1,
        downloadStrategy = DownloadStrategy.MANUAL   // local files, nothing to download
    )

    /**
     * Stores [books] in the entry of [root], which comes first when there is none. Books that are in the list already keep their rows, so
     * nothing about them or their files changes, except where the lists show them.
     *
     * @param seen the keys of all folders that were found
     * @param isUsersChoice the user adds the folder, and agreed to moving books into it. Otherwise only books that are in it, or in no entry, take part
     * @return the ID of the entry, or null when there was nothing for one
     */
    private suspend fun storeFolder(
        root: FolderNode, books: List<Book>, seen: Set<String>, tags: Map<String, AudioTags>, isUsersChoice: Boolean
    ): Pair<Long?, FolderScan> {
        val rootKey = FolderReader.documentKey(root.uri)
        val known = feeds.getFolderFeeds()
        val byKey = known.associateBy { it.folderKey }
        val owners = owners().toMutableMap()
        val removed = if (isUsersChoice) emptySet() else feeds.getRemovedBooks().toSet()
        fun hasNewFiles(book: Book) = book.files.any { FolderReader.documentKey(it.file.uri) !in owners }

        val entry = byKey[rootKey]
        val direct = books.firstOrNull { it.folder === root }
        val inside = books.filter { it.folder !== root }.map { it to FolderReader.documentKey(it.folder.uri) }.filter { (book, key) ->
            val feed = byKey[key]
            when {
                feed == null  -> key !in removed && hasNewFiles(book)
                isUsersChoice -> true
                else          -> feed.inFolder == entry?.id && !feed.isUpdateStopped
            }
        }
        if (entry == null && inside.isEmpty() && direct?.let(::hasNewFiles) != true) return null to FolderScan()

        val id = entry?.id ?: feeds.upsertFeed(entryOf(root, root.name, root.uri))
        feeds.setFolder(id, root.uri, root.uri, includesSubfolders = false)
        feeds.setPlaceInFolder(id, null, "")
        if (isUsersChoice) {
            if (entry == null) takePlaceOf(inside.mapNotNull { (_, key) -> byKey[key] }, id)
            // The entry of a folder below this one: its books go in this one, and it is only a level from now on, or a book when it has files itself
            val below = books.flatMap { AudioBooks.withParents(it.folder) }.distinct().associateBy { FolderReader.documentKey(it.uri) }
            for (old in known.filter { it.isBookFolder && it.id != id }) {
                val path = below[old.folderKey ?: continue]?.path?.joinToString("/") ?: continue
                feeds.moveBooks(from = old.id, to = id, path = path)
                feeds.setPlaceInFolder(old.id, id, path)
                if (episodes.getEpisodeIds(old.id).isEmpty()) feeds.deleteFeed(old)
            }
        }

        var scan = storeFiles(id, direct?.files.orEmpty(), tags, owners)
        for ((book, key) in inside) {
            val feed = byKey[key]
            val bookId = feed?.id ?: feeds.upsertFeed(entryOf(book.folder, book.title, root.uri))
            if (feed != null) feeds.setFolder(bookId, book.folder.uri, root.uri, feed.includesSubfolders)
            feeds.setPlaceInFolder(bookId, id, book.path)
            val one = storeFiles(bookId, book.files, tags, owners)
            scan = FolderScan(scan.added + one.added, scan.removed + one.removed, 0, scan.books + if (feed == null) 1 else 0)
        }
        // A folder that is there without audio has lost its files. One that is not there can come back, so nothing of it changes.
        val found = inside.map { it.second }.toSet()
        for (book in feeds.getBooksIn(id).filter { it.folderKey !in found && !it.isUpdateStopped }) {
            if (book.folderKey in seen) scan = scan.copy(removed = scan.removed + storeFiles(book.id, emptyList(), tags, owners).removed)
            else feeds.setFolderProblem(book.id, FolderUnavailableException.MISSING)
        }
        return id to scan
    }

    /** A new folder entry comes where the first of its books was, and in their category when they share one. */
    private suspend fun takePlaceOf(books: List<FeedEntity>, id: Long) {
        val shown = books.filter { it.inFolder == null }
        feeds.setPlace(id, shown.minOfOrNull { it.sortOrder } ?: return)
        val category = shown.map { it.primaryCategoryId }.distinct().singleOrNull() ?: return
        feeds.insertFeedCategoryRef(FeedCategoryCrossRef(id, category, isPrimary = true))
        feeds.updatePrimaryCategory(id, category)
    }

    /**
     * @param tags by address of the file: of those that are new, or of all files to read them again
     * @param owners which entry has which file now
     */
    private suspend fun storeFiles(feedId: Long, files: List<BookFile>, tags: Map<String, AudioTags>, owners: Map<String, Long>): FolderScan {
        val known = episodes.getEpisodesForFeedList(feedId).associateBy { FolderReader.documentKey(it.guid) }
        var added = 0
        var updated = 0
        for (found in files) {
            val file = found.file
            val key = FolderReader.documentKey(file.uri)
            val episode = known[key]
            if (episode == null) {
                if (key in owners) continue
                val tag = tags[file.uri] ?: AudioTags()
                episodes.upsertEpisode(EpisodeEntity(
                    feedId        = feedId,
                    guid          = file.uri,
                    url           = file.uri,
                    title         = tag.title.ifEmpty { file.name },
                    mimeType      = file.mimeType,
                    fileSizeBytes = file.size,
                    duration      = tag.durationMs,
                    pubDate       = file.modifiedAt,
                    author        = tag.artist,
                    downloadState = DownloadStateEnum.DOWNLOADED,
                    localFilePath = file.uri,
                    downloadedAt  = file.modifiedAt,
                    filePath      = found.path
                ))
                added++
                continue
            }
            if (episode.downloadState != DownloadStateEnum.DOWNLOADED) {   // the file is back
                episodes.updateDownloadState(episode.id, DownloadStateEnum.DOWNLOADED, file.uri)
                added++
            }
            if (episode.localFilePath != file.uri || episode.filePath != found.path) episodes.setFolderFile(episode.id, file.uri, found.path)
            // A tag that is missing keeps what is known
            val tag = tags[file.uri] ?: continue
            val title = tag.title.ifEmpty { episode.title }
            val artist = tag.artist.ifEmpty { episode.author }
            val durationMs = if (tag.durationMs > 0) tag.durationMs else episode.duration
            if (title != episode.title || artist != episode.author || durationMs != episode.duration) {
                episodes.updateTags(episode.id, title, artist, durationMs)
                updated++
            }
        }
        val present = files.map { FolderReader.documentKey(it.file.uri) }.toSet()
        val gone = known.filter { (key, episode) -> key !in present && episode.downloadState != DownloadStateEnum.DELETED }
        gone.values.forEach { episodes.markDownloadDeleted(it.id) }
        feeds.setFolderProblem(feedId, null)
        return FolderScan(added, gone.size, updated)
    }

    private val FeedEntity.folderKey: String? get() = virtualFeedFolderPath?.let(FolderReader::documentKey)

    companion object {
        /** For the user: "Books/Dune" for "content://.../tree/primary%3ABooks%2FDune". */
        fun folderPath(uri: String): String = Uri.decode(FolderReader.documentKey(uri).substringAfter('/')).substringAfter(':')

        fun folderName(uri: String): String = folderPath(uri).trimEnd('/').substringAfterLast('/').ifEmpty { "Local Folder" }
    }
}
