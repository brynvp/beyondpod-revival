package com.wittrplayer.app.service

import com.wittrplayer.app.data.repository.DownloadProgress.Stage
import java.util.concurrent.ConcurrentHashMap
import android.annotation.SuppressLint
import android.app.job.JobParameters
import android.app.job.JobService
import android.os.Build
import android.os.PowerManager
import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.getSystemService
import com.wittrplayer.app.data.repository.DownloadRunner
import com.wittrplayer.app.data.repository.LineStatus
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@EntryPoint
@InstallIn(SingletonComponent::class)
interface DownloadDependencies {
    val runner: DownloadRunner
    val jobs: DownloadJobs
    val notification: DownloadNotification
}

private fun android.content.Context.downloads() = EntryPointAccessors.fromApplication(applicationContext, DownloadDependencies::class.java)

/** After a job that found nothing to start, so a disagreement with Android about the network does not make a loop. */
private const val PAUSE_AFTER_IDLE_MS = 30_000L

/** Runs the downloads as a job of Android, see [DownloadJobs]. Not an `@AndroidEntryPoint`: see [canUseHilt]. */
class DownloadJobService : JobService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val work: MutableMap<Int, Job> = ConcurrentHashMap()

    override fun onStartJob(params: JobParameters): Boolean {
        val kind = DownloadJobs.Kind.of(params.jobId)
        if (kind == null || !canUseHilt) return false
        val downloads = downloads()
        if (kind.isForUser && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            setNotification(params, DownloadNotification.ID, downloads.notification.starting(), JOB_END_NOTIFICATION_POLICY_REMOVE)
        }
        downloads.jobs.active += kind
        // Where Android found no internet, this job would run on without an end
        val isUnproven = params.extras.getBoolean(EXTRA_IS_UNPROVEN)
        val isDone: (LineStatus) -> Boolean =
            if (kind.isForUser && !isUnproven) { line -> line.items.none { it.isManual && kind.isFor(it) } } else { line -> !line.isBusy }
        work[params.jobId] = scope.launch {
            logErrors(TAG, "Downloading in the job $kind") {
                downloads.notification.showWhile { downloads.runner.runUntil(isDone) }
            }
            downloads.jobs.active -= kind
            work -= params.jobId
            jobFinished(params, false)
            delay(300)   // Android would stop the job once more when it is planned again too soon
            // A job for the user also ran automatic downloads, which stopped with it. They go on at once.
            val wait = if (kind.isForUser && downloads.runner.line().any { !it.isManual && it.stage == Stage.WAITING }) 0 else PAUSE_AFTER_IDLE_MS
            logErrors(TAG, "Planning the next job") { downloads.jobs.update(wait) }
        }
        return true
    }

    /** Out of time, or the network went away. The downloads pause, and go on in the next job. */
    override fun onStopJob(params: JobParameters): Boolean {
        val kind = DownloadJobs.Kind.of(params.jobId) ?: return false
        val downloads = downloads()
        val job = work.remove(params.jobId)
        scope.launch {
            job?.cancelAndJoin()
            downloads.jobs.active -= kind
            logErrors(TAG, "Planning the next job") { downloads.jobs.update() }
        }
        // Only Android can start a job for the user again while the app is not on the screen. The others are planned anew,
        // because Android waits longer and longer with a job that it had to stop.
        return kind.isForUser
    }

    companion object {
        private const val TAG = "WP.DownloadJob"
        const val EXTRA_IS_UNPROVEN = "is_unproven"
    }
}

/**
 * Runs the downloads that the user asked for on Android 13 and older, where a service in the foreground has no time limit.
 * Android 14 and later use a job for the user instead, so the service never runs there and needs no type.
 */
class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var work: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("WakelockTimeout")   // held only while something downloads, and a stalled download ends after two minutes
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!canUseHilt) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val downloads = downloads()
        ServiceCompat.startForeground(this, DownloadNotification.ID, downloads.notification.starting(), 0)
        downloads.jobs.active += DownloadService::class
        val before = work
        work = scope.launch {
            before?.join()
            val wakeLock = getSystemService<PowerManager>()?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WittrPlayer:downloads")
            wakeLock?.acquire()
            try {
                logErrors("WP.DownloadService", "Downloading for the user") {
                    downloads.notification.showWhile { downloads.runner.runUntil { !it.isBusyForUser } }
                }
            } finally {
                wakeLock?.release()
            }
            downloads.jobs.active -= DownloadService::class
            stopSelf(startId)
            val wait = if (downloads.runner.line().any { !it.isManual && it.stage == Stage.WAITING }) 0 else PAUSE_AFTER_IDLE_MS
            logErrors("WP.DownloadService", "Planning the next job") { downloads.jobs.update(wait) }
        }
        return START_NOT_STICKY   // the job that waits as a safety net goes on
    }

    override fun onDestroy() {
        // Only when Android ends the service itself
        work?.takeIf { it.isActive && canUseHilt }?.let { running ->
            val downloads = downloads()
            running.cancel()
            downloads.jobs.active -= DownloadService::class
        }
    }
}
