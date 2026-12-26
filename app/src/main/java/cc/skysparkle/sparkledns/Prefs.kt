package cc.skysparkle.sparkledns

import android.content.Context
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class Prefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("doh", Context.MODE_PRIVATE)

    var providerId: String
        get() = sp.getString(KEY_PROVIDER, null) ?: Providers.default.id
        set(value) = sp.edit().putString(KEY_PROVIDER, value).apply()

    var customServers: List<CustomServer>
        get() = CustomServers.decode(sp.getString(KEY_CUSTOM_SERVERS, null).orEmpty())
        set(value) = sp.edit().putString(KEY_CUSTOM_SERVERS, CustomServers.encode(value)).apply()

    // Access key for the Skysparkle server, created in the account at skysparkle.cc
    var skysparkleKey: String
        get() = sp.getString(KEY_SKYSPARKLE, null) ?: ""
        set(value) = sp.edit().putString(KEY_SKYSPARKLE, value).apply()

    // The first-launch guide was finished or skipped
    var onboardingDone: Boolean
        get() = sp.getBoolean(KEY_ONBOARDING, false)
        set(value) = sp.edit().putBoolean(KEY_ONBOARDING, value).apply()

    var excludedApps: Set<String>
        get() = sp.getStringSet(KEY_EXCLUDED, null)?.toSet() ?: emptySet()
        set(value) = sp.edit().putStringSet(KEY_EXCLUDED, value).apply()

    // Apps cut off the internet on Wi-Fi and on mobile data (package names)
    var firewallWifi: Set<String>
        get() = sp.getStringSet(KEY_FW_WIFI, null)?.toSet() ?: emptySet()
        set(value) = sp.edit().putStringSet(KEY_FW_WIFI, value).apply()

    var firewallMobile: Set<String>
        get() = sp.getStringSet(KEY_FW_MOBILE, null)?.toSet() ?: emptySet()
        set(value) = sp.edit().putStringSet(KEY_FW_MOBILE, value).apply()

    // How blocked apps are cut off: DNS answers in the tunnel, iptables with root, or Android's
    // own firewall chain through Shizuku
    var firewallMethod: FirewallMethod
        get() = FirewallMethod.entries.firstOrNull { it.name == sp.getString(KEY_FW_METHOD, null) } ?: FirewallMethod.VPN
        set(value) = sp.edit().putString(KEY_FW_METHOD, value.name).apply()

    // What the root and Shizuku firewalls changed on the system, so it can be undone
    var rootRulesApplied: Boolean
        get() = sp.getBoolean(KEY_ROOT_APPLIED, false)
        set(value) = sp.edit().putBoolean(KEY_ROOT_APPLIED, value).apply()

    var shizukuBlocked: Set<String>
        get() = sp.getStringSet(KEY_SHIZUKU_BLOCKED, null)?.toSet() ?: emptySet()
        set(value) = sp.edit().putStringSet(KEY_SHIZUKU_BLOCKED, value).apply()

    // Boot the system rules were last applied in; Android forgets them on restart
    var firewallBoot: Int
        get() = sp.getInt(KEY_FW_BOOT, -1)
        set(value) = sp.edit().putInt(KEY_FW_BOOT, value).apply()

    var startOnBoot: Boolean
        get() = sp.getBoolean(KEY_START_ON_BOOT, false)
        set(value) = sp.edit().putBoolean(KEY_START_ON_BOOT, value).apply()

    var updateInterval: UpdateInterval
        get() = UpdateInterval.entries.getOrNull(sp.getInt(KEY_UPDATE_INTERVAL, UpdateInterval.DAILY.ordinal))
            ?: UpdateInterval.DAILY
        set(value) = sp.edit().putInt(KEY_UPDATE_INTERVAL, value.ordinal).apply()

    var updateWifiOnly: Boolean
        get() = sp.getBoolean(KEY_UPDATE_WIFI_ONLY, true)
        set(value) = sp.edit().putBoolean(KEY_UPDATE_WIFI_ONLY, value).apply()

    // Hint cards the user closed with the X
    fun isHintDismissed(key: String): Boolean =
        sp.getStringSet(KEY_HINTS, null)?.contains(key) == true

    fun dismissHint(key: String) {
        val current = sp.getStringSet(KEY_HINTS, null)?.toSet() ?: emptySet()
        sp.edit().putStringSet(KEY_HINTS, current + key).apply()
    }

    // The Private DNS warning stays closed until the hostname changes
    var dismissedPrivateDns: String
        get() = sp.getString(KEY_PRIVATE_DNS, null) ?: ""
        set(value) = sp.edit().putString(KEY_PRIVATE_DNS, value).apply()

    // Alata has confirmed that it installed this copy
    var storeConfirmed: Boolean
        get() = sp.getBoolean(KEY_STORE, false)
        set(value) = sp.edit().putBoolean(KEY_STORE, value).apply()

    var theme: AppTheme
        get() = AppTheme.entries.firstOrNull { it.name == sp.getString(KEY_THEME, null) } ?: AppTheme.SYSTEM
        set(value) = sp.edit().putString(KEY_THEME, value.name).apply()

    // Server that answers when the main one does not, null when the user has not picked one
    var backupId: String?
        get() = sp.getString(KEY_BACKUP, null)
        set(value) = sp.edit().putString(KEY_BACKUP, value).apply()

    // Without a key the Skysparkle entry has an empty address, so it cannot connect.
    // A custom server that was deleted falls back to the default one
    fun resolve(): DohProvider = resolve(providerId)

    // The backup server, unless it is the main one, was deleted or has no usable address
    fun resolveBackup(): DohProvider? {
        val id = backupId?.takeIf { it != providerId } ?: return null
        return resolve(id).takeIf { it.id == id && it.url.toHttpUrlOrNull()?.isHttps == true }
    }

    fun resolve(id: String): DohProvider {
        if (id.startsWith(CustomServers.PREFIX)) {
            customServers.firstOrNull { it.providerId == id }?.let { return it.toProvider() }
        }
        return Providers.byId(id).let {
            if (it.id == Providers.DEFAULT_ID) it.copy(url = SkysparkleKey.url(skysparkleKey)) else it
        }
    }

    private companion object {
        const val KEY_PROVIDER = "provider"
        const val KEY_CUSTOM_SERVERS = "custom_servers"
        const val KEY_EXCLUDED = "excluded_apps"
        const val KEY_FW_WIFI = "firewall_wifi"
        const val KEY_FW_MOBILE = "firewall_mobile"
        const val KEY_SKYSPARKLE = "skysparkle_key"
        const val KEY_ONBOARDING = "onboarding_done"
        const val KEY_HINTS = "dismissed_hints"
        const val KEY_PRIVATE_DNS = "dismissed_private_dns"
        const val KEY_UPDATE_INTERVAL = "update_interval"
        const val KEY_UPDATE_WIFI_ONLY = "update_wifi_only"
        const val KEY_FW_METHOD = "firewall_method"
        const val KEY_ROOT_APPLIED = "firewall_root_applied"
        const val KEY_SHIZUKU_BLOCKED = "firewall_shizuku_blocked"
        const val KEY_FW_BOOT = "firewall_boot"
        const val KEY_START_ON_BOOT = "start_on_boot"
        const val KEY_STORE = "store_confirmed"
        const val KEY_THEME = "theme"
        const val KEY_BACKUP = "backup_provider"
    }
}
