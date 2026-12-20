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
     *
     * @param downloads the files of all downloaded episodes. Their folder can have the number of another feed, after two
     *                  feeds with the same address were merged into one. It stays for as long as one of them is there.
     */
    fun deleteOrphans(podcastsDir: File, knownFeedIds: Set<Long>, downloads: List<File>, changedBefore: Long): List<File> {
        val inUse = downloads.mapNotNull { it.parentFile?.name }.toSet()
        return podcastsDir.listFiles().orEmpty()
            .filter { it.isDirectory }
            .filter { folder -> folder.name.toLongOrNull().let { it != null && it !in knownFeedIds } }
            .filter { it.name !in inUse }
            .filter { it.lastModified() <= changedBefore }
            .filterNot { File(it, KEPT_MARKER).exists() }
            .filter { it.deleteRecursively() }
    }
}
