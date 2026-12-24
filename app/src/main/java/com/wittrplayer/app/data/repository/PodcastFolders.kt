package com.wittrplayer.app.data.repository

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

    /** The part of a file name that comes from the title of the episode. */
    private fun titlePart(title: String) = title.take(64).replace(Regex("[^A-Za-z0-9._\\- ]"), "_")

    /**
     * The name for the file of a download. The episode ID makes it unique: episodes of one podcast can have the same
     * title.
     */
    fun fileName(title: String, episodeId: Long, extension: String) = "${titlePart(title)}_$episodeId.$extension"

    /** The one in the address of the episode, when it looks like one. */
    fun extensionOf(url: String): String = url.trim().substringBefore('#').substringBefore('?').substringAfterLast('/').substringAfterLast('.', "").lowercase()
        .takeIf { it.length in 2..4 && it.all { c -> c in 'a'..'z' || c in '0'..'9' } && it.any { c -> c in 'a'..'z' } } ?: "mp3"

    /** As versions before 2026-12-25 did it, which looked for the last full stop in the whole address. Only to find their files. */
    fun earlierExtensionOf(url: String): String = url.trim().substringAfterLast('.').substringBefore('?').lowercase()
        .takeIf { it.length in 2..4 && it.all { c -> c.isLetter() } } ?: "mp3"

    /** A name from [fileName]. Android's DownloadManager, which older versions used, added a number to a name that existed. */
    private val FILE_NAME = Regex("""(.*)_(\d+)(-\d+)?\.[a-z0-9]{2,4}""")

    /**
     * The files that no episode may refer to any more, for example of a failed download, or of a duplicate episode that was
     * merged into another. Only files that the app named itself, last changed before [changedBefore]. Folders that were
     * kept on purpose are left out. Pass the result to [deleteOrphanFiles].
     */
    fun findOldFiles(podcastsDir: File, changedBefore: Long): List<File> =
        podcastsDir.listFiles().orEmpty()
            .filter { it.isDirectory && it.name.toLongOrNull() != null && !File(it, KEPT_MARKER).exists() }
            .flatMap { it.listFiles().orEmpty().toList() }
            .filter { it.isFile && it.lastModified() <= changedBefore && FILE_NAME.matches(it.name) }

    /**
     * Deletes those of [oldFiles] that nothing needs, and returns them. Read [use] from the database after
     * [findOldFiles], or a download that finishes in between is missing from it.
     */
    fun deleteOrphanFiles(oldFiles: List<File>, use: FilesInUse): List<File> {
        val downloads = use.downloads.map { it.inFolder }.toSet()
        val protectedTitles = use.protectedTitles.map(::titlePart).toSet()
        return oldFiles.filter { file ->
            val (title, episodeId) = FILE_NAME.matchEntire(file.name)!!.destructured
            file.parentFile?.name?.toLongOrNull() !in use.folderFeedIds &&
                file.inFolder !in downloads &&
                episodeId.toLongOrNull() !in use.busyEpisodeIds &&
                title !in protectedTitles
        }.filter { it.delete() }
    }

    /** The same file can have more than one path, so only the folder of the feed and the name count. */
    private val File.inFolder: String get() = "${parentFile?.name}/$name"
}

/**
 * What the files in the podcast folders are needed for.
 *
 * @param downloads       the files of all episodes
 * @param busyEpisodeIds  episodes that are protected, or that are being downloaded
 * @param protectedTitles the titles of protected episodes. The file of a merged duplicate has the ID of an episode that
 *                        is gone, but the same title. It may be the only copy.
 * @param folderFeedIds   folder feeds, whose files belong to the user
 */
class FilesInUse(
    val downloads: List<File>, val busyEpisodeIds: Set<Long>, val protectedTitles: List<String>, val folderFeedIds: Set<Long>
)
