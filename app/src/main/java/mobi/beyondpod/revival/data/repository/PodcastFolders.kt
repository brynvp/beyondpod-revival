package mobi.beyondpod.revival.data.repository

import java.io.File
import java.io.IOException

/**
 * The folders `podcasts/{feedId}/` with downloaded files. After unsubscribing, the database no longer knows a folder,
 * so a folder whose files the user chose to keep holds a marker file. Plain Java file access, so it can be unit tested.
 */
object PodcastFolders {

    private const val KEPT_MARKER = ".kept"

    /**
     * Marks the folders of [files] as kept on purpose. Call it before the feed is removed from the database.
     * Throws when a marker cannot be written, because [deleteOrphans] would delete the files later.
     */
    @Throws(IOException::class)
    fun keep(files: List<File>) {
        files.filter { it.exists() }.mapNotNull { it.parentFile }.distinct().forEach { folder ->
            val marker = File(folder, KEPT_MARKER)
            if (!marker.createNewFile() && !marker.exists()) throw IOException("Cannot mark $folder as kept")
        }
    }

    /**
     * Deletes the folders in [podcastsDir] that belong to no known feed and returns them. Left alone are folders that
     * were kept on purpose, folders changed after [changedBefore], and anything the app did not name after a feed.
     */
    fun deleteOrphans(podcastsDir: File, knownFeedIds: Set<Long>, changedBefore: Long): List<File> =
        podcastsDir.listFiles().orEmpty()
            .filter { it.isDirectory }
            .filter { folder -> folder.name.toLongOrNull().let { it != null && it !in knownFeedIds } }
            .filter { it.lastModified() <= changedBefore }
            .filterNot { File(it, KEPT_MARKER).exists() }
            .filter { it.deleteRecursively() }
}
