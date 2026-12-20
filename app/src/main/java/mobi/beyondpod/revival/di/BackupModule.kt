package mobi.beyondpod.revival.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import mobi.beyondpod.revival.data.backup.RestoreAppState
import mobi.beyondpod.revival.data.backup.RunningApp

@Module
@InstallIn(SingletonComponent::class)
interface BackupModule {
    @Binds
    fun bindRestoreAppState(impl: RunningApp): RestoreAppState
}
