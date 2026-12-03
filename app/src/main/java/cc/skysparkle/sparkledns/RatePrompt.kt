package cc.skysparkle.sparkledns

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build

// Asks people who installed the app from Google Play to rate it, after they have used it for a
// while. F-Droid and GitHub installs are never asked. It only opens the store page, so the app
// needs no Google library.
object RatePrompt {
    private const val PLAY_STORE = "com.android.vending"
    private const val PREFS = "rate_prompt"
    private const val KEY_FIRST = "first_launch"
    private const val KEY_LAUNCHES = "launches"
    private const val KEY_LATER = "later_at"
    private const val KEY_DONE = "done"

    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val MIN_DAYS = 5
    private const val MIN_LAUNCHES = 5
    private const val LATER_DAYS = 14

    // How long the main screen stays open before the question appears
    const val DELAY_MS = 8_000L

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // Once per start of the app, not after rotation
    fun countLaunch(context: Context) {
        val sp = prefs(context)
        if (sp.getBoolean(KEY_DONE, false)) return
        val edit = sp.edit()
        if (!sp.contains(KEY_FIRST)) edit.putLong(KEY_FIRST, System.currentTimeMillis())
        edit.putInt(KEY_LAUNCHES, sp.getInt(KEY_LAUNCHES, 0) + 1).apply()
    }

    fun shouldAsk(context: Context): Boolean {
        val sp = prefs(context)
        if (sp.getBoolean(KEY_DONE, false)) return false
        val now = System.currentTimeMillis()
        if (sp.getInt(KEY_LAUNCHES, 0) < MIN_LAUNCHES) return false
        if (now - sp.getLong(KEY_FIRST, now) < MIN_DAYS * DAY_MS) return false
        val later = sp.getLong(KEY_LATER, 0L)
        if (later != 0L && now - later < LATER_DAYS * DAY_MS) return false
        return installedFromPlay(context)
    }

    fun later(context: Context) {
        prefs(context).edit().putLong(KEY_LATER, System.currentTimeMillis()).apply()
    }

    fun never(context: Context) {
        prefs(context).edit().putBoolean(KEY_DONE, true).apply()
    }

    fun rate(context: Context) {
        never(context)
        val id = context.packageName
        val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$id"))
            .setPackage(PLAY_STORE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(market)
        } catch (_: ActivityNotFoundException) {
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$id"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    private fun installedFromPlay(context: Context): Boolean = runCatching {
        val pm = context.packageManager
        val installer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            pm.getInstallSourceInfo(context.packageName).installingPackageName
        } else {
            @Suppress("DEPRECATION")
            pm.getInstallerPackageName(context.packageName)
        }
        installer == PLAY_STORE
    }.getOrDefault(false)
}
