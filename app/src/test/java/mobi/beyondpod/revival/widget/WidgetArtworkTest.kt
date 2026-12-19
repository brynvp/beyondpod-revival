package mobi.beyondpod.revival.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetArtworkTest {

    @Test
    fun `large artwork is sampled down, but not below the size the widget needs`() {
        assertEquals(8, WidgetArtwork.sampleSize(3000, 3000))   // 375 px
        assertEquals(4, WidgetArtwork.sampleSize(1400, 1400))   // 350 px
        assertEquals(8, WidgetArtwork.sampleSize(3000, 10))
        assertEquals(1, WidgetArtwork.sampleSize(256, 256))
        assertEquals(1, WidgetArtwork.sampleSize(1, 1))
    }
}
