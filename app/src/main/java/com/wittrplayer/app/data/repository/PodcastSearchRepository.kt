package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.network.USER_AGENT
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.time.Instant
import java.util.concurrent.TimeUnit
import javax.inject.Inject

data class PodcastSearchResult(
    val trackName: String,
    val artistName: String,
    val artworkUrl: String,
    val feedUrl: String,
    val description: String,
    /** The number in Apple's directory, 0 when it gives none. */
    val id: Long = 0L,
    val latestEpisode: LatestEpisode? = null
)

/** @param publishedAt null when the directory does not say */
data class LatestEpisode(val title: String, val publishedAt: Long?)

class PodcastSearchRepository @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val gson: Gson
) {
    suspend fun search(query: String): Result<List<PodcastSearchResult>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val encoded = URLEncoder.encode(query.trim(), "UTF-8")
                val url = searchUrl +
                        "?term=$encoded&media=podcast&entity=podcast&limit=20"
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                    .build()
                okHttpClient.newCall(request).execute().use { resp ->
                    check(resp.isSuccessful) { "HTTP ${resp.code}" }
                    val body = resp.body?.string() ?: error("Empty response")
                    val response = gson.fromJson(body, ItunesResponse::class.java)
                    response.results
                        .filter { !it.feedUrl.isNullOrBlank() }
                        .map { it.toDomain() }
                }
            }
        }

    /**
     * [results] with their latest episodes, which tell podcasts with the same name apart. One request for all. It only helps the user to
     * choose, so when it does not work or takes long, they come back without.
     */
    suspend fun withLatestEpisodes(results: List<PodcastSearchResult>): List<PodcastSearchResult> = withContext(Dispatchers.IO) {
        val ids = results.map { it.id }.filter { it > 0 }
        if (ids.isEmpty()) return@withContext results
        val latest = runCatching {
            val request = Request.Builder().url("$lookupUrl?id=${ids.joinToString(",")}&entity=podcastEpisode&limit=1")
                .header("User-Agent", USER_AGENT).build()
            okHttpClient.newBuilder().callTimeout(8, TimeUnit.SECONDS).build().newCall(request).execute().use { resp ->
                check(resp.isSuccessful) { "HTTP ${resp.code}" }
                gson.fromJson(resp.body.string(), ItunesResponse::class.java)?.results.orEmpty()
                    .filter { it.wrapperType == "podcastEpisode" && !it.trackName.isNullOrBlank() }
                    .groupBy { it.collectionId }
                    .mapValues { (_, episodes) ->
                        episodes.map { LatestEpisode(it.trackName!!, runCatching { Instant.parse(it.releaseDate).toEpochMilli() }.getOrNull()) }
                            .maxBy { it.publishedAt ?: 0L }
                    }
            }
        }.getOrDefault(emptyMap())
        results.map { it.copy(latestEpisode = latest[it.id]) }
    }

    /** The address of the feed of podcast [id] in Apple's directory. */
    suspend fun findFeedUrl(id: Long): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url("$lookupUrl?id=$id&entity=podcast").header("User-Agent", USER_AGENT).build()
            okHttpClient.newCall(request).execute().use { resp ->
                check(resp.isSuccessful) { "Apple Podcasts did not answer (HTTP ${resp.code})." }
                gson.fromJson(resp.body.string(), ItunesResponse::class.java)?.results?.firstNotNullOfOrNull { result ->
                    result.feedUrl?.takeIf { it.isNotBlank() }
                } ?: error("Apple Podcasts gives no feed for this podcast. It may only be available there.")
            }
        }
    }

    /** Tests ask a server of their own. */
    internal var lookupUrl = "https://itunes.apple.com/lookup"
    internal var searchUrl = "https://itunes.apple.com/search"

    // ── Internal Gson DTOs ────────────────────────────────────────────────────

    private data class ItunesResponse(
        @SerializedName("results") val results: List<ItunesResult> = emptyList()
    )

    private data class ItunesResult(
        @SerializedName("trackName")     val trackName: String?     = null,
        @SerializedName("artistName")    val artistName: String?    = null,
        @SerializedName("artworkUrl100") val artworkUrl100: String? = null,
        @SerializedName("feedUrl")       val feedUrl: String?       = null,
        @SerializedName("description")   val description: String?   = null,
        @SerializedName("wrapperType")   val wrapperType: String?   = null,
        @SerializedName("collectionId")  val collectionId: Long     = 0L,
        @SerializedName("releaseDate")   val releaseDate: String?   = null
    )

    private fun ItunesResult.toDomain() = PodcastSearchResult(
        trackName   = trackName.orEmpty(),
        artistName  = artistName.orEmpty(),
        artworkUrl  = artworkUrl100.orEmpty(),
        feedUrl     = feedUrl.orEmpty(),
        description = description.orEmpty(),
        id          = collectionId
    )
}
