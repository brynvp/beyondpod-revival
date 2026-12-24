package com.wittrplayer.app.di

import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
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
    // A settings file that cannot be read any more (the phone was full while it was written, for example) would end the
    // app at every start. The settings then go back to their defaults, and the podcasts stay.
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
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
