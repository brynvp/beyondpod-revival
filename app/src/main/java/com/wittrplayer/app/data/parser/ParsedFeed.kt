package com.wittrplayer.app.data.parser

/** Output of [FeedParser]. All fields are safe defaults; never null. */
data class ParsedFeed(
    val title: String = "",
    val description: String = "",
    val imageUrl: String? = null,
    val author: String = "",
    val website: String = "",
    val language: String = "",
    val newFeedUrl: String = "",     // where the feed says it has moved to (itunes:new-feed-url)
    val funding: Funding? = null,    // the publisher's link for support (podcast:funding), when it can be shown
    val episodes: List<ParsedEpisode> = emptyList()
)

data class ParsedEpisode(
    val title: String = "",
    val description: String = "",
    val guid: String = "",           // may equal url if feed omits <guid>
    val url: String = "",            // enclosure/audio URL
    val mimeType: String = "audio/mpeg",
    val fileSizeBytes: Long = 0L,
    val pubDate: Long = 0L,          // epoch millis
    val duration: Long = 0L,         // millis; 0 = unknown
    val imageUrl: String? = null,    // overrides feed image
    val author: String = "",
    val chapterUrl: String? = null,
    val transcriptUrl: String? = null,
    val link: String = ""            // web page of the episode, empty if the feed has none
)
