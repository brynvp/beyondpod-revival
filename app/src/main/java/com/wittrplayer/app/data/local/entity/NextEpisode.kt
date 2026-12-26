package com.wittrplayer.app.data.local.entity

/**
 * "After an episode, play": which episode of a podcast follows the one that has finished.
 *
 * @param stored the value in the database and in backups. It was a yes or no for "newer" at first, so 0 and 1 must keep their meaning.
 */
enum class NextEpisode(val stored: Int) {
    NEWER(1),
    OLDER(0),

    /** Down the list, as "Sort by" of the podcast puts it. */
    AS_SHOWN(2)
}
