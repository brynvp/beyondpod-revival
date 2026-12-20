package mobi.beyondpod.revival.data.repository

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Run this on Android 8 or 9 as well: closing a MediaMetadataRetriever works differently there. */
@RunWith(AndroidJUnit4::class)
class AudioTagsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = File(context.cacheDir, "tags-test.wav")

    @After
    fun deleteFile() { file.delete() }

    @Test
    fun readsTheLengthOfAFile() {
        file.writeBytes(silence(seconds = 2))
        assertEquals(AudioTags(durationMs = 2_000), AudioTags.read(context, Uri.fromFile(file)))
    }

    @Test
    fun aFileThatIsNoAudio_givesEmptyTags() {
        file.writeText("no audio")
        assertEquals(AudioTags(), AudioTags.read(context, Uri.fromFile(file)))
    }

    private fun silence(seconds: Int): ByteArray {
        val rate = 8_000
        val size = rate * 2 * seconds   // 16 bits, one channel
        return ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray())
            putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
            put("data".toByteArray()).putInt(size)
        }.array()
    }
}
