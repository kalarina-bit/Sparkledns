package cc.skysparkle.sparkledns

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// After a restart: turns protection on if the user asked for it, and puts the root firewall
// rules back (Shizuku is usually not up yet; SparkleApp applies its rules once it is).
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext
        val prefs = Prefs(app)

        if (prefs.startOnBoot) startProtection(app, prefs)

        if (prefs.firewallMethod == FirewallMethod.ROOT) {
            val pending = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    FirewallBackend.apply(app)?.let { Log.w("SkysparkleDNS", "Boot: firewall rules not applied: $it") }
                } finally {
                    pending.finish()
                }
            }
        }
    }

    private fun startProtection(context: Context, prefs: Prefs) {
        // The VPN permission is given once in the app; without it Android would need a dialog.
        // A server without a valid address would stop the service before its notification.
        if (VpnService.prepare(context) != null) return
        if (prefs.resolve().url.toHttpUrlOrNull()?.isHttps != true) return
        runCatching {
            context.startForegroundService(Intent(context, DohVpnService::class.java).setAction(DohVpnService.ACTION_START))
        }.onFailure { Log.w("SkysparkleDNS", "Boot: cannot start protection", it) }
    }
}
