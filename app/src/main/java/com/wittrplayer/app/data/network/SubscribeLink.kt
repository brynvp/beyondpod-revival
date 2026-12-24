package com.wittrplayer.app.data.network

/** What a link to a podcast stands for. [of] makes sense of what the user typed, tapped or shared. */
sealed interface SubscribeLink {

    /** The address of a feed. [addresses] are tried in order, because a podcast link does not say http or https. */
    data class Feed(val addresses: List<String>) : SubscribeLink

    /** A podcast in Apple's directory, which knows the address of its feed. */
    data class ApplePodcast(val id: Long) : SubscribeLink

    companion object {
        /** The schemes in the manifest, apart from http and https. */
        val PODCAST_SCHEMES = listOf("itpc", "pcast", "feed", "podcast", "rss")

        private val LINK = Regex("\\b(?:${PODCAST_SCHEMES.joinToString("|")}|https?):\\S+", RegexOption.IGNORE_CASE)
        private val SCHEME = Regex("^(?:${PODCAST_SCHEMES.joinToString("|")}):(?://)?", RegexOption.IGNORE_CASE)
        private val WEB = Regex("^(https?):?//(.+)$", RegexOption.IGNORE_CASE)   // "feed://https//..." comes from browsers
        private val APPLE = Regex("^(?:podcasts|itunes)\\.apple\\.com(?::\\d+)?/(?:[^?#]*/)?id(\\d{1,18})(?:[/?#].*)?$", RegexOption.IGNORE_CASE)
        private val SUBSCRIBE_ON_ANDROID = Regex("^(?:www\\.)?subscribeonandroid\\.com/(.+)$", RegexOption.IGNORE_CASE)

        /** The first link in [text], which can have other words around it, or null when there is none. */
        fun of(text: String): SubscribeLink? {
            val link = LINK.find(text)?.value?.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}', '>', '"', '\'') ?: return null
            val isPodcastLink = SCHEME.containsMatchIn(link)
            return ofAddress(link.replace(SCHEME, ""), hasScheme = !isPodcastLink)
        }

        /** The web address in a podcast list, which can be written as "feed://...". Anything else comes back as it is. */
        fun toWebAddress(address: String): String {
            val trimmed = address.trim()
            return if (!SCHEME.containsMatchIn(trimmed)) trimmed else (ofAddress(trimmed.replace(SCHEME, ""), hasScheme = false) as? Feed)?.addresses?.first() ?: trimmed
        }

        private fun ofAddress(address: String, hasScheme: Boolean): SubscribeLink? {
            val web = WEB.matchEntire(address)
            val rest = web?.groupValues?.get(2) ?: address.trimStart('/')
            if (rest.isEmpty() || (web == null && hasScheme)) return null
            APPLE.matchEntire(rest)?.let { return ApplePodcast(it.groupValues[1].toLong()) }
            SUBSCRIBE_ON_ANDROID.matchEntire(rest)?.let { return ofAddress(it.groupValues[1], hasScheme = false) }
            // https first: the address can hold a private token
            return Feed(if (web != null) listOf("${web.groupValues[1].lowercase()}://$rest") else listOf("https://$rest", "http://$rest"))
        }
    }
}
