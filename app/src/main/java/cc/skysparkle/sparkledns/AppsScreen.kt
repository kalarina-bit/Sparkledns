package cc.skysparkle.sparkledns

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.material3.FilterChip
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class AppGroup(@StringRes val label: Int, @DrawableRes val icon: Int) {
    SOCIAL(R.string.group_social, R.drawable.ic_group_social),
    VIDEO(R.string.group_video, R.drawable.ic_group_video),
    AUDIO(R.string.group_audio, R.drawable.ic_group_audio),
    GAMES(R.string.group_games, R.drawable.ic_group_games),
    IMAGES(R.string.group_images, R.drawable.ic_group_images),
    NEWS(R.string.group_news, R.drawable.ic_group_news),
    MAPS(R.string.group_maps, R.drawable.ic_group_maps),
    PRODUCTIVITY(R.string.group_productivity, R.drawable.ic_group_productivity),
    OTHER(R.string.group_other, R.drawable.ic_tab_apps),
    SYSTEM(R.string.group_system, R.drawable.ic_group_system),
}

private class AppItem(val label: String, val packageName: String, val group: AppGroup)

// Decoded icons survive scrolling and tab switches instead of being rendered again every time.
// Limited by memory rather than count, since icon size now follows the screen density.
internal val IconCache = object : LruCache<String, ImageBitmap>(10 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
}

internal fun clearAppIconCache() = IconCache.evictAll()

// Shown right away when the tab opens again, while the list is read anew in the background.
// Only touched on the main thread.
private var lastAppList: List<AppItem>? = null

@Composable
fun AppsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val active by DohVpnService.active.collectAsStateWithLifecycle()
    val activeExcluded by DohVpnService.activeExcluded.collectAsStateWithLifecycle()

    var apps by remember { mutableStateOf(lastAppList) }
    var excluded by remember { mutableStateOf(prefs.excludedApps) }
    var search by rememberSaveable { mutableStateOf("") }
    var collapsed by rememberSaveable(stateSaver = CollapsedSaver) { mutableStateOf(setOf(AppGroup.SYSTEM)) }
    val pending = active != null && excluded != activeExcluded
    var showAppsHint by remember { mutableStateOf(!prefs.isHintDismissed(HINT_APPS)) }
    // Closing the "reconnect" card hides it until the selection changes again
    var pendingDismissedFor by remember { mutableStateOf<Set<String>?>(null) }
    // Uninstalled apps may still be in the saved set; count only the ones on the device
    val excludedCount = apps?.count { it.packageName in excluded } ?: excluded.size
    val searching = search.isNotBlank()

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { loadApps(context) }.also { lastAppList = it }
    }

    val groups = remember(apps, search) {
        val term = search.trim()
        apps.orEmpty()
            .filter {
                term.isEmpty() || it.label.contains(term, ignoreCase = true) ||
                    it.packageName.contains(term, ignoreCase = true)
            }
            .groupBy { it.group }
            .toSortedMap()
    }

    fun update(newExcluded: Set<String>) {
        excluded = newExcluded
        prefs.excludedApps = newExcluded
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AnimatedVisibility(visible = showAppsHint, enter = Motion.expandIn, exit = Motion.collapseOut) {
                    HintCard(
                        stringResource(R.string.apps_hint),
                        icon = R.drawable.ic_tab_info,
                        onDismiss = {
                            showAppsHint = false
                            prefs.dismissHint(HINT_APPS)
                        },
                    )
                }
                AnimatedVisibility(
                    visible = pending && excluded != pendingDismissedFor,
                    enter = Motion.expandIn,
                    exit = Motion.collapseOut,
                ) {
                    HintCard(
                        text = stringResource(R.string.apps_pending),
                        icon = R.drawable.ic_refresh,
                        tint = MaterialTheme.colorScheme.primary,
                        action = {
                            TextButton(onClick = { sendAction(context, DohVpnService.ACTION_START) }) {
                                Text(stringResource(R.string.reconnect))
                            }
                        },
                        onDismiss = { pendingDismissedFor = excluded },
                    )
                }
            }
        }

        item {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text(stringResource(R.string.apps_search)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 4.dp),
            )
        }

        if (excludedCount > 0) {
            item {
                Text(
                    stringResource(R.string.apps_count, excludedCount),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, start = 4.dp),
                )
            }
        }

        if (apps == null) {
            item(key = "loading") {
                Box(Modifier.animateItem()) { EmptyState(R.drawable.ic_tab_apps, stringResource(R.string.apps_loading)) }
            }
        }

        groups.forEach { (group, items) ->
            val expanded = searching || group !in collapsed
            item(key = "group:${group.name}", contentType = "group") {
                GroupHeader(
                    modifier = Modifier.animateItem(),
                    group = group,
                    apps = items,
                    excluded = excluded,
                    expanded = expanded,
                    onToggleExpand = {
                        collapsed = if (group in collapsed) collapsed - group else collapsed + group
                    },
                    onSetAll = { on ->
                        val packages = items.map { it.packageName }.toSet()
                        update(if (on) excluded - packages else excluded + packages)
                    },
                )
            }
            if (expanded) {
                itemsIndexed(items, key = { _, app -> app.packageName }, contentType = { _, _ -> "app" }) { index, app ->
                    AppRow(
                        modifier = Modifier.animateItem(),
                        app = app,
                        enabled = app.packageName !in excluded,
                        last = index == items.lastIndex,
                    ) { on ->
                        update(if (on) excluded - app.packageName else excluded + app.packageName)
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupHeader(
    modifier: Modifier,
    group: AppGroup,
    apps: List<AppItem>,
    excluded: Set<String>,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onSetAll: (Boolean) -> Unit,
) {
    val through = apps.count { it.packageName !in excluded }
    val state = when (through) {
        apps.size -> ToggleableState.On
        0 -> ToggleableState.Off
        else -> ToggleableState.Indeterminate
    }

    // Read only in the draw phase, so the animation does not recompose the header every frame
    val chevron = animateFloatAsState(if (expanded) 180f else 0f, Motion.rotation, label = "chevron")

    Row(
        modifier = modifier
            .padding(top = 12.dp)
            .fillMaxWidth()
            .background(groupedBackground, groupedShape(first = true, last = !expanded))
            .clickable(onClick = onToggleExpand)
            .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(group.icon, size = 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(group.label), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(R.string.group_count, through, apps.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Checked: whole group goes through Skysparkle DNS
        TriStateCheckbox(state = state, onClick = { onSetAll(state != ToggleableState.On) })
        Icon(
            painterResource(R.drawable.ic_expand),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(end = 8.dp)
                .size(22.dp)
                .graphicsLayer { rotationZ = chevron.value },
        )
    }
}

@Composable
private fun AppRow(modifier: Modifier, app: AppItem, enabled: Boolean, last: Boolean, onToggle: (Boolean) -> Unit) {
    val context = LocalContext.current
    // Rendered at the size it is shown (40 dp), so icons stay sharp on dense screens
    val iconPx = with(LocalDensity.current) { 40.dp.roundToPx() }
    val cacheKey = "${app.packageName}@$iconPx"
    val icon by produceState<ImageBitmap?>(IconCache.get(cacheKey), cacheKey) {
        if (value != null) return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching { context.packageManager.getApplicationIcon(app.packageName).toImageBitmap(iconPx) }
                .getOrNull()
                ?.also { IconCache.put(cacheKey, it) }
        }
    }

    Column(
        modifier
            .fillMaxWidth()
            .background(groupedBackground, groupedShape(first = false, last = last))
    ) {
        HorizontalDivider(
            modifier = Modifier.padding(start = 64.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(value = enabled, role = Role.Switch, onValueChange = onToggle)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(40.dp)) {
                icon?.let {
                    Image(
                        it,
                        contentDescription = null,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(10.dp)),
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(app.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    app.packageName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(12.dp))
            AppSwitch(checked = enabled, onCheckedChange = null)
        }
    }
}

private fun loadApps(context: Context): List<AppItem> {
    val pm = context.packageManager
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    @Suppress("DEPRECATION")
    return pm.queryIntentActivities(launcher, 0)
        .map { it.activityInfo.applicationInfo }
        .distinctBy { it.packageName }
        .filter { it.packageName != context.packageName }
        .map { AppItem(pm.getApplicationLabel(it).toString(), it.packageName, groupOf(it)) }
        .sortedBy { it.label.lowercase() }
}

// Uses the category the developer declared in the manifest; undeclared apps fall back to System/Other
@Suppress("DEPRECATION")
private fun groupOf(info: ApplicationInfo): AppGroup = when {
    info.category == ApplicationInfo.CATEGORY_GAME || info.flags and ApplicationInfo.FLAG_IS_GAME != 0 -> AppGroup.GAMES
    info.category == ApplicationInfo.CATEGORY_SOCIAL -> AppGroup.SOCIAL
    info.category == ApplicationInfo.CATEGORY_VIDEO -> AppGroup.VIDEO
    info.category == ApplicationInfo.CATEGORY_AUDIO -> AppGroup.AUDIO
    info.category == ApplicationInfo.CATEGORY_IMAGE -> AppGroup.IMAGES
    info.category == ApplicationInfo.CATEGORY_NEWS -> AppGroup.NEWS
    info.category == ApplicationInfo.CATEGORY_MAPS -> AppGroup.MAPS
    info.category == ApplicationInfo.CATEGORY_PRODUCTIVITY -> AppGroup.PRODUCTIVITY
    info.flags and ApplicationInfo.FLAG_SYSTEM != 0 -> AppGroup.SYSTEM
    else -> AppGroup.OTHER
}

internal fun Drawable.toImageBitmap(size: Int): ImageBitmap {
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    setBounds(0, 0, size, size)
    draw(canvas)
    return bitmap.asImageBitmap()
}

// Collapsed groups survive rotation and process death
private val CollapsedSaver = Saver<Set<AppGroup>, String>(
    save = { groups -> groups.joinToString(",") { it.name } },
    restore = { saved -> saved.split(',').mapNotNull { name -> AppGroup.entries.firstOrNull { it.name == name } }.toSet() },
)

private const val HINT_APPS = "apps"
private const val HINT_FIREWALL = "firewall"

// Apps cut off the internet on Wi-Fi, on mobile data or on both. Rules apply at once, without
// reconnecting, while protection is on.
@Composable
fun FirewallScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val rules by AppFirewall.rules.collectAsStateWithLifecycle()
    val active by DohVpnService.active.collectAsStateWithLifecycle()
    val activeExcluded by DohVpnService.activeExcluded.collectAsStateWithLifecycle()
    // Apps that bypass the tunnel never ask it for addresses, so they cannot be blocked here
    val savedExcluded = remember { prefs.excludedApps }
    // With root or Shizuku the system blocks the apps, with or without the tunnel
    val method = remember { prefs.firewallMethod }
    val bypassing = if (method != FirewallMethod.VPN) emptySet() else if (active != null) activeExcluded else savedExcluded
    val supported = AppFirewall.supported || method != FirewallMethod.VPN

    var apps by remember { mutableStateOf(lastAppList) }
    var search by rememberSaveable { mutableStateOf("") }
    var onlyBlocked by rememberSaveable { mutableStateOf(false) }
    var showHint by remember { mutableStateOf(!prefs.isHintDismissed(HINT_FIREWALL)) }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { loadApps(context) }.also { lastAppList = it }
    }

    val shown = remember(apps, search, onlyBlocked, rules) {
        val term = search.trim()
        apps.orEmpty().filter {
            (term.isEmpty() || it.label.contains(term, ignoreCase = true) || it.packageName.contains(term, ignoreCase = true)) &&
                (!onlyBlocked || it.packageName in rules.wifi || it.packageName in rules.mobile)
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!supported) {
                    HintCard(stringResource(R.string.fw_needs_q), icon = R.drawable.ic_alert, tint = Palette.Blocked)
                } else if (method != FirewallMethod.VPN) {
                    HintCard(
                        stringResource(if (method == FirewallMethod.ROOT) R.string.fw_hint_root else R.string.fw_hint_shizuku),
                        icon = if (method == FirewallMethod.ROOT) R.drawable.ic_root else R.drawable.ic_shizuku,
                    )
                } else {
                    AnimatedVisibility(visible = showHint, enter = Motion.expandIn, exit = Motion.collapseOut) {
                        HintCard(
                            stringResource(R.string.fw_hint),
                            icon = R.drawable.ic_tab_info,
                            onDismiss = {
                                showHint = false
                                prefs.dismissHint(HINT_FIREWALL)
                            },
                        )
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text(stringResource(R.string.apps_search)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 4.dp),
            )
        }

        item {
            Row(
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = !onlyBlocked,
                    onClick = { onlyBlocked = false },
                    label = { Text(stringResource(R.string.fw_filter_all)) },
                )
                FilterChip(
                    selected = onlyBlocked,
                    onClick = { onlyBlocked = true },
                    label = { Text(stringResource(R.string.fw_filter_blocked, rules.count)) },
                )
            }
        }

        if (apps == null) {
            item(key = "loading") { EmptyState(R.drawable.ic_tab_apps, stringResource(R.string.apps_loading)) }
        } else if (shown.isEmpty() && onlyBlocked) {
            item(key = "none") { EmptyState(R.drawable.ic_tab_block, stringResource(R.string.fw_none)) }
        }

        itemsIndexed(shown, key = { _, app -> app.packageName }, contentType = { _, _ -> "app" }) { index, app ->
            FirewallRow(
                modifier = Modifier.animateItem(),
                app = app,
                wifiBlocked = app.packageName in rules.wifi,
                mobileBlocked = app.packageName in rules.mobile,
                bypasses = app.packageName in bypassing,
                enabled = supported,
                first = index == 0,
                last = index == shown.lastIndex,
            ) { wifi, mobile -> AppFirewall.set(context, app.packageName, wifi, mobile) }
        }
    }
}

@Composable
private fun FirewallRow(
    modifier: Modifier,
    app: AppItem,
    wifiBlocked: Boolean,
    mobileBlocked: Boolean,
    bypasses: Boolean,
    enabled: Boolean,
    first: Boolean,
    last: Boolean,
    onChange: (wifi: Boolean, mobile: Boolean) -> Unit,
) {
    val status = when {
        bypasses -> R.string.fw_bypass
        wifiBlocked && mobileBlocked -> R.string.fw_blocked_both
        wifiBlocked -> R.string.fw_blocked_wifi
        mobileBlocked -> R.string.fw_blocked_mobile
        else -> R.string.fw_allowed
    }
    val blocked = !bypasses && (wifiBlocked || mobileBlocked)
    Column(
        modifier
            .fillMaxWidth()
            .background(groupedBackground, groupedShape(first = first, last = last))
    ) {
        if (!first) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 64.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIconImage(app.packageName)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(app.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    stringResource(status),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (blocked) Palette.Blocked else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val usable = enabled && !bypasses
            NetworkToggle(
                icon = R.drawable.ic_wifi,
                label = stringResource(R.string.fw_block_wifi),
                blocked = wifiBlocked && !bypasses,
                enabled = usable,
            ) { onChange(it, mobileBlocked) }
            Spacer(Modifier.width(6.dp))
            NetworkToggle(
                icon = R.drawable.ic_mobile_data,
                label = stringResource(R.string.fw_block_mobile),
                blocked = mobileBlocked && !bypasses,
                enabled = usable,
            ) { onChange(wifiBlocked, it) }
        }
    }
}

// One network: plain icon while the app may use it, red and struck through while it is blocked
@Composable
private fun NetworkToggle(@DrawableRes icon: Int, label: String, blocked: Boolean, enabled: Boolean, onToggle: (Boolean) -> Unit) {
    val tint = if (blocked) Palette.Blocked else Palette.Fg2
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (blocked) Palette.Blocked.copy(alpha = 0.14f) else Palette.CardHigh)
            .toggleable(value = blocked, enabled = enabled, role = Role.Switch, onValueChange = onToggle)
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .drawWithContent {
                drawContent()
                if (blocked) {
                    val inset = size.minDimension * 0.27f
                    drawLine(
                        color = Palette.Blocked,
                        start = Offset(inset, inset),
                        end = Offset(size.width - inset, size.height - inset),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun AppIconImage(packageName: String) {
    val context = LocalContext.current
    val iconPx = with(LocalDensity.current) { 40.dp.roundToPx() }
    val cacheKey = "$packageName@$iconPx"
    val icon by produceState<ImageBitmap?>(IconCache.get(cacheKey), cacheKey) {
        if (value != null) return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching { context.packageManager.getApplicationIcon(packageName).toImageBitmap(iconPx) }
                .getOrNull()
                ?.also { IconCache.put(cacheKey, it) }
        }
    }
    Box(Modifier.size(40.dp)) {
        icon?.let {
            Image(it, contentDescription = null, modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)))
        }
    }
}
