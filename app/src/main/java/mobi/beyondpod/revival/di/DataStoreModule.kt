package mobi.beyondpod.revival.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import mobi.beyondpod.revival.data.settings.SplitWifiOnlyMigration
import javax.inject.Singleton

/** Inject it where Hilt works. This is the same instance. */
internal val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(
    name = "beyondpod_settings",
    produceMigrations = { listOf(SplitWifiOnlyMigration) }
)

@Module
@InstallIn(SingletonComponent::class)
object DataStoreModule {

    @Provides
    @Singleton
    fun provideDataStore(@ApplicationContext context: Context): DataStore<Preferences> =
        context.settingsStore
}
