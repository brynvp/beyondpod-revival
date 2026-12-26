package com.wittrplayer.app.data.network

import java.net.URI
import java.util.Locale

/**
 * Recognises the address of a paid or personal feed, which belongs to one listener. The app must not search for such a
 * podcast, because its title can hold a name, and must not swap the address for a public one.
 *
 * This is a guess from the address. It leans towards private: then the user only misses an offer.
 */
object PrivateFeed {

    /** Services that give each listener an address of their own. Their subdomains count too. */
    private val HOSTS = listOf(
        "supportingcast.fm", "access.acast.com", "patreon.com", "supercast.com", "supercast.tech", "memberful.com", "glow.fm",
        "memberfulcontent.com", "subscribers.transistor.fm", "private.transistor.fm", "passport.online", "hellosubscriber.com",
        "plus.acast.com", "api.substack.com"
    )

    private val WORDS = Regex("(^|[^a-z])(private|premium|member|members|subscriber|subscribers|patron|patrons|token|auth|secret|key|apikey|signature|sig)([^a-z]|$)")

    /**
     * A long part with letters and digits mixed looks like a key. A UUID or a database ID does not count: many hosts use
     * one for a public show.
     */
    private val KEY = Regex("(?=[^/]*\\d)(?=[^/]*[A-Za-z])[A-Za-z0-9_-]{24,}")
    private val SHOW_ID = Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}|(?<![A-Za-z0-9_-])[0-9a-f]{24}(?![A-Za-z0-9_-])")

    /** A private feed with an http address sends its key for everyone on the way to read. The user is told before subscribing. */
    fun isUnprotected(url: String): Boolean = url.trim().startsWith("http://", ignoreCase = true) && isPrivate(url)

    const val UNPROTECTED_WARNING = "This looks like a private podcast, and its address starts with http, not https. Its key is then " +
        "sent unprotected at every update, and others on the same network can read it. Ask the publisher for an https address if you can."

    fun isPrivate(url: String): Boolean {
        val uri = try { URI(url.trim()) } catch (_: Exception) { return true }
        val host = uri.host?.lowercase(Locale.ROOT) ?: return true
        if (uri.rawUserInfo != null) return true
        if (HOSTS.any { host == it || host.endsWith(".$it") }) return true
        val rest = uri.rawPath.orEmpty() + "?" + uri.rawQuery.orEmpty()
        return WORDS.containsMatchIn(rest.lowercase(Locale.ROOT)) || KEY.containsMatchIn(rest.replace(SHOW_ID, ""))
    }
}
