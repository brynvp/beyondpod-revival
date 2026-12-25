package com.wittrplayer.app

import com.wittrplayer.app.ui.theme.ShownColours
import com.wittrplayer.app.data.network.USER_AGENT
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import okhttp3.OkHttpClient
import android.app.Application
import android.os.StrictMode
import android.util.Log
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import okio.Path.Companion.toOkioPath
import coil3.request.crossfade
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.wittrplayer.app.data.backup.BackupManager
import com.wittrplayer.app.data.backup.DownloadedFiles
import com.wittrplayer.app.data.backup.HiddenBackups
import com.wittrplayer.app.data.repository.BookCovers
import com.wittrplayer.app.data.repository.DownloadRepository
import com.wittrplayer.app.data.repository.PlaylistRepository
import com.wittrplayer.app.data.repository.OpmlImporter
import com.wittrplayer.app.data.repository.StarterFeed
import com.wittrplayer.app.service.AppLog
import com.wittrplayer.app.service.BackupScheduler
import com.wittrplayer.app.service.FeedUpdateScheduler
import com.wittrplayer.app.service.PlaybackCommandKey
import com.wittrplayer.app.service.PlaybackNotificationManager
import com.wittrplayer.app.service.logErrors
import javax.inject.Inject

private const val TAG = "WP.App"

/**
 * HiltWorkerFactory is injected here so that WorkManager uses it to build HiltWorker instances.
 * WorkManager's default auto-initialisation must be disabled in the manifest (see InitializationProvider).
 *
 * Implements [SingletonImageLoader.Factory] so Coil uses a shared image loader with a proper
 * disk cache — podcast artwork is fetched once and cached on-disk across sessions.
 */
@HiltAndroidApp
class WittrPlayerApp : Application(), Configuration.Provider, SingletonImageLoader.Factory {

    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var okHttpClient: dagger.Lazy<OkHttpClient>
    @Inject lateinit var notificationManager: PlaybackNotificationManager
    @Inject lateinit var playlistRepository: PlaylistRepository
    @Inject lateinit var downloadRepository: DownloadRepository
    @Inject lateinit var downloadedFiles: DownloadedFiles
    @Inject lateinit var starterFeed: StarterFeed
    @Inject lateinit var opmlImporter: dagger.Lazy<OpmlImporter>

    // Lazy: creating WorkManager reads workManagerConfiguration, which needs workerFactory injected first.
    @Inject lateinit var feedUpdateScheduler: dagger.Lazy<FeedUpdateScheduler>
    @Inject lateinit var covers: dagger.Lazy<BookCovers>
    @Inject lateinit var backupScheduler: dagger.Lazy<BackupScheduler>
    @Inject lateinit var backupManager: dagger.Lazy<BackupManager>
    @Inject lateinit var hiddenBackups: dagger.Lazy<HiddenBackups>

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .setMinimumLoggingLevel(if (BuildConfig.DEBUG) Log.INFO else Log.WARN)
            .build()

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) reportSlowWork()
        AppLog.redactMedia3()
        notificationManager.createNotificationChannels()
        CoroutineScope(Dispatchers.IO).launch {
            logErrors(TAG, "Reading the key for playback commands") { PlaybackCommandKey.get(this@WittrPlayerApp) }
            logErrors(TAG, "Reading the colours of the notifications") { ShownColours.read(this@WittrPlayerApp) }
        }
        // Ensure default Smart Playlists exist — idempotent, safe to call every launch.
        CoroutineScope(Dispatchers.IO).launch {
            logErrors(TAG, "Creating the default playlists") { playlistRepository.seedDefaultPlaylistsIfNeeded() }
            logErrors(TAG, "Adding the starter podcast") {
                // The periodic update can have run just before, and the next one is hours away
                starterFeed.addAfterWelcome()?.let { feedUpdateScheduler.get().startNewFeed(it, isManual = false) }
            }
        }
        CoroutineScope(Dispatchers.IO).launch {
            logErrors(TAG, "Checking the files of a restored database") {
                if (downloadedFiles.checkAfterSystemRestore()) backupManager.get().forgetFolderOfOtherPhone()
            }
            logErrors(TAG, "Going on with the downloads") { downloadRepository.continueDownloads() }
            logErrors(TAG, "Deleting an old safety backup") { backupManager.get().expireUndo() }
            logErrors(TAG, "Looking for hidden backups") { hiddenBackups.get().checkOnFirstStart() }
            logErrors(TAG, "Scheduling backups") { backupScheduler.get().schedule() }
        }
        // Start periodic feed updates on first launch. Keeps the existing schedule on every later launch.
        CoroutineScope(Dispatchers.IO).launch {
            logErrors(TAG, "Scheduling feed updates") { feedUpdateScheduler.get().ensureScheduled() }
            logErrors(TAG, "Going on with an import") { opmlImporter.get().continueImport() }
            covers.get().load()
        }
    }

    /** Logs, under the tag StrictMode, every read, write and request on the main thread, and files left open. */
    private fun reportSlowWork() {
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites().detectNetwork().detectCustomSlowCalls()
                .penaltyLog().build()
        )
        StrictMode.setVmPolicy(
            StrictMode.VmPolicy.Builder().detectLeakedClosableObjects().detectLeakedSqlLiteObjects()
                .detectLeakedRegistrationObjects().penaltyLog().build()
        )
    }

    /**
     * Coil singleton image loader — called once and reused for all [AsyncImage] calls.
     *
     * Memory cache: 20% of available RAM  (~40–80 MB on a modern phone)
     * Disk cache:   75 MB in the app's cache dir (cleared by system under storage pressure)
     * Crossfade:    150ms — smooth image appearance without feeling slow
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(context, 0.20)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("coil_image_cache").toOkioPath())
                    .maxSizeBytes(75 * 1024 * 1024L)
                    .build()
            }
            .crossfade(150)
            // Artwork is fetched as the app, like everything else. Some servers refuse a client without a name.
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = {
                    okHttpClient.get().newBuilder().addInterceptor { chain ->
                        chain.proceed(chain.request().newBuilder().header("User-Agent", USER_AGENT).build())
                    }.build()
                }))
            }
            .build()
}
