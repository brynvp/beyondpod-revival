package com.wittrplayer.app.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetPictureTest {
    @Test
    fun `an episode without a picture shows the one of its podcast or folder`() {
        assertEquals("https://example.com/e.png", WidgetPicture.of("https://example.com/e.png", "https://example.com/feed.png"))
        assertEquals("https://example.com/feed.png", WidgetPicture.of(null, "https://example.com/feed.png"))
        assertEquals("file:///data/user/0/app/files/covers/7.jpg", WidgetPicture.of("", "file:///data/user/0/app/files/covers/7.jpg"))
        assertNull(WidgetPicture.of(null, null))
        assertNull(WidgetPicture.of(" ", ""))
    }
}
