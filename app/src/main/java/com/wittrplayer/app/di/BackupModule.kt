package com.wittrplayer.app.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import com.wittrplayer.app.data.backup.RestoreAppState
import com.wittrplayer.app.data.backup.RunningApp

@Module
@InstallIn(SingletonComponent::class)
interface BackupModule {
    @Binds
    fun bindRestoreAppState(impl: RunningApp): RestoreAppState
}
