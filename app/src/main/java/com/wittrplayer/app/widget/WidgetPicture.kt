package com.wittrplayer.app.widget

/** Which picture a widget shows for an episode. */
object WidgetPicture {
    /**
     * The picture of the episode, or else of its podcast. For a folder of the user that is the cover that the app made (BookCovers),
     * which [WidgetArtwork] reads from the phone.
     */
    fun of(episodeImage: String?, feedImage: String?): String? = episodeImage?.takeIf { it.isNotBlank() } ?: feedImage?.takeIf { it.isNotBlank() }
}
