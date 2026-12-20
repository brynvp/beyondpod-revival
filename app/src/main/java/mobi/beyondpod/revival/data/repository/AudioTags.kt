package mobi.beyondpod.revival.data.repository

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri

/** What an audio file says about itself. Empty values when it says nothing or cannot be read. */
data class AudioTags(val title: String = "", val durationMs: Long = 0L, val artist: String = "") {
    companion object {
        fun read(context: Context, uri: Uri): AudioTags {
            // Not `use`: MediaMetadataRetriever is only AutoCloseable from Android 10, and before that the call throws.
            val retriever = MediaMetadataRetriever()
            return try {
                retriever.setDataSource(context, uri)
                fun tag(key: Int): String? = retriever.extractMetadata(key)
                AudioTags(
                    title      = tag(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty(),
                    durationMs = tag(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L,
                    artist     = tag(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                        ?: tag(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST).orEmpty()
                )
            } catch (_: Exception) {
                AudioTags()
            } finally {
                runCatching { retriever.release() }
            }
        }
    }
}
