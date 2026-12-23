package com.wittrplayer.app.data.repository

import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.network.FeedUrl
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/** How fetching the podcasts of an import goes. It lasts until the user closes the summary, or the app ends. */
@Singleton
class ImportStatus @Inject constructor() {

    private val _progress = MutableStateFlow<ImportProgress?>(null)
    val progress: StateFlow<ImportProgress?> = _progress

    fun start(total: Int) { _progress.value = ImportProgress(total) }

    /**
     * Adds the result of one podcast.
     *
     * @param now the podcast after the update, or null when it was merged into another one
     * @param problem why it could not be loaded, or null when it was
     */
    fun add(before: FeedEntity, now: FeedEntity?, problem: String?) = _progress.update { it?.with(before, now, problem) }

    fun close() { _progress.value = null }
}

/** @param problems the podcasts that need attention, with the reason */
data class ImportProgress(
    val total: Int, val loaded: Int = 0, val moved: Int = 0, val merged: Int = 0, val problems: List<Problem> = emptyList()
) {
    data class Problem(val feedId: Long, val title: String, val reason: String)

    val done: Int get() = loaded + problems.size
    val isFinished: Boolean get() = done >= total

    fun with(before: FeedEntity, now: FeedEntity?, problem: String?): ImportProgress = when {
        problem != null                                  -> copy(problems = problems + Problem(before.id, before.title, problem))
        now == null                                      -> copy(loaded = loaded + 1, merged = merged + 1)
        FeedUrl.key(now.url) != FeedUrl.key(before.url)  -> copy(loaded = loaded + 1, moved = moved + 1)
        else                                             -> copy(loaded = loaded + 1)
    }

    /** One sentence for each thing there is to say. */
    val summary: List<String>
        get() = listOfNotNull(
            "Loaded: ${podcasts(loaded)}.",
            "Moved: ${podcasts(moved)}. The new address was saved.".takeIf { moved > 0 },
            "Already in your list under another address: ${podcasts(merged)}. Each is there once.".takeIf { merged > 0 },
            "Needs attention: ${podcasts(problems.size)}.".takeIf { problems.isNotEmpty() }
        )

    private fun podcasts(count: Int) = if (count == 1) "1 podcast" else "$count podcasts"
}
