package com.wittrplayer.app.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import com.wittrplayer.app.data.repository.CategoryRepository
import com.wittrplayer.app.data.repository.CategoryRepositoryImpl
import com.wittrplayer.app.data.repository.DownloadRepository
import com.wittrplayer.app.service.DownloadJobs
import com.wittrplayer.app.service.DownloadKeeper
import com.wittrplayer.app.data.repository.DownloadRepositoryImpl
import com.wittrplayer.app.data.repository.EpisodeRepository
import com.wittrplayer.app.data.repository.EpisodeRepositoryImpl
import com.wittrplayer.app.data.repository.FeedRepository
import com.wittrplayer.app.data.repository.FeedRepositoryImpl
import com.wittrplayer.app.data.repository.PlaylistRepository
import com.wittrplayer.app.data.repository.PlaylistRepositoryImpl
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds
    @Singleton
    abstract fun bindFeedRepository(impl: FeedRepositoryImpl): FeedRepository

    @Binds
    @Singleton
    abstract fun bindEpisodeRepository(impl: EpisodeRepositoryImpl): EpisodeRepository

    @Binds
    @Singleton
    abstract fun bindDownloadRepository(impl: DownloadRepositoryImpl): DownloadRepository

    @Binds
    abstract fun bindDownloadKeeper(impl: DownloadJobs): DownloadKeeper

    @Binds
    @Singleton
    abstract fun bindCategoryRepository(impl: CategoryRepositoryImpl): CategoryRepository

    @Binds
    @Singleton
    abstract fun bindPlaylistRepository(impl: PlaylistRepositoryImpl): PlaylistRepository
}
