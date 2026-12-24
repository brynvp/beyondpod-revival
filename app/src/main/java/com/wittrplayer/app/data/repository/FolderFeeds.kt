package com.wittrplayer.app.data.repository

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.EpisodeEntity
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
enum class FolderChoice { SEPARATE_BOOKS, EVERYTHING_AS_ONE }

/**
 * What is in a folder that the user picked. Nothing is stored yet.
 *
 * @param earlierChoice what the user chose when they added this folder before, so they are not asked again
 */
class FolderPlan(val root: FolderNode, val files: List<FoundFile>, val earlierChoice: FolderChoice?) {
    val books: List<Book> = AudioBooks.separate(files)
    val folderCount: Int = files.map { it.folder }.distinct().size

    /** A single book, also one with its parts in subfolders, needs no question. */
    val needsChoice: Boolean = earlierChoice == null && books.any { it.folder !== root }
}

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
        val files = listAll(root, onProgress = onProgress)
        val key = FolderReader.documentKey(treeUri)
        val known = feeds.getFolderFeeds()
        FolderPlan(root, files, earlierChoice = when {
            known.any { it.includesSubfolders && it.folderKey == key }                  -> FolderChoice.EVERYTHING_AS_ONE
            known.any { feed -> feed.folderRoot?.let(FolderReader::documentKey) == key } -> FolderChoice.SEPARATE_BOOKS
            else -> null
        })
    }

    /**
     * Stores everything in one go, after the tags of all new files were read. Until then it can be cancelled, and nothing has changed.
     *
     * @param choice only for a plan that [FolderPlan.needsChoice]
     */
    suspend fun add(plan: FolderPlan, choice: FolderChoice? = null, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): FolderAdded =
        withContext(Dispatchers.IO) {
            val decided = choice ?: plan.earlierChoice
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

    /**
     * Compares an entry with its folder: a new audio file becomes an episode, and an episode whose file is gone is marked as
     * deleted, until the file comes back. When the folder cannot be read, the entry says why and nothing else changes.
     */
    suspend fun scan(feedId: Long, readTagsAgain: Boolean): FolderScan = withContext(Dispatchers.IO) {
        lock.withLock {
            val feed = feeds.getFeedById(feedId) ?: return@withLock FolderScan()
            val root = FolderNode(feed.virtualFeedFolderPath ?: return@withLock FolderScan(), feed.title)
            val files = try {
                AudioBooks.asOne(root, listAll(root, opens = { feed.includesSubfolders || AudioBooks.isPart(it.name) })).files
            } catch (e: FolderUnavailableException) {
                feeds.setFolderProblem(feedId, e.message)
                throw e
            }
            val tags = readTags(if (readTagsAgain) files else newFiles(files))
            withContext(NonCancellable) { db.withTransaction { storeFiles(feedId, files, tags) } }
        }
    }

    /**
     * Adds the books in subfolders that are new since the user added [roots] with separate books. A book that the user removed
     * from the list does not come back.
     *
     * @return how many
     */
    suspend fun addNewBooks(roots: Collection<String>): Int = withContext(Dispatchers.IO) {
        roots.distinctBy(FolderReader::documentKey).sumOf { uri ->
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
        root: FolderNode, opens: (FolderNode) -> Boolean = { true }, onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): List<FoundFile> {
        val job = currentCoroutineContext()
        return reader.listAll(root, opens) { folders, files ->
            job.ensureActive()
            onProgress(folders, files)
        }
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
                    existing.id, book.folder.uri, folderRoot ?: existing.folderRoot,
                    existing.includesSubfolders || choice == FolderChoice.EVERYTHING_AS_ONE
                )
                existing.id
            } else {
                val new = book.files.filter { FolderReader.documentKey(it.file.uri) !in owners }
                if (new.isEmpty()) continue
                newBooks++
                feeds.upsertFeed(FeedEntity(
                    url              = book.folder.uri,
                    title            = book.title.ifEmpty { "Local Folder" },
                    isVirtualFeed    = true,
                    virtualFeedFolderPath = book.folder.uri,
                    folderRoot       = folderRoot,
                    includesSubfolders = choice == FolderChoice.EVERYTHING_AS_ONE,
                    fingerprintType  = -1,
                    downloadStrategy = DownloadStrategy.MANUAL   // local files, nothing to download
                ))
            }
            ids += id
            // An entry for everything in a folder also has files that are not in this book
            val scan = if (existing?.includesSubfolders == true && choice != FolderChoice.EVERYTHING_AS_ONE) FolderScan()
            else storeFiles(id, book.files, tags)
            newFiles += scan.added
        }
        // Until 2026-12-24 a folder with audio only in subfolders got an entry without anything in it
        if (isUsersChoice && books.none { it.folder === root }) {
            known.firstOrNull { it.folderKey == FolderReader.documentKey(root.uri) && !it.includesSubfolders }
                ?.takeIf { episodes.getEpisodeIds(it.id).isEmpty() }?.let { feeds.deleteFeed(it) }
        }
        return FolderAdded(ids.distinct(), newBooks, newFiles)
    }

    /** @param tags by address of the file: of those that are new, or of all files to read them again */
    private suspend fun storeFiles(feedId: Long, files: List<BookFile>, tags: Map<String, AudioTags>): FolderScan {
        val known = episodes.getEpisodesForFeedList(feedId).associateBy { FolderReader.documentKey(it.guid) }
        val owners = owners()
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
