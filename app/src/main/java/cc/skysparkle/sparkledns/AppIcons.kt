package cc.skysparkle.sparkledns

import android.content.Context
import android.os.Process
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// The app behind a uid, for the icons in the activity log
class QueryApp(val packageName: String, val label: String)

object AppIcons {
    // Uids below this belong to Android itself (root, system, the resolver), not to an app
    private const val PER_USER_RANGE = 100_000

    // uid -> app; uids without an app that Skysparkle can see are kept as NONE, so they are
    // not looked up again for every row
    private val NONE = QueryApp("", "")
    private val owners = ConcurrentHashMap<Int, QueryApp>()

    fun isApp(uid: Int): Boolean = uid >= 0 && uid % PER_USER_RANGE >= Process.FIRST_APPLICATION_UID

    fun cached(uid: Int): QueryApp? = owners[uid]?.takeIf { it !== NONE }

    // Several packages can share a uid (Google Play services and its helpers); the one with a
    // launcher icon is the one people know
    fun appOf(context: Context, uid: Int): QueryApp? {
        if (!isApp(uid)) return null
        owners[uid]?.let { return it.takeIf { app -> app !== NONE } }
        val pm = context.packageManager
        val app = runCatching {
            val packages = pm.getPackagesForUid(uid).orEmpty()
            val pkg = packages.firstOrNull { pm.getLaunchIntentForPackage(it) != null } ?: packages.firstOrNull()
            pkg?.let { QueryApp(it, pm.getApplicationInfo(it, 0).loadLabel(pm).toString()) }
        }.getOrNull()
        owners[uid] = app ?: NONE
        return app
    }

    // An uninstalled app's uid may later go to another app
    fun forget() = owners.clear()
}

class LoadedAppIcon(val app: QueryApp, val icon: ImageBitmap)

// Icon of the app behind a uid, rendered at the size it is shown and shared with the Apps screen
// cache. Null while it loads and for queries without a known app.
@Composable
fun rememberAppIcon(uid: Int, size: Dp): LoadedAppIcon? {
    val context = LocalContext.current
    val px = with(LocalDensity.current) { size.roundToPx() }
    // A row can move to another app: start from that app's icon (or none), never the previous one
    val icon by produceState(cachedIcon(uid, px), uid, px) {
        value = cachedIcon(uid, px)
        if (value != null || !AppIcons.isApp(uid)) return@produceState
        value = withContext(Dispatchers.IO) {
            val app = AppIcons.appOf(context, uid) ?: return@withContext null
            val key = "${app.packageName}@$px"
            val bitmap = IconCache.get(key)
                ?: runCatching { context.packageManager.getApplicationIcon(app.packageName).toImageBitmap(px) }
                    .getOrNull()
                    ?.also { IconCache.put(key, it) }
            bitmap?.let { LoadedAppIcon(app, it) }
        }
    }
    return icon
}

private fun cachedIcon(uid: Int, px: Int): LoadedAppIcon? {
    val app = AppIcons.cached(uid) ?: return null
    return IconCache.get("${app.packageName}@$px")?.let { LoadedAppIcon(app, it) }
}
