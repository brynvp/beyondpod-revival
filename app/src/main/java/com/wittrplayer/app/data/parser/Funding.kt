package com.wittrplayer.app.data.parser

/**
 * The link with which a publisher asks for support (the `podcast:funding` tag of a feed), and the words for it.
 *
 * @param text the publisher's own wording, or null when the feed gives none
 */
data class Funding(val url: String, val text: String?) {

    /** What the button says. */
    val label: String get() = text ?: DEFAULT_LABEL

    companion object {
        const val DEFAULT_LABEL = "Support this show"

        /** The podcast namespace allows 128 characters. Longer wording is cut there. */
        const val MAX_TEXT = 128

        private val WEB = Regex("^https?://[^\\s/?#]+[^\\s]*$", RegexOption.IGNORE_CASE)

        /**
         * What a feed says, when it can be shown: only an http or https address, never one of another kind, which could open an app
         * or run a script. The wording is plain text on one line.
         */
        fun of(url: String?, text: String?): Funding? {
            val address = url.orEmpty().filterNot { it.isISOControl() }.trim()
            if (!WEB.matches(address)) return null
            val words = text.orEmpty().replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim()
            return Funding(address, words.takeIf { it.isNotEmpty() }?.let { if (it.length > MAX_TEXT) it.take(MAX_TEXT - 1).trimEnd() + "…" else it })
        }
    }
}
