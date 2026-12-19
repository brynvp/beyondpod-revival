package mobi.beyondpod.revival.widget

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
class WidgetArtworkDecodeTest {

    private fun jpeg(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
    }

    private fun decodedSize(width: Int, height: Int) =
        WidgetArtwork.decode(jpeg(width, height))!!.let { it.width to it.height }

    @Test
    fun artworkIsShrunkToTheWidgetSize() {
        assertEquals(256 to 256, decodedSize(3000, 3000))
        assertEquals(256 to 128, decodedSize(2000, 1000))
        assertEquals(100 to 100, decodedSize(100, 100))
    }

    @Test
    fun somethingThatIsNotAnImageGivesNoArtwork() {
        assertNull(WidgetArtwork.decode("<html>Not found</html>".toByteArray()))
        assertNull(WidgetArtwork.decode(ByteArray(0)))
    }
}
