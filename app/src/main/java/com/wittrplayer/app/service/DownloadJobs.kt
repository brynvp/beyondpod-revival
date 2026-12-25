package com.wittrplayer.app.service

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.PersistableBundle
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.wittrplayer.app.data.network.Connection
import com.wittrplayer.app.data.network.Networks
import com.wittrplayer.app.data.repository.DownloadRunner
import com.wittrplayer.app.data.repository.DownloadProgress.Stage
import com.wittrplayer.app.data.repository.LineItem
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Collections
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "WP.DownloadJobs"

/** Makes sure that Android runs the app for as long as there is something to download. */
interface DownloadKeeper {
    /** Call it whenever downloads were added, removed or changed. */
    suspend fun update()
}

/**
 * Which work of Android runs the downloads:
 *
 * | Work | For | Limits |
 * |---|---|---|
 * | [Kind.USER], [Kind.USER_WIFI] | what the user asks for, Android 14 and later | none in time, also while the phone sleeps. Only while the app is on the screen can it be started |
 * | [DownloadService] | the same up to Android 13 | none |
 * | [Kind.ANY], [Kind.WIFI] | automatic downloads, and as a safety net for all others | about ten minutes at a time, and fewer when the app is rarely used. They wait while the phone sleeps deeply |
 *
 * When Android ends one of them, the downloads pause, and the next one goes on where they were. Each kind comes twice, because
 * Android starts it for a kind of network: any, or unmetered for "Wi-Fi only".
 */
@Singleton
class DownloadJobs @Inject constructor(
    @ApplicationContext private val context: Context, private val runner: DownloadRunner, private val networks: Networks
) : DownloadKeeper {

    /** The IDs are far above those of WorkManager, which counts from 0. */
    enum class Kind(val jobId: Int, val isForUser: Boolean, val needsWifi: Boolean) {
        ANY(2_000_000_001, isForUser = false, needsWifi = false),
        WIFI(2_000_000_002, isForUser = false, needsWifi = true),
        USER(2_000_000_003, isForUser = true, needsWifi = false),
        USER_WIFI(2_000_000_004, isForUser = true, needsWifi = true);

        fun isFor(item: LineItem) = item.mayUseMobile != needsWifi && (item.isManual || !isForUser)

        companion object {
            fun of(jobId: Int): Kind? = entries.firstOrNull { it.jobId == jobId }
        }
    }

    private val lock = Mutex()
    private val scheduler get() = context.getSystemService(JobScheduler::class.java)

    /** What runs in this process now. Scheduling the same job again would stop it. */
    val active: MutableSet<Any> = Collections.synchronizedSet(mutableSetOf())

    /** When a job that waits may start, as far as this process knows. */
    private val startsAt = mutableMapOf<Kind, Long>()

    override suspend fun update() = update(notBefore = 0)

    /** @param notBefore the least delay in milliseconds, for a job that just ended because nothing could start */
    suspend fun update(notBefore: Long) = lock.withLock {
        val line = runner.line()
        for (kind in Kind.entries) {
            val items = line.filter(kind::isFor)
            when {
                kind in active -> Unit   // looks at the line itself, and calls this again at its end
                items.isEmpty() -> scheduler.cancel(kind.jobId)
                !kind.isForUser -> schedule(kind, maxOf(notBefore, delayOf(items)), isUnproven(items))
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && scheduler.getPendingJob(kind.jobId) == null ->
                    scheduleForUser(kind, isUnproven(items))
            }
        }
        val canStart = line.any { it.isManual && (it.stage == Stage.WAITING || !it.stage.isWaiting) }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE && canStart && DownloadService::class !in active) startService()
    }

    /** Until the first of [items] may be tried. Those that wait for a network are up to the job itself. */
    private fun delayOf(items: List<LineItem>): Long {
        val now = System.currentTimeMillis()
        return items.minOf { ((it.retryAt ?: 0) - now).coerceAtLeast(0) }
    }

    /** Android 8.0 and 8.1 cannot be told which network a job may use, so there a job waits for a network that Android has checked. */
    private fun isUnproven(items: List<LineItem>) =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && needsUnprovenNetwork(networks.hasInternet(), networks.connection(), items)

    /** The network that a job waits for. Android starts a job only on a network that it has checked, unless told otherwise. */
    private fun networkFor(kind: Kind, isUnproven: Boolean): NetworkRequest {
        val network = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        if (!isUnproven) network.addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        if (kind.needsWifi) network.addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        return network.build()
    }

    private fun schedule(kind: Kind, delay: Long, isUnproven: Boolean) {
        val now = System.currentTimeMillis()
        val waiting = scheduler.getPendingJob(kind.jobId)
        if (waiting != null && waiting.extras.getBoolean(DownloadJobService.EXTRA_IS_UNPROVEN) == isUnproven) {
            val remaining = startsAt[kind]?.let { it - now } ?: waiting.minLatencyMillis
            if (remaining <= delay + 1_000) return
        }
        val job = JobInfo.Builder(kind.jobId, ComponentName(context, DownloadJobService::class.java))
            .setPersisted(true)
        if (isUnproven && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            job.setRequiredNetwork(networkFor(kind, isUnproven = true))
            job.setExtras(PersistableBundle().apply { putBoolean(DownloadJobService.EXTRA_IS_UNPROVEN, true) })
        } else {
            job.setRequiredNetworkType(if (kind.needsWifi) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY)
        }
        if (delay > 0) job.setMinimumLatency(delay)
        val result = try {
            scheduler.schedule(job.build())
        } catch (e: RuntimeException) {   // too many jobs, for example. Whoever added a download must not fail for it
            AppLog.w(TAG, "Android refused the job $kind", e)
            return
        }
        if (result == JobScheduler.RESULT_SUCCESS) startsAt[kind] = now + delay
        else AppLog.w(TAG, "Android refused the job $kind")
    }

    /** Refused while the app is not on the screen. Then [Kind.ANY] or [Kind.WIFI] does it. */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun scheduleForUser(kind: Kind, isUnproven: Boolean) {
        val job = JobInfo.Builder(kind.jobId, ComponentName(context, DownloadJobService::class.java))
            .setUserInitiated(true)
            .setRequiredNetwork(networkFor(kind, isUnproven))
            .setExtras(PersistableBundle().apply { putBoolean(DownloadJobService.EXTRA_IS_UNPROVEN, isUnproven) })
            .build()
        val result = try {
            scheduler.schedule(job)
        } catch (e: RuntimeException) {
            AppLog.w(TAG, "Android refused the job $kind", e)
            JobScheduler.RESULT_FAILURE
        }
        AppLog.d(TAG, "job $kind ${if (result == JobScheduler.RESULT_SUCCESS) "is scheduled" else "is not possible now"}")
    }

    companion object {
        /**
         * Android cannot reach the internet on every network that works, and would never start a job there. So while a download
         * has not had its one try on such a network, the job does not wait for Android's check. After that it does, or the app
         * would be started again and again on a network that really has no internet.
         */
        fun needsUnprovenNetwork(hasInternet: Boolean, connection: Connection, items: List<LineItem>): Boolean =
            !hasInternet && connection != Connection.NONE && items.any { it.stage == Stage.WAITING }
    }

    /** Android 12 and 13 refuse this in the background. */
    private fun startService() {
        try {
            ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
        } catch (e: IllegalStateException) {
            AppLog.d(TAG, "no service from the background")
        }
    }
}
