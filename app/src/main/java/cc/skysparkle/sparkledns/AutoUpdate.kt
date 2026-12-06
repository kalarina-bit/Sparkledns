package cc.skysparkle.sparkledns

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.util.Log
import java.util.concurrent.TimeUnit

enum class UpdateInterval(val days: Long) { OFF(0), DAILY(1), WEEKLY(7) }

// Downloads newer versions of the user's blocklists in the background. Uses the system
// JobScheduler, so the app needs no extra library and nothing runs while the conditions are not met.
object AutoUpdate {
    private const val JOB_ID = 4201

    // JobInfo.networkType is deprecated in favour of NetworkRequest, which needs API 28
    @Suppress("DEPRECATION")
    fun apply(context: Context) {
        val prefs = Prefs(context)
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        val interval = prefs.updateInterval
        if (interval == UpdateInterval.OFF) {
            scheduler.cancel(JOB_ID)
            return
        }
        val period = TimeUnit.DAYS.toMillis(interval.days)
        val network = if (prefs.updateWifiOnly) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY
        // Scheduling the same job again would start its period over, so an unchanged one is kept
        val existing = scheduler.getPendingJob(JOB_ID)
        if (existing != null && existing.intervalMillis == period && existing.networkType == network) return

        val job = JobInfo.Builder(JOB_ID, ComponentName(context, BlocklistUpdateJob::class.java))
            .setPeriodic(period)
            .setRequiredNetworkType(network)
            .setRequiresBatteryNotLow(true)
            .setPersisted(true)
            .build()
        try {
            scheduler.schedule(job)
        } catch (e: RuntimeException) {
            Log.w("SkysparkleDNS", "Cannot schedule blocklist updates", e)
        }
    }

    // Battery savers (OnePlus, Xiaomi and others, also on Android 16) can hold the job back for
    // days. Whenever the app runs anyway, at start and every few hours while protection is on,
    // overdue lists are updated right away, under the same conditions as the job.
    // Call off the main thread: the first call reads the saved lists.
    fun runIfDue(context: Context) {
        val prefs = Prefs(context)
        val interval = prefs.updateInterval
        if (interval == UpdateInterval.OFF) return
        Blocklist.ensureLoaded(context)
        val lists = Blocklist.lists.value.filter { it.enabled }
        if (lists.isEmpty()) return
        val oldest = lists.minOf { it.updated }
        if (System.currentTimeMillis() - oldest < TimeUnit.DAYS.toMillis(interval.days)) return
        // The app is outside its own tunnel, so this is the real network
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        if (cm.activeNetwork == null) return
        if (prefs.updateWifiOnly && cm.isActiveNetworkMetered) return
        val battery = context.getSystemService(BatteryManager::class.java)
        if (battery != null && !battery.isCharging && battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) in 0..15) return
        Log.i("SkysparkleDNS", "Blocklists are overdue, updating")
        Blocklist.updateAll(context)
    }
}

class BlocklistUpdateJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread({
            // A failed download is retried later with the system's back-off
            val retry = try {
                !Blocklist.updateAllNow(applicationContext)
            } catch (e: Exception) {
                Log.w("SkysparkleDNS", "Blocklist update failed", e)
                true
            } catch (e: OutOfMemoryError) {
                // Must not take the VPN down with it; retrying would only run out of memory again
                Log.e("SkysparkleDNS", "Blocklist update ran out of memory", e)
                false
            }
            jobFinished(params, retry)
        }, "blocklist-update").start()
        return true
    }

    // Downloads cannot be cut short halfway; the next run picks up where this one stopped
    override fun onStopJob(params: JobParameters): Boolean = true
}
