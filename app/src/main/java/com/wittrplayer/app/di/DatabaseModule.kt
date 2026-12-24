package com.wittrplayer.app.di

import android.app.Application
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.dao.CategoryDao
import com.wittrplayer.app.data.local.dao.EpisodeDao
import com.wittrplayer.app.data.local.dao.FeedDao
import com.wittrplayer.app.data.local.dao.ImportDao
import com.wittrplayer.app.data.local.dao.ManualPlaylistDao
import com.wittrplayer.app.data.local.dao.QueueSnapshotDao
import com.wittrplayer.app.data.local.dao.SmartPlaylistDao
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(app: Application): WittrPlayerDatabase =
        WittrPlayerDatabase.build(app)

    @Provides
    fun provideFeedDao(db: WittrPlayerDatabase): FeedDao = db.feedDao()

    @Provides
    fun provideEpisodeDao(db: WittrPlayerDatabase): EpisodeDao = db.episodeDao()

    @Provides
    fun provideCategoryDao(db: WittrPlayerDatabase): CategoryDao = db.categoryDao()

    @Provides
    fun provideSmartPlaylistDao(db: WittrPlayerDatabase): SmartPlaylistDao = db.smartPlaylistDao()

    @Provides
    fun provideQueueSnapshotDao(db: WittrPlayerDatabase): QueueSnapshotDao = db.queueSnapshotDao()

    @Provides
    fun provideManualPlaylistDao(db: WittrPlayerDatabase): ManualPlaylistDao = db.manualPlaylistDao()

    @Provides
    fun provideImportDao(db: WittrPlayerDatabase): ImportDao = db.importDao()
}
