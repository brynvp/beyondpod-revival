package com.wittrplayer.app.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.wittrplayer.app.data.local.dao.FeedDao
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.service.AppLog
import kotlinx.coroutines.flow.first
import javax.inject.Inject

/**
 * After the welcome of the first start, subscribes to Kermode & Mayo's Take as an ordinary podcast, which the user can remove like any
 * other. It is added once: never again after it was removed, and not at all when the library already has podcasts, as
 * after a restore. Without a connection it tries again at the next start.
 */
class StarterFeed @Inject constructor(
    private val feedRepository: FeedRepository,
    private val feedDao: FeedDao,
    private val dataStore: DataStore<Preferences>
) {
    internal var url = URL

    /** Waits until the welcome is over, then does [addOnFirstStart]. */
    suspend fun addAfterWelcome(): Long? {
        dataStore.data.first { it[AppSettings.ONBOARDING_DONE] == true }
        return addOnFirstStart()
    }

    /**
     * Returns the ID of the podcast when it was added now. Not before the welcome is over: until then the app contacts no
     * server by itself, and a podcast list that the user imports there makes the starter podcast unnecessary.
     */
    suspend fun addOnFirstStart(): Long? {
        val settings = dataStore.data.first()
        if (settings[AppSettings.ONBOARDING_DONE] != true || settings[AppSettings.STARTER_FEED_DONE] == true) return null
        var added: Long? = null
        if (feedDao.getAllFeedsList().isEmpty()) {
            added = feedRepository.subscribeToFeed(url).getOrElse {
                AppLog.w("WP.App", "The starter podcast could not be added, trying again at the next start", it)
                return null
            }.id
        }
        dataStore.edit { it[AppSettings.STARTER_FEED_DONE] = true }
        return added
    }

    companion object {
        /** The public feed of Kermode & Mayo's Take. */
        const val URL = "https://feeds.megaphone.fm/kermodeandmayo"
    }
}
