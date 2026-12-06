package cc.skysparkle.sparkledns

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class FirewallMethod { VPN, ROOT, SHIZUKU }

// Puts the "Block apps" rules into the system when they are enforced with root or Shizuku.
// In VPN mode the tunnel answers blocked apps itself (AppFirewall), and nothing is set here.
//
// Root: iptables rules on the outgoing interfaces, so Wi-Fi and mobile data are told apart by the
// kernel, also while the app is not running.
// Shizuku: Android's own per-app firewall chain (cmd connectivity, chain 3). It knows no networks,
// so the app re-applies the rules when the device moves between Wi-Fi and mobile data.
// Android clears both on restart; they are applied again after boot.
object FirewallBackend {
    private const val TAG = "SkysparkleDNS"
    private const val CHAIN = "skysparkle_fw"
    private const val CHAIN_WIFI = "skysparkle_wifi"

    // Names of mobile data interfaces across vendors; everything else counts as Wi-Fi, as in AppFirewall
    private val MOBILE_INTERFACES = listOf(
        "rmnet+", "rmnet_data+", "ccmni+", "pdp+", "ppp+", "wwan+", "uwbr+", "qmi+", "svnet+", "cdma_rmnet+", "v4-rmnet+", "clat4+",
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var lastOnMobile: Boolean? = null

    // Rules changed, or the device restarted: apply in the background, tell the user if it failed
    fun requestApply(context: Context) {
        val app = context.applicationContext
        scope.launch {
            val error = apply(app) ?: return@launch
            withContext(Dispatchers.Main) {
                Toast.makeText(app, app.getString(R.string.fw_apply_failed, error), Toast.LENGTH_LONG).show()
            }
        }
    }

    // Puts the saved rules in place for the saved method and undoes what other methods left
    // behind. Returns an error text, or null when all went well.
    suspend fun apply(context: Context): String? = lock.withLock {
        val prefs = Prefs(context)
        val method = prefs.firewallMethod
        AppFirewall.method = method
        if (method != FirewallMethod.ROOT && prefs.rootRulesApplied) {
            if (RootShell.run(rootScript(emptyMap(), emptyMap())).ok) prefs.rootRulesApplied = false
        }
        if (method != FirewallMethod.SHIZUKU && prefs.shizukuBlocked.isNotEmpty()) {
            if (shizukuApply(prefs, emptySet()).ok) prefs.shizukuBlocked = emptySet()
        }
        val pm = context.packageManager
        fun uids(packages: Set<String>) = packages.mapNotNull { pkg ->
            runCatching { pm.getApplicationInfo(pkg, 0).uid }.getOrNull()?.let { pkg to it }
        }.toMap()
        val error = when (method) {
            FirewallMethod.VPN -> null
            FirewallMethod.ROOT -> {
                val result = RootShell.run(rootScript(uids(prefs.firewallWifi), uids(prefs.firewallMobile)))
                prefs.rootRulesApplied = true
                if (result.ok) null else result.error
            }
            FirewallMethod.SHIZUKU -> {
                val onMobile = onMobile(context)
                lastOnMobile = onMobile
                val target = uids(if (onMobile) prefs.firewallMobile else prefs.firewallWifi).keys
                val result = shizukuApply(prefs, target)
                if (result.ok) {
                    prefs.shizukuBlocked = target
                    null
                } else {
                    result.error
                }
            }
        }
        if (error == null) prefs.firewallBoot = bootCount(context)
        else Log.w(TAG, "Firewall rules not applied ($method): $error")
        error
    }

    // After a restart the system rules are gone; Shizuku may come up long after boot
    fun applyIfRestarted(context: Context) {
        val prefs = Prefs(context)
        if (prefs.firewallMethod != FirewallMethod.VPN && prefs.firewallBoot != bootCount(context)) requestApply(context)
    }

    // Shizuku blocks on every network, so its list follows the network in use. Watches for as
    // long as the process lives, which it does while protection is on.
    fun watchNetwork(context: Context) {
        val app = context.applicationContext
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return
        if (networkCallback != null) return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val mobile = isMobile(caps)
                if (Prefs(app).firewallMethod != FirewallMethod.SHIZUKU || mobile == lastOnMobile) return
                lastOnMobile = mobile
                requestApply(app)
            }
        }
        if (runCatching { cm.registerDefaultNetworkCallback(callback) }.isSuccess) networkCallback = callback
    }

    private suspend fun shizukuApply(prefs: Prefs, target: Set<String>): ShellResult {
        val touched = prefs.shizukuBlocked + target
        if (touched.isEmpty()) return ShellResult(0, "")
        val commands = buildList {
            if (target.isNotEmpty()) add("cmd connectivity set-chain3-enabled true")
            touched.forEach { pkg -> add("cmd connectivity set-package-networking-enabled ${pkg !in target} $pkg") }
            // Nothing left to block: the chain goes back to how Android had it
            if (target.isEmpty()) add("cmd connectivity set-chain3-enabled false")
        }
        // Each command must succeed; package names hold only letters, digits, dots and underscores
        return ShizukuShell.run(commands.joinToString(" && "))
    }

    // Removes the old chains, then adds the new ones when there is anything to block. The same
    // rules go to IPv4 and IPv6.
    private fun rootScript(wifi: Map<String, Int>, mobile: Map<String, Int>): String = buildString {
        val wifiUids = wifi.values.toSet()
        val mobileUids = mobile.values.toSet()
        for (t in listOf("iptables", "ip6tables")) {
            appendLine("$t -w -D OUTPUT -j $CHAIN 2>/dev/null")
            appendLine("$t -w -F $CHAIN 2>/dev/null; $t -w -X $CHAIN 2>/dev/null")
            appendLine("$t -w -F $CHAIN_WIFI 2>/dev/null; $t -w -X $CHAIN_WIFI 2>/dev/null")
        }
        if (wifiUids.isEmpty() && mobileUids.isEmpty()) return@buildString
        for (t in listOf("iptables", "ip6tables")) {
            // Everything that is not mobile data: loopback and VPN tunnels (Skysparkle's own DNS
            // goes through one) stay open
            appendLine("$t -w -N $CHAIN_WIFI || exit 1")
            appendLine("$t -w -A $CHAIN_WIFI -o lo -j RETURN || exit 1")
            appendLine("$t -w -A $CHAIN_WIFI -o tun+ -j RETURN || exit 1")
            MOBILE_INTERFACES.forEach { appendLine("$t -w -A $CHAIN_WIFI -o $it -j RETURN || exit 1") }
            appendLine("$t -w -A $CHAIN_WIFI -j REJECT || exit 1")
            appendLine("$t -w -N $CHAIN || exit 1")
            for (uid in (wifiUids + mobileUids).sorted()) {
                val owner = "-m owner --uid-owner $uid"
                when {
                    uid in wifiUids && uid in mobileUids -> appendLine("$t -w -A $CHAIN $owner ! -o lo -j REJECT || exit 1")
                    uid in wifiUids -> appendLine("$t -w -A $CHAIN $owner -j $CHAIN_WIFI || exit 1")
                    else -> MOBILE_INTERFACES.forEach { appendLine("$t -w -A $CHAIN $owner -o $it -j REJECT || exit 1") }
                }
            }
            appendLine("$t -w -I OUTPUT -j $CHAIN || exit 1")
        }
    }

    private fun onMobile(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = runCatching { cm.getNetworkCapabilities(cm.activeNetwork) }.getOrNull() ?: return false
        return isMobile(caps)
    }

    private fun isMobile(caps: NetworkCapabilities) =
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)

    private fun bootCount(context: Context): Int =
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
}
