package com.wittrplayer.app.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CastMediaTest {

    @Test
    fun onlyWebAddressesCanBeCast() {
        assertTrue(CastMedia.canCast("https://example.com/1.mp3"))
        assertTrue(CastMedia.canCast("HTTP://example.com/1.mp3"))
        assertFalse(CastMedia.canCast("content://com.android.externalstorage/1.mp3"))
        assertFalse(CastMedia.canCast("/storage/emulated/0/1.mp3"))
    }

    @Test
    fun contentTypeComesFromTheFeed() {
        assertEquals("audio/mpeg", CastMedia.contentType("audio/mpeg", "https://example.com/1"))
        assertEquals("audio/mp4", CastMedia.contentType("audio/x-m4a", "https://example.com/1.m4a"))
        assertEquals("video/mp4", CastMedia.contentType("video/mp4; codecs=avc1", "https://example.com/1"))
    }

    @Test
    fun otherwiseFromTheFileNameAndElseMp3() {
        assertEquals("audio/mp4", CastMedia.contentType("application/octet-stream", "https://example.com/1.M4A?token=a.b"))
        assertEquals("audio/mpeg", CastMedia.contentType("", "https://example.com/play"))
    }
}
