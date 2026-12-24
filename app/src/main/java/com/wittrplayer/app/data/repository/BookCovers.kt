package com.wittrplayer.app.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.wittrplayer.app.data.local.dao.EpisodeDao
import com.wittrplayer.app.data.local.dao.FeedDao
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.service.logErrors
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The pictures of folders on the phone: an image in the folder, or else the artwork in one of its audio files. The app keeps a small copy
 * of its own, so lists scroll without opening the user's files, and the player and the notification show it like any other artwork.
 *
 * Only reads in the folder of the user.
 */
@Singleton
class BookCovers @Inject constructor(
    @ApplicationContext private val context: Context,
    private val feeds: FeedDao,
    private val episodes: EpisodeDao,
    private val reader: FolderReader
) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val lock = Mutex()
    private val copies = File(context.filesDir, "covers")

    /** Looks for the pictures that are missing, in the background. */
    fun load() { scope.launch { logErrors("WP.Folder", "Looking for covers") { loadMissing() } } }

    /** The user rescans [feed], so its picture and those of the books in it can have changed. */
    fun lookAgain(feed: FeedEntity) {
        scope.launch {
            logErrors("WP.Folder", "Looking for covers") {
                val names = (feeds.getBooksIn(feed.id) + feed).mapNotNull(::nameOf).toSet()
                lock.withLock { copies.listFiles().orEmpty().filter { it.name.substringBefore('-') in names }.forEach { it.delete() } }
                loadMissing()
            }
        }
    }

    suspend fun loadMissing() = withContext(Dispatchers.IO) {
        lock.withLock {
            copies.mkdirs()
            val now = System.currentTimeMillis()
            val all = feeds.getFolderFeeds()
            copies.listFiles { file -> file.name.endsWith(PARTIAL) }.orEmpty().forEach { it.delete() }   // the app was closed halfway
            val known = copies.listFiles().orEmpty().groupBy { it.name.substringBefore('-') }
            (known - all.mapNotNull(::nameOf).toSet()).values.flatten().forEach { it.delete() }
            for (feed in all) {
                ensureActive()
                val name = nameOf(feed) ?: continue
                val copy = known[name]?.firstOrNull { it.length() > 0 || now - it.lastModified() in 0 until LOOK_AGAIN_MS } ?: run {
                    known[name].orEmpty().forEach { it.delete() }
                    val picture = try { find(feed) } catch (_: FolderUnavailableException) {
                        // Later, when the folder is there. A picture from another phone is not here, so it goes
                        if (feed.imageUrl != null) feeds.setCover(feed.id, null)
                        continue
                    }
                    // An empty file says that there is none. The time makes a new picture a new address, or the old one would stay on screen
                    val partial = File(copies, "$name$PARTIAL").apply { outputStream().use { out -> picture?.compress(Bitmap.CompressFormat.JPEG, 85, out) } }
                    File(copies, "$name-$now").also { partial.renameTo(it) }
                }
                feeds.setCover(feed.id, if (copy.length() > 0) Uri.fromFile(copy).toString() else null)
            }
        }
    }

    private fun nameOf(feed: FeedEntity): String? = feed.virtualFeedFolderPath?.let { uri ->
        MessageDigest.getInstance("SHA-256").digest(FolderReader.documentKey(uri).toByteArray()).take(12).joinToString("") { "%02x".format(it) }
    }

    private suspend fun find(feed: FeedEntity): Bitmap? {
        val folder = feed.virtualFeedFolderPath ?: return null
        best(reader.list(folder))?.let { image ->
            try {
                context.contentResolver.openInputStream(Uri.parse(image.uri))?.use { input -> shrink(input.readBytes()) }?.let { return it }
            } catch (_: IOException) { /* then the artwork in the audio */ } catch (_: SecurityException) { }
        }
        val files = FeedSort.sort(episodes.getFolderSummaries(feed.id), FeedSort.of(feed)).mapNotNull { it.localFilePath }
        return files.take(FILES_TRIED).firstNotNullOfOrNull { embedded(Uri.parse(it)) }
    }

    private fun embedded(uri: Uri): Bitmap? {
        val retriever = MediaMetadataRetriever()   // not `use`, see AudioTags
        return try {
            retriever.setDataSource(context, uri)
            retriever.embeddedPicture?.let(::shrink)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    companion object {
        /** Sharp enough for the player, and 100 KB at most. */
        private const val SIZE_PX = 600
        private const val MAX_BYTES = 30L * 1024 * 1024
        private const val FILES_TRIED = 3
        private const val PARTIAL = "-partial"
        private const val LOOK_AGAIN_MS = 7 * 86_400_000L
        private val USUAL_NAMES = listOf("cover", "folder", "front", "album")

        /** The image in a folder that is most likely the cover. */
        fun best(files: List<FolderFile>): FolderFile? = files
            .filter { it.mimeType.startsWith("image/") && !it.name.startsWith(".") && it.size in 1..MAX_BYTES }
            .sortedBy { NaturalKey(it.name) }
            .minByOrNull { file ->
                val name = file.name.substringBeforeLast('.').lowercase()
                USUAL_NAMES.indexOf(name).takeIf { it >= 0 } ?: if (USUAL_NAMES.any { it in name }) USUAL_NAMES.size else USUAL_NAMES.size + 1
            }

        fun shrink(bytes: ByteArray): Bitmap? {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            if (options.outWidth <= 0 || options.outHeight <= 0) return null
            options.inJustDecodeBounds = false
            options.inSampleSize = 1
            while (maxOf(options.outWidth, options.outHeight) / (options.inSampleSize * 2) >= SIZE_PX) options.inSampleSize *= 2
            val picture = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
            val longest = maxOf(picture.width, picture.height)
            if (longest <= SIZE_PX) return picture
            return Bitmap.createScaledBitmap(picture, (picture.width * SIZE_PX / longest).coerceAtLeast(1), (picture.height * SIZE_PX / longest).coerceAtLeast(1), true)
        }
    }
}
