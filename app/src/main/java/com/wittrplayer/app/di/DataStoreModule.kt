package com.wittrplayer.app.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import com.wittrplayer.app.data.settings.OnboardingMigration
import com.wittrplayer.app.data.settings.SplitWifiOnlyMigration
import javax.inject.Singleton

/** Inject it where Hilt works. This is the same instance. */
internal val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(
    name = "wittrplayer_settings",
    produceMigrations = { listOf(OnboardingMigration, SplitWifiOnlyMigration) }
)

@Module
@InstallIn(SingletonComponent::class)
object DataStoreModule {

    @Provides
    @Singleton
    fun provideDataStore(@ApplicationContext context: Context): DataStore<Preferences> =
        context.settingsStore
}
