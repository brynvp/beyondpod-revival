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
 * On the first start, subscribes to Kermode & Mayo's Take as an ordinary podcast, which the user can remove like any
 * other. It is added once: never again after it was removed, and not at all when the library already has podcasts, as
 * after a restore. Without a connection it tries again at the next start.
 */
class StarterFeed @Inject constructor(
    private val feedRepository: FeedRepository,
    private val feedDao: FeedDao,
    private val dataStore: DataStore<Preferences>
) {
    suspend fun addOnFirstStart() {
        if (dataStore.data.first()[AppSettings.STARTER_FEED_DONE] == true) return
        if (feedDao.getAllFeedsList().isEmpty()) {
            feedRepository.subscribeToFeed(URL).onFailure {
                AppLog.w("WP.App", "The starter podcast could not be added, trying again at the next start", it)
                return
            }
        }
        dataStore.edit { it[AppSettings.STARTER_FEED_DONE] = true }
    }

    companion object {
        /** The public feed of Kermode & Mayo's Take. */
        const val URL = "https://feeds.megaphone.fm/kermodeandmayo"
    }
}
