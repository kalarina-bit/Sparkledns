package cc.skysparkle.sparkledns

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.system.OsConstants
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.net.InetAddress
import java.net.InetSocketAddress

// Cuts chosen apps off the internet on Wi-Fi, on mobile data or on both.
//
// Since Android 10 the system resolver sends each lookup from a socket owned by the app that asked,
// so the tunnel can tell which app a DNS query belongs to and refuse it. An app that cannot look up
// any address cannot reach its servers. Earlier Android versions send every lookup as the resolver
// itself, so the feature needs Android 10.
object AppFirewall {
    val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    // Package names, as the user picked them
    private val _rules = MutableStateFlow(Rules(emptySet(), emptySet()))
    val rules: StateFlow<Rules> = _rules

    class Rules(val wifi: Set<String>, val mobile: Set<String>) {
        val isEmpty get() = wifi.isEmpty() && mobile.isEmpty()
        val count get() = (wifi + mobile).size
    }

    // Uids of the blocked apps, read by the tunnel for every lookup
    @Volatile private var wifiUids: Set<Int> = emptySet()
    @Volatile private var mobileUids: Set<Int> = emptySet()

    // The network the device uses right now: mobile data or anything else (Wi-Fi, Ethernet)
    @Volatile var onMobile: Boolean = false
        private set

    private var callback: ConnectivityManager.NetworkCallback? = null

    fun load(context: Context) {
        val prefs = Prefs(context)
        apply(context, Rules(prefs.firewallWifi, prefs.firewallMobile))
    }

    fun set(context: Context, packageName: String, wifi: Boolean, mobile: Boolean) {
        val r = _rules.value
        val next = Rules(
            if (wifi) r.wifi + packageName else r.wifi - packageName,
            if (mobile) r.mobile + packageName else r.mobile - packageName,
        )
        Prefs(context).apply {
            firewallWifi = next.wifi
            firewallMobile = next.mobile
        }
        apply(context, next)
    }

    private fun apply(context: Context, rules: Rules) {
        _rules.value = rules
        val pm = context.packageManager
        // Apps uninstalled since they were picked have no uid and are skipped
        fun uids(packages: Set<String>) = packages.mapNotNull { pkg ->
            runCatching { pm.getApplicationInfo(pkg, 0).uid }.getOrNull()
        }.toSet()
        wifiUids = uids(rules.wifi)
        mobileUids = uids(rules.mobile)
    }

    val active: Boolean get() = supported && (wifiUids.isNotEmpty() || mobileUids.isNotEmpty())

    // Uid of the app that sent this query, or -1 when Android does not say
    fun ownerOf(cm: ConnectivityManager, query: UdpPacket): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return -1
        return runCatching {
            cm.getConnectionOwnerUid(
                OsConstants.IPPROTO_UDP,
                InetSocketAddress(ipv4(query.srcIp), query.srcPort),
                InetSocketAddress(ipv4(query.dstIp), query.dstPort),
            )
        }.getOrDefault(-1)
    }

    fun isBlocked(uid: Int): Boolean = uid >= 0 && uid in (if (onMobile) mobileUids else wifiUids)

    // Follows the network the app itself uses. The app is excluded from its own tunnel, so that is
    // the real Wi-Fi or mobile network, not the VPN.
    fun startWatching(context: Context) {
        stopWatching(context)
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                onMobile = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
                    !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            }
        }
        if (runCatching { cm.registerDefaultNetworkCallback(cb) }.isSuccess) callback = cb
    }

    fun stopWatching(context: Context) {
        val cb = callback ?: return
        callback = null
        runCatching { context.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
    }

    private fun ipv4(value: Int): InetAddress = InetAddress.getByAddress(
        byteArrayOf((value ushr 24).toByte(), (value ushr 16).toByte(), (value ushr 8).toByte(), value.toByte())
    )
}
