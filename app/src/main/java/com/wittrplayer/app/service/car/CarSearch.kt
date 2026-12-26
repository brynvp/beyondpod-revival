package com.wittrplayer.app.service.car

/**
 * Finds what the driver asked for by voice ("play ...") among the names of the user's podcasts and the titles of their episodes.
 * Only in the library: nothing is looked up on the web, and nothing is subscribed to.
 */
object CarSearch {

    /** Words that say nothing about which podcast or episode is meant. */
    private val FILLERS = setOf("the", "a", "an", "podcast", "podcasts", "show", "episode", "episodes", "of", "from", "on", "in", "play", "listen", "to", "latest", "newest", "my")

    /** Lower case, "&" as "and", and nothing but letters and digits between single spaces. */
    fun normalise(text: String): String =
        text.lowercase().replace("&", " and ").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    /** The words of a request that can tell one title from another. All of them when nothing else is left. */
    fun words(query: String): List<String> {
        val all = normalise(query).split(' ').filter { it.isNotEmpty() }
        return all.filterNot { it in FILLERS }.ifEmpty { all }
    }

    /**
     * How well [title] fits [query]: 4 for the same words, 3 when it starts with them, 2 when it has them in that order, 1 when it has
     * all of them somewhere, 0 when a word is missing.
     */
    fun score(title: String, query: String): Int {
        val wanted = words(query)
        if (wanted.isEmpty()) return 0
        val name = words(title)
        val phrase = wanted.joinToString(" ")
        val whole = name.joinToString(" ")
        return when {
            whole == phrase                                   -> 4
            whole.startsWith("$phrase ")                      -> 3
            " $whole ".contains(" $phrase ")                  -> 2
            wanted.all { word -> name.any { it == word } }    -> 1
            else                                              -> 0
        }
    }

    /** The one of [titles] that fits [query] best, or null when none does. Of equals, the first in the list. */
    fun <T> best(candidates: List<T>, query: String, title: (T) -> String): T? =
        candidates.map { it to score(title(it), query) }.filter { it.second > 0 }.maxByOrNull { it.second }?.first

    /** The word of [query] to look for in the database: the longest one. */
    fun keyWord(query: String): String? = words(query).maxByOrNull { it.length }
}
