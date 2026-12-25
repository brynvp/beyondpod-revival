package com.wittrplayer.app.data.local.entity

/**
 * What is wrong with a podcast itself, once that is certain enough to say. Trouble that can pass is never one of these: a
 * timeout, a busy server, an ad blocker or a missing connection only sets [FeedEntity.lastUpdateError]. FeedHealth decides.
 *
 * @param text what the user reads about it
 * @param label the same in a few words, for the list of podcasts
 */
enum class FeedProblem(val text: String, val label: String) {
    /** The server says that it is gone for good (410). */
    CLOSED("This podcast's feed has been closed by its publisher.", "Closed"),

    /** Nothing there (404), a web page instead of a feed, or no such server. */
    NOT_FOUND("Can't find this podcast at its address. It may have moved or ended.", "Not found"),

    /** The server sends the app on for good, to a feed that is another podcast. */
    MOVED("This podcast's address now leads to another podcast. It may have moved.", "May have moved"),

    /** 401 or 403. */
    REFUSED("This podcast's server refused access. It may need a subscription or a new private link.", "Access refused"),

    /** The feed loads, but has nothing that can be played. */
    NO_EPISODES("This feed has no episodes to play. The podcast may have ended or moved to a subscription service.", "No episodes")
}
