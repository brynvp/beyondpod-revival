package com.wittrplayer.app.cast

/** What a Cast device can play and how to describe it. The device downloads the episode itself, so it needs its web address. */
object CastMedia {

    fun canCast(url: String): Boolean = url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)

    /** The content type for the receiver: the one in the feed, unless that is clearly no media type. */
    fun contentType(declared: String, url: String): String {
        val type = declared.substringBefore(';').trim().lowercase()
        return ALIASES[type]
            ?: type.takeIf { it.startsWith("audio/") || it.startsWith("video/") }
            ?: BY_EXTENSION[url.substringBefore('?').substringBefore('#').substringAfterLast('.').lowercase()]
            ?: "audio/mpeg"
    }

    private val ALIASES = mapOf(
        "audio/mp3" to "audio/mpeg", "audio/mpeg3" to "audio/mpeg", "audio/x-mp3" to "audio/mpeg",
        "audio/x-mpeg" to "audio/mpeg", "audio/mpg" to "audio/mpeg",
        "audio/m4a" to "audio/mp4", "audio/x-m4a" to "audio/mp4", "audio/mpeg4" to "audio/mp4",
        "video/x-m4v" to "video/mp4"
    )
    private val BY_EXTENSION = mapOf(
        "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "aac" to "audio/aac", "ogg" to "audio/ogg", "opus" to "audio/ogg",
        "wav" to "audio/wav", "flac" to "audio/flac", "mp4" to "video/mp4", "m4v" to "video/mp4"
    )
}
