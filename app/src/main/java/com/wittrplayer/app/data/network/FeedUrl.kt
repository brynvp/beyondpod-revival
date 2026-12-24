package com.wittrplayer.app.data.network

import java.util.Locale

/**
 * Says whether two addresses are the same feed. The database keeps [key] next to each feed address and allows it once.
 *
 * Only differences that never matter are ignored. Parameters, capitals in the path and "www." can matter, so those are
 * kept: showing one podcast twice is better than mixing up two.
 */
object FeedUrl {

    /** Only the server of an address, for texts: the rest can hold the key of a private feed. */
    fun host(url: String): String = WEB_ADDRESS.matchEntire(url.trim().replace(PODCAST_LINK, "http://"))?.groupValues?.get(2)?.substringAfterLast('@') ?: "Podcast without a name"

    private val PODCAST_LINK = Regex("^(?:${SubscribeLink.PODCAST_SCHEMES.joinToString("|")})://", RegexOption.IGNORE_CASE)
    private val WEB_ADDRESS = Regex("^(?:feed:)?(https?)://([^/?#]+)([^?#]*)(\\?[^#]*)?.*$", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    /**
     * The address without its scheme, default port, fragment and closing slash, and with the host in small letters.
     * A folder on the device has no web address and is returned as it is.
     */
    fun key(url: String): String {
        val trimmed = url.trim()
        val match = WEB_ADDRESS.matchEntire(trimmed.replace(PODCAST_LINK, "http://")) ?: return trimmed
        val (scheme, authority, path, query) = match.destructured
        val login = authority.substringBeforeLast('@', "")
        val defaultPort = if (scheme.equals("https", ignoreCase = true)) ":443" else ":80"
        val host = authority.substringAfterLast('@').lowercase(Locale.ROOT).removeSuffix(defaultPort).removeSuffix(".")
        return buildString {
            append("//")
            if (login.isNotEmpty()) append(login).append('@')
            append(host).append(path.trimEnd('/'))
            if (query.length > 1) append(query)
        }
    }
}
