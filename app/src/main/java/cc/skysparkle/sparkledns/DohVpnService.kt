package cc.skysparkle.sparkledns

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.graphics.drawable.Icon
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

private const val TUN_ADDRESS = "10.111.222.1"
private const val DNS_ADDRESS = "10.111.222.2"
private const val MTU = 4096
private const val WORKERS = 16
private const val TAG = "SkysparkleDNS"
private const val CHANNEL_ID = "vpn_status"
private const val NOTIFICATION_ID = 1
// Separate channel with normal importance: losing protection must not go unnoticed
private const val ALERT_CHANNEL_ID = "vpn_alerts"
private const val ALERT_NOTIFICATION_ID = 2
private const val MAX_BAD_PACKETS = 100
private const val READER_JOIN_MS = 1000L

// Android's resolver retries after 5 s, so an older lookup no longer has anyone waiting for it
private const val QUEUE_TIMEOUT_MS = 5000L
// Overdue blocklists: first look shortly after connecting, then every few hours
private const val FIRST_UPDATE_CHECK_MS = 60_000L
private const val UPDATE_CHECK_MS = 3 * 60 * 60 * 1000L

// Closing TLS connections writes to the network, so sessions release their DoH client here
// rather than on the main thread, where the service stops them
private val closer = Executors.newSingleThreadExecutor { r -> Thread(r, "doh-close").apply { isDaemon = true } }

// Local VPN that routes only the fake DNS address into the tunnel; all other traffic is untouched
class DohVpnService : VpnService() {

    companion object {
        const val ACTION_START = "cc.skysparkle.sparkledns.START"
        const val ACTION_STOP = "cc.skysparkle.sparkledns.STOP"
        const val ACTION_PAUSE = "cc.skysparkle.sparkledns.PAUSE"
        const val ACTION_RESUME = "cc.skysparkle.sparkledns.RESUME"

        // Provider the tunnel is actually using, null when disconnected
        private val _active = MutableStateFlow<DohProvider?>(null)
        val active: StateFlow<DohProvider?> = _active

        // Apps that bypass the tunnel in the running session
        private val _activeExcluded = MutableStateFlow<Set<String>>(emptySet())
        val activeExcluded: StateFlow<Set<String>> = _activeExcluded

        // The backup server while it answers instead of the main one, otherwise null
        private val _standIn = MutableStateFlow<DohProvider?>(null)
        val standIn: StateFlow<DohProvider?> = _standIn
    }

    private var session: Session? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    // While protection is on the process lives for days: overdue blocklists are caught here even
    // when the system keeps holding back the update job
    private val updateCheck = object : Runnable {
        override fun run() {
            val app = applicationContext
            Thread({ runCatching { AutoUpdate.runIfDue(app) } }, "blocklist-due").start()
            mainHandler.postDelayed(this, UPDATE_CHECK_MS)
        }
    }

    // Follows the break from blocking: the notification says until when, and the break ends on time
    private var pauseWatcher: Job? = null
    private val scope = MainScope()
    private val endPause = object : Runnable {
        override fun run() {
            // The handler's clock stands still while the device sleeps, the break does not
            val left = Pause.remaining()
            if (left > 0) mainHandler.postDelayed(this, left) else Pause.stop()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSession()
                stopSelf()
                return START_NOT_STICKY
            }
            // Buttons of the notification
            ACTION_PAUSE, ACTION_RESUME -> {
                if (session == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (intent.action == ACTION_PAUSE) Pause.start(Pause.Minutes.first()) else Pause.stop()
                return START_STICKY
            }
        }
        // Explicit start, always-on VPN (android.net.VpnService) or a sticky restart (null intent)
        try {
            startSession()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start VPN", e)
            stopSession()
            stopSelf()
            return START_NOT_STICKY
        }
        return if (session != null) START_STICKY else START_NOT_STICKY
    }

    override fun onRevoke() {
        stopSession()
        stopSelf()
    }

    override fun onDestroy() {
        stopSession()
        scope.cancel()
        StatsStore.flush()
        super.onDestroy()
    }

    private fun startSession() {
        // Always-on VPN and start on boot come here without the app being opened
        if (!Store.allows(this)) {
            stopSession()
            showAlert(R.string.alert_bad_url_title, R.string.store_alert)
            stopSelf()
            return
        }
        val prefs = Prefs(this)
        val provider = prefs.resolve()
        val excluded = prefs.excludedApps
        val backup = prefs.resolveBackup()

        // The app checks the address before connecting, but always-on VPN and a restart by the
        // system start the service directly. A tunnel with a broken URL would fail every lookup.
        if (provider.url.toHttpUrlOrNull()?.isHttps != true) {
            Log.e(TAG, "Server address is not a valid HTTPS URL, not starting")
            stopSession()
            showAlert(
                R.string.alert_bad_url_title,
                if (provider.id == Providers.DEFAULT_ID) R.string.alert_no_key_text else R.string.alert_bad_url_text,
            )
            stopSelf()
            return
        }

        val builder = Builder()
            .setSession(provider.displayName(this))
            .addAddress(TUN_ADDRESS, 32)
            .addRoute(DNS_ADDRESS, 32)
            .addDnsServer(DNS_ADDRESS)
            .setMtu(MTU)
            .setBlocking(true)
            // Without this Android blocks every family the tunnel has no address for, i.e. all IPv6
            // traffic of all apps, and stops asking for AAAA records
            .allowFamily(OsConstants.AF_INET)
            .allowFamily(OsConstants.AF_INET6)
        // The app itself bypasses the VPN so it can resolve and reach the DoH server
        runCatching { builder.addDisallowedApplication(packageName) }
            .onFailure { Log.e(TAG, "Cannot exclude the app itself from the VPN", it) }
        // Apps uninstalled since they were picked are simply skipped
        excluded.forEach { app ->
            runCatching { builder.addDisallowedApplication(app) }.onFailure { Log.i(TAG, "Not excluding $app: $it") }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)

        // The new interface replaces the old one in place, so DNS never leaks during a server switch
        val tun = runCatching { builder.establish() }.onFailure { Log.e(TAG, "Cannot establish the VPN", it) }.getOrNull()
        val previous = session
        if (tun == null) {
            stopSession()
            stopSelf()
            return
        }
        AppFirewall.load(this)
        AppFirewall.startWatching(this)
        val next = try {
            Session(
                tun = tun,
                doh = DohClient(this, provider),
                backup = backup?.let { DohClient(this, it) },
                connectivity = getSystemService(ConnectivityManager::class.java),
                onFailure = ::onSessionFailed,
                onSwitch = { standsIn -> _standIn.value = if (standsIn) backup else null },
            )
        } catch (e: IOException) {
            // A tunnel nobody reads would swallow every DNS lookup on the device
            runCatching { tun.close() }
            throw e
        }
        session = next.also { it.start() }
        runCatching { previous?.stop() }

        _standIn.value = null
        _active.value = provider
        _activeExcluded.value = excluded
        mainHandler.removeCallbacks(updateCheck)
        mainHandler.postDelayed(updateCheck, FIRST_UPDATE_CHECK_MS)
        pauseWatcher?.cancel()
        pauseWatcher = scope.launch {
            Pause.until.collect {
                mainHandler.removeCallbacks(endPause)
                if (Pause.isActive()) mainHandler.postDelayed(endPause, Pause.remaining())
                showNotification(provider)
                DnsTileService.refresh(this@DohVpnService)
            }
        }
        getSystemService(NotificationManager::class.java)?.cancel(ALERT_NOTIFICATION_ID)

        // With "Block connections without VPN" the app, excluded from its own tunnel, cannot reach
        // the DoH server, so every lookup would fail
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && isLockdownEnabled) {
            Log.w(TAG, "Lockdown mode is on, the DoH server is not reachable")
            showAlert(R.string.alert_lockdown_title, R.string.alert_lockdown_text)
        }
    }

    private fun stopSession() {
        mainHandler.removeCallbacks(updateCheck)
        mainHandler.removeCallbacks(endPause)
        pauseWatcher?.cancel()
        pauseWatcher = null
        Pause.stop()
        runCatching { session?.stop() }
        AppFirewall.stopWatching(this)
        session = null
        _active.value = null
        _activeExcluded.value = emptySet()
        _standIn.value = null
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
        DnsTileService.refresh(this)
    }

    // The tunnel reader died while the session should be running. Dropping the VPN lets Android
    // fall back to normal DNS instead of sending every lookup on the device into a dead tunnel.
    private fun onSessionFailed(failed: Session) {
        mainHandler.post {
            if (session !== failed) return@post
            Log.e(TAG, "Tunnel stopped working, disconnecting")
            stopSession()
            // DNS goes unencrypted from here on; the user has to know
            showAlert(R.string.alert_stopped_title, R.string.alert_stopped_text)
            stopSelf()
        }
    }

    private fun showAlert(titleRes: Int, textRes: Int) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(ALERT_CHANNEL_ID, getString(R.string.alert_channel), NotificationManager.IMPORTANCE_DEFAULT)
        )
        val openApp = PendingIntent.getActivity(
            this, 2,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val text = getString(textRes)
        val notification = Notification.Builder(this, ALERT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(titleRes))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(ALERT_NOTIFICATION_ID, notification) }
    }

    private fun showNotification(provider: DohProvider) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW)
        )

        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        fun button(request: Int, title: String, action: String) = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_notification),
            title,
            PendingIntent.getService(
                this, request,
                Intent(this, DohVpnService::class.java).setAction(action),
                PendingIntent.FLAG_IMMUTABLE,
            ),
        ).build()

        val paused = Pause.isActive()
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(getColor(R.color.notification))
            // One line: the server, or the end of the break; the buttons are under the expand arrow
            .setContentTitle(
                if (paused) getString(R.string.paused_until, Pause.endTime(this))
                else getString(R.string.notif_title, provider.displayName(this))
            )
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp)
            .setOngoing(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .addAction(
                if (paused) button(3, getString(R.string.resume), ACTION_RESUME)
                else button(4, getString(R.string.pause_short), ACTION_PAUSE)
            )
            .addAction(button(1, getString(R.string.disconnect), ACTION_STOP))
            .build()

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            // Started from the background (e.g. always-on VPN): keep running with a plain notification
            Log.w(TAG, "startForeground not allowed", e)
            runCatching { manager.notify(NOTIFICATION_ID, notification) }
        }
    }
}

private class Session(
    private val tun: ParcelFileDescriptor,
    private val doh: DohClient,
    private val backup: DohClient?,
    private val connectivity: ConnectivityManager?,
    private val onFailure: (Session) -> Unit,
    private val onSwitch: (Boolean) -> Unit,
) {
    private val alive = AtomicBoolean(true)
    private val pool = Executors.newFixedThreadPool(WORKERS)
    private val cache = DnsCache()

    // Lookups at the main server run here when a backup server may have to take over
    private val mainPool = lazy { Executors.newCachedThreadPool { r -> Thread(r, "doh-main").apply { isDaemon = true } } }
    private val failover = backup?.let { Failover(doh::query, it::query, mainPool.value, onSwitch = { on -> if (alive.get()) onSwitch(on) }) }
    private val output = FileOutputStream(tun.fileDescriptor)

    // stop() closes the write end, which wakes the reader at once. Otherwise the reader would have
    // to wake up on a timer to notice that the session ended, also while the device sleeps.
    private val wakeup = ParcelFileDescriptor.createPipe()
    private val reader = Thread(::readLoop, "tun-reader")

    fun start() = reader.start()

    fun stop() {
        if (!alive.getAndSet(false)) return
        pool.shutdownNow()
        if (mainPool.isInitialized()) mainPool.value.shutdownNow()
        runCatching { wakeup[1].close() }
        // The pipe wakes the reader at once; let it leave before its descriptor is closed and
        // possibly reused by something else
        if (Thread.currentThread() !== reader) runCatching { reader.join(READER_JOIN_MS) }
        runCatching { tun.close() }
        closer.execute {
            try {
                doh.shutdown()
                backup?.shutdown()
            } catch (e: Exception) {
                Log.w(TAG, "DoH client shutdown failed", e)
            }
        }
    }

    private fun readLoop() {
        val input = FileInputStream(tun.fileDescriptor)
        val buf = ByteArray(MTU)
        val tunFd = StructPollfd().apply {
            fd = tun.fileDescriptor
            events = OsConstants.POLLIN.toShort()
        }
        val wakeupFd = StructPollfd().apply {
            fd = wakeup[0].fileDescriptor
            events = OsConstants.POLLIN.toShort()
        }
        val fds = arrayOf(tunFd, wakeupFd)

        var badPackets = 0

        try {
            while (alive.get()) {
                val n = try {
                    // Sleeps until a packet arrives or stop() closes the pipe
                    if (Os.poll(fds, -1) <= 0) continue
                    if (wakeupFd.revents.toInt() != 0) {
                        // Only stop() touches the pipe, so this ends the loop
                        readerFailed(null)
                        return
                    }
                    input.read(buf)
                } catch (e: ErrnoException) {
                    if (e.errno == OsConstants.EINTR) continue
                    readerFailed(e)
                    return
                } catch (e: IOException) {
                    readerFailed(e)
                    return
                }
                if (n < 0) {
                    readerFailed(null)
                    return
                }
                try {
                    Packet.parseDnsQuery(buf, n)?.let(::dispatch)
                    badPackets = 0
                } catch (e: RejectedExecutionException) {
                    readerFailed(e)
                    return
                } catch (e: RuntimeException) {
                    // One packet the code cannot handle must not stop DNS for the whole device
                    Log.w(TAG, "Dropped a packet", e)
                    if (++badPackets >= MAX_BAD_PACKETS) {
                        readerFailed(e)
                        return
                    }
                }
            }
        } finally {
            runCatching { wakeup[0].close() }
        }
    }

    // stop() closes the tunnel, which also ends the loop; only an unexpected end is a failure
    private fun readerFailed(cause: Throwable?) {
        if (!alive.get()) return
        Log.e(TAG, "Tunnel reader stopped", cause)
        onFailure(this)
    }

    // Blocklist and cache are answered right here; only real lookups go to the worker pool
    private fun dispatch(query: UdpPacket) {
        val question = DnsMessage.question(query.payload)
        // The app that asked: shown with its icon in the log, and checked against the app firewall
        val uid = if (connectivity != null) AppFirewall.ownerOf(connectivity, query) else -1
        // An app cut off on the current network gets no address at all
        if (AppFirewall.active && AppFirewall.isBlocked(uid)) {
            DnsMessage.errorReply(query.payload, DnsMessage.RCODE_NXDOMAIN)?.let { write(query, it) }
            QueryLog.add(question, QueryStatus.BLOCKED, 0, uid, byFirewall = true)
            return
        }
        if (question != null && Blocklist.isBlocked(question.name)) {
            DnsMessage.errorReply(query.payload, DnsMessage.RCODE_NXDOMAIN)?.let { write(query, it) }
            QueryLog.add(question, QueryStatus.BLOCKED, 0, uid)
            return
        }
        val cached = cache.get(query.payload)
        if (cached != null) {
            write(query, cached)
            QueryLog.add(question, QueryStatus.CACHED, 0, uid)
            return
        }
        val queued = SystemClock.elapsedRealtime()
        pool.execute { handle(query, question, uid, queued) }
    }

    private fun handle(query: UdpPacket, question: DnsMessage.Question?, uid: Int, queued: Long) {
        try {
            val start = SystemClock.elapsedRealtime()
            // On a slow network lookups pile up behind the workers. Answer the stale ones with
            // SERVFAIL at once instead of spending a worker on them, so the queue drains.
            if (start - queued > QUEUE_TIMEOUT_MS) {
                if (!alive.get()) return
                QueryLog.add(question, QueryStatus.FAILED, (start - queued).toInt(), uid)
                DnsMessage.servfail(query.payload)?.let { write(query, it) }
                return
            }
            var status = QueryStatus.OK
            val answer = try {
                (failover?.query(query.payload) ?: doh.query(query.payload)).also { cache.put(query.payload, it) }
            } catch (_: Exception) {
                status = QueryStatus.FAILED
                DnsMessage.servfail(query.payload)
            }
            if (!alive.get()) return
            QueryLog.add(question, status, (SystemClock.elapsedRealtime() - start).toInt(), uid)
            answer?.let { write(query, it) }
        } catch (e: Exception) {
            Log.w(TAG, "Query failed", e)
        }
    }

    private fun write(query: UdpPacket, answer: ByteArray) {
        if (!alive.get()) return
        // Larger answers do not fit into one IPv4 datagram; SERVFAIL lets the client move on
        val payload = if (answer.size <= Packet.MAX_UDP_PAYLOAD) answer else DnsMessage.servfail(query.payload) ?: return
        val packet = Packet.buildReply(query, DnsMessage.withId(payload, query.payload))
        try {
            synchronized(output) { output.write(packet) }
        } catch (e: IOException) {
            // Expected while the session is being stopped
            if (alive.get()) Log.w(TAG, "Cannot write an answer to the tunnel", e)
        }
    }
}
