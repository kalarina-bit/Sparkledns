package cc.skysparkle.sparkledns

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class ActivityFilter(@StringRes val label: Int) {
    ALL(R.string.mon_all),
    BLOCKED(R.string.status_blocked),
    CACHED(R.string.status_cached),
    ERRORS(R.string.mon_errors),
}

private val TimeFormat = SimpleDateFormat("HH:mm:ss", Locale.ROOT)

// Colors of the company slices come from the theme, largest first; the rest is the track color.
// Amber is not among them: it always means "blocked".
private const val MAX_SLICES = 4

private class Slice(val label: String, val share: Float, val color: Color)

// One row of the log: every query for a domain, shown by its newest one, with the icon of the app
// that asked for it most recently. A data class, so a rebuilt list with the same groups counts
// as unchanged.
internal data class DomainGroup(val latest: QueryEntry, val types: List<Int>, val count: Int, val uid: Int)

// The log is newest first, so the first entry of a domain is its newest one and the groups come
// out in the order their domains were last asked for. Names differ only in letter case when a
// resolver randomizes it, so they are compared in lower case.
private fun groupByDomain(entries: List<QueryEntry>): List<DomainGroup> {
    class Builder(val latest: QueryEntry) {
        val types = LinkedHashSet<Int>()
        var count = 0
        var uid = -1
    }
    val groups = LinkedHashMap<String, Builder>()
    for (entry in entries) {
        val group = groups.getOrPut(entry.domain.lowercase(Locale.ROOT)) { Builder(entry) }
        group.types += entry.type
        group.count++
        if (group.uid < 0 && AppIcons.isApp(entry.uid)) group.uid = entry.uid
    }
    // Types in numeric order: A, then AAAA, then HTTPS
    return groups.values.map { DomainGroup(it.latest, it.types.sorted(), it.count, it.uid) }
}

@Composable
fun ActivityScreen(bottomPadding: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val custom by Blocklist.custom.collectAsStateWithLifecycle()
    val customSet = remember(custom) { custom.toHashSet() }
    val allowed by Blocklist.allowed.collectAsStateWithLifecycle()
    val allowedSet = remember(allowed) { allowed.toHashSet() }
    // The row whose details are open
    var opened by remember { mutableStateOf<DomainGroup?>(null) }

    var period by rememberSaveable { mutableStateOf(StatsPeriod.DAY) }
    var entries by remember { mutableStateOf(QueryLog.snapshot()) }
    var summary by remember { mutableStateOf(StatsStore.summary(period.hours)) }
    var filter by rememberSaveable { mutableStateOf(ActivityFilter.ALL) }
    var search by rememberSaveable { mutableStateOf("") }

    OnQueryLogChange {
        entries = QueryLog.snapshot()
        summary = StatsStore.summary(period.hours)
    }
    val statsVersion by StatsStore.version.collectAsStateWithLifecycle()
    LaunchedEffect(period, statsVersion) { summary = StatsStore.summary(period.hours) }

    // Filtered and grouped by domain again only when the log, the filter or the search changes,
    // and the list below is updated only when the result differs: new entries that the filter
    // hides change nothing
    val visible by remember {
        derivedStateOf(structuralEqualityPolicy()) {
            val term = search.trim()
            val matching = entries.filter { e ->
                val matchesFilter = when (filter) {
                    ActivityFilter.ALL -> true
                    ActivityFilter.BLOCKED -> e.status == QueryStatus.BLOCKED
                    ActivityFilter.CACHED -> e.status == QueryStatus.CACHED
                    ActivityFilter.ERRORS -> e.status == QueryStatus.FAILED
                }
                matchesFilter && (term.isEmpty() || e.domain.contains(term, ignoreCase = true))
            }
            groupByDomain(matching)
        }
    }
    val canClear by remember { derivedStateOf { entries.isNotEmpty() } }

    // Adds or removes an own domain and says in a toast what has changed
    fun edit(domain: String, @StringRes message: Int, action: (Context, String) -> Boolean) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) { tryEdit { action(context, domain) } }.getOrElse {
                showEditError(context, it)
                return@launch
            }
            val text = if (ok) context.getString(message, domain) else context.getString(R.string.bl_invalid)
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
        }
    }

    fun copy(domain: String) {
        context.getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("domain", domain))
    }

    val wide = windowWidth() >= WideLayoutWidth
    val side = sidePadding(windowWidth(), if (wide) MaxWideContentWidth else MaxContentWidth)
    val clear = {
        QueryLog.clear()
        entries = emptyList()
    }

    // The log rows, shared by the one- and two-column layouts
    val log: LazyListScope.() -> Unit = {
        item(key = "recent") {
            RecentHeader(canClear, clear, Modifier.padding(top = if (wide) 0.dp else 24.dp))
        }
        item(key = "search") {
            LogSearch(
                search = search,
                onSearch = { search = it },
                filter = filter,
                onFilter = { filter = it },
                modifier = Modifier.padding(top = 6.dp, bottom = 4.dp),
            )
        }
        if (visible.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    R.drawable.ic_tab_monitor,
                    stringResource(if (entries.isEmpty()) R.string.mon_empty else R.string.mon_no_match),
                )
            }
        }
        // Keyed by domain, so a new query for a domain moves its row to the top instead of adding one
        itemsIndexed(
            visible,
            key = { _, group -> "domain:" + group.latest.domain.lowercase(Locale.ROOT) },
            contentType = { _, _ -> "query" },
        ) { index, group ->
            val entry = group.latest
            QueryRow(
                modifier = Modifier.animateItem(),
                entry = entry,
                uid = group.uid,
                types = group.types,
                count = group.count,
                first = index == 0,
                blockedByMe = entry.domain in customSet,
                allowedByMe = entry.domain in allowedSet,
                onOpen = { opened = group },
            )
        }
    }

    if (wide) {
        Row(
            modifier = modifier.padding(horizontal = side),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(top = 16.dp, bottom = bottomPadding),
            ) {
                ActivityHeader(period) { period = it }
                ActivityStats(summary, Modifier.padding(top = 20.dp))
                CompanyCard(summary, entries, Modifier.padding(top = 20.dp))
            }
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                contentPadding = PaddingValues(top = 16.dp, bottom = bottomPadding),
                content = log,
            )
        }
    } else {
        LazyColumn(
            modifier = modifier,
            contentPadding = PaddingValues(start = side, end = side, top = 16.dp, bottom = bottomPadding),
        ) {
            item(key = "header") { ActivityHeader(period) { period = it } }
            item(key = "stats") { ActivityStats(summary, Modifier.padding(top = 20.dp)) }
            item(key = "companies") { CompanyCard(summary, entries, Modifier.padding(top = 20.dp)) }
            log()
        }
    }

    opened?.let { group ->
        val domain = group.latest.domain
        QuerySheet(
            group = group,
            blockedByMe = domain in customSet,
            allowedByMe = domain in allowedSet,
            onBlock = { edit(domain, R.string.mon_blocked_added, Blocklist::addCustom) },
            onUnblock = {
                edit(domain, R.string.mon_unblocked) { c, d ->
                    Blocklist.removeCustom(c, d)
                    true
                }
            },
            onAllow = { edit(domain, R.string.mon_allowed_added, Blocklist::addAllowed) },
            onDisallow = {
                edit(domain, R.string.mon_allowed_removed) { c, d ->
                    Blocklist.removeAllowed(c, d)
                    true
                }
            },
            onCopy = { copy(domain) },
            onDismiss = { opened = null },
        )
    }
}

@Composable
private fun ActivityHeader(period: StatsPeriod, onPeriod: (StatsPeriod) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ScreenTitle(stringResource(R.string.tab_activity), Modifier.weight(1f))
        PeriodChip(period, onPeriod)
    }
}

@Composable
private fun ActivityStats(summary: StatsSummary, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        StatBlock(formatCompact(summary.total), stringResource(R.string.stat_requests), Modifier.weight(1f))
        StatBlock(
            formatCompact(summary.blocked),
            stringResource(R.string.mon_blocked),
            Modifier.weight(1f),
            valueColor = Palette.Blocked,
        )
        StatBlock(stringResource(R.string.mon_ms, summary.avgLatencyMs), stringResource(R.string.stat_avg), Modifier.weight(1f))
        val cache = if (summary.total == 0L) 0 else summary.cached * 100 / summary.total
        StatBlock("$cache%", stringResource(R.string.mon_cached), Modifier.weight(1f))
    }
}

@Composable
private fun RecentHeader(canClear: Boolean, onClear: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.recent_title),
            color = Palette.Fg,
            fontFamily = DisplayFont,
            fontSize = 19.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.02).em,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onClear, enabled = canClear) {
            Icon(
                painterResource(R.drawable.ic_delete_sweep),
                contentDescription = stringResource(R.string.mon_clear),
                tint = Palette.Fg2,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun LogSearch(
    search: String,
    onSearch: (String) -> Unit,
    filter: ActivityFilter,
    onFilter: (ActivityFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    var menu by remember { mutableStateOf(false) }
    SearchField(
        value = search,
        onValueChange = onSearch,
        placeholder = stringResource(R.string.mon_search),
        modifier = modifier,
        trailing = {
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(
                        painterResource(R.drawable.ic_filter),
                        contentDescription = stringResource(R.string.filter),
                        tint = if (filter == ActivityFilter.ALL) Palette.Fg2 else Palette.Accent,
                        modifier = Modifier.size(18.dp),
                    )
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    ActivityFilter.entries.forEach { option ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    stringResource(option.label),
                                    color = if (option == filter) Palette.Accent else Palette.Fg,
                                    fontWeight = if (option == filter) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            },
                            onClick = {
                                onFilter(option)
                                menu = false
                            },
                        )
                    }
                }
            }
        },
    )
}

// Below this many requests the shares say more about chance than about habits
private const val MIN_COMPANY_REQUESTS = 50L

@Composable
private fun CompanyCard(summary: StatsSummary, recent: List<QueryEntry>, modifier: Modifier = Modifier) {
    val other = stringResource(R.string.companies_other)
    val tones = Palette.tones
    val slices = remember(summary, recent, other, tones) { companySlices(summary, recent, other, tones) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .appCard()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(R.string.companies_title), color = Palette.Fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.companies_desc), color = Palette.Fg2, fontSize = 12.sp, lineHeight = 17.sp)
        Spacer(Modifier.size(10.dp))
        if (summary.total < MIN_COMPANY_REQUESTS) {
            Text(
                stringResource(R.string.companies_wait, summary.total, MIN_COMPANY_REQUESTS),
                color = Palette.Fg3,
                fontSize = 13.sp,
            )
            LinearProgressIndicator(
                progress = { summary.total.toFloat() / MIN_COMPANY_REQUESTS },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 4.dp),
                color = Palette.Accent,
                trackColor = Palette.Track,
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Donut(slices, Modifier.size(104.dp))
                Spacer(Modifier.width(20.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    slices.forEach { slice ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(slice.color)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                slice.label,
                                color = Palette.Fg,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(percentLabel(slice.share), color = Palette.Fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

// Whole percents; a sliver above zero shows as "<1%" rather than "0%"
private fun percentLabel(share: Float): String {
    val percent = share * 100f
    return if (percent < 1f) "<1%" else "${Math.round(percent)}%"
}

// Shares of the known companies over the period. The statistics keep no domains, so the share
// left over is split by the names of the recent queries to other domains, from the log in memory.
// Then the four largest slices and everything else; empty slices are left out.
private fun companySlices(
    summary: StatsSummary,
    recent: List<QueryEntry>,
    otherLabel: String,
    tones: Tones,
): List<Slice> {
    if (summary.total == 0L) return emptyList()
    val shares = HashMap<String, Float>()
    for (company in Company.entries) {
        val count = summary.companies[company.ordinal]
        if (count > 0) shares[company.label] = count.toFloat() / summary.total
    }
    val unknownShare = (1f - shares.values.sum()).coerceAtLeast(0f)
    val names = HashMap<String, Int>()
    var unknownCount = 0
    for (entry in recent) {
        if (Companies.of(entry.domain) != null) continue
        unknownCount++
        Companies.nameOf(entry.domain)?.let { names.merge(it, 1, Int::plus) }
    }
    // Queries without a name (local names, reverse lookups) stay in the rest
    if (unknownCount > 0) {
        for ((name, count) in names) shares.merge(name, unknownShare * count / unknownCount, Float::plus)
    }
    val slices = shares.entries
        .sortedByDescending { it.value }
        .take(MAX_SLICES)
        .mapIndexed { index, (label, share) -> Slice(label, share, tones.shares[index]) }
    val rest = (1f - slices.sumOf { it.share.toDouble() }.toFloat()).coerceAtLeast(0f)
    return if (rest >= 0.005f) slices + Slice(otherLabel, rest, tones.track) else slices
}

@Composable
private fun Donut(slices: List<Slice>, modifier: Modifier = Modifier) {
    // The ring's geometry is worked out when the size changes, not every frame
    Spacer(
        modifier.drawWithCache {
            val width = 14.dp.toPx()
            val stroke = Stroke(width = width)
            val diameter = size.minDimension - width
            val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
            val arcSize = Size(diameter, diameter)
            onDrawBehind {
                drawArc(Palette.Track, 0f, 360f, useCenter = false, topLeft = topLeft, size = arcSize, style = stroke)
                var start = -90f
                slices.forEach { slice ->
                    val sweep = slice.share * 360f
                    if (sweep > 0f) {
                        drawArc(slice.color, start, sweep, useCenter = false, topLeft = topLeft, size = arcSize, style = stroke)
                    }
                    start += sweep
                }
            }
        }
    )
}

@Composable
private fun QueryRow(
    modifier: Modifier,
    entry: QueryEntry,
    uid: Int,
    types: List<Int>,
    count: Int,
    first: Boolean,
    blockedByMe: Boolean,
    allowedByMe: Boolean,
    onOpen: () -> Unit,
) {
    val (avatarBackground, avatarColor) = when (entry.status) {
        QueryStatus.BLOCKED -> Palette.AmberSoft to Palette.Blocked
        QueryStatus.CACHED -> CachedColor.copy(alpha = 0.14f) to CachedColor
        QueryStatus.FAILED -> WarningColor.copy(alpha = 0.14f) to WarningColor
        QueryStatus.OK -> Palette.AccentSoft to Palette.Fg
    }
    val detail = when (entry.status) {
        QueryStatus.OK -> if (allowedByMe) stringResource(R.string.status_exception) else stringResource(R.string.mon_ms, entry.latencyMs)
        QueryStatus.CACHED -> stringResource(if (allowedByMe) R.string.status_exception else R.string.status_cached)
        QueryStatus.BLOCKED -> stringResource(
            when {
                entry.byFirewall -> R.string.fw_title
                blockedByMe -> R.string.bl_my
                else -> R.string.tab_blocklist
            }
        )
        QueryStatus.FAILED -> stringResource(R.string.status_failed)
    }
    // "A, AAAA, HTTPS · ×3 · 256 ms"; the status and time are those of the newest query
    val typeNames = types.joinToString(", ") { DnsMessage.typeName(it) }
    val summary = if (count > 1) "$typeNames · ×$count · $detail" else "$typeNames · $detail"

    Box(modifier.fillMaxWidth()) {
        Column {
            if (!first) HorizontalDivider(color = Palette.Line)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpen)
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // The app that asked; Android 9 and older, and Android itself, keep the letter
                val app = rememberAppIcon(uid, 34.dp)
                if (app != null) {
                    Image(
                        app.icon,
                        contentDescription = app.app.label,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(9.dp)),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(avatarBackground),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(initialOf(entry.domain), color = avatarColor, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        entry.domain,
                        color = Palette.Fg,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        summary,
                        color = Palette.Fg3,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Column(horizontalAlignment = Alignment.End) {
                    if (entry.status == QueryStatus.BLOCKED) {
                        StatusPill(R.string.status_blocked, Palette.Blocked, Palette.AmberSoft)
                    } else if (entry.status == QueryStatus.FAILED) {
                        Text(stringResource(R.string.status_failed), color = WarningColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Text(TimeFormat.format(Date(entry.time)), color = Palette.Fg3, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun StatusPill(@StringRes label: Int, color: Color, background: Color, modifier: Modifier = Modifier) {
    Text(
        stringResource(label),
        color = color,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(background)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

// What the lookup of the reason has found so far
private sealed interface Reason {
    data object Loading : Reason
    class Found(val reason: BlockReason?) : Reason
}

// Everything about one row of the log: who asked, when, and for a blocked domain which list has
// caught it. From here the domain can be blocked or let through for good.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuerySheet(
    group: DomainGroup,
    blockedByMe: Boolean,
    allowedByMe: Boolean,
    onBlock: () -> Unit,
    onUnblock: () -> Unit,
    onAllow: () -> Unit,
    onDisallow: () -> Unit,
    onCopy: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Palette.Card,
        contentColor = Palette.Fg,
    ) {
        QueryDetails(group, blockedByMe, allowedByMe, onBlock, onUnblock, onAllow, onDisallow, onCopy, onDismiss)
    }
}

@Composable
internal fun QueryDetails(
    group: DomainGroup,
    blockedByMe: Boolean,
    allowedByMe: Boolean,
    onBlock: () -> Unit,
    onUnblock: () -> Unit,
    onAllow: () -> Unit,
    onDisallow: () -> Unit,
    onCopy: () -> Unit,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val entry = group.latest
    val blocked = entry.status == QueryStatus.BLOCKED
    val reason by produceState<Reason>(Reason.Loading, entry.domain) {
        if (!blocked || entry.byFirewall) return@produceState
        value = Reason.Found(withContext(Dispatchers.IO) { runCatching { Blocklist.reasonFor(context, entry.domain) }.getOrNull() })
    }
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 22.dp, end = 22.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        when (entry.status) {
            QueryStatus.BLOCKED -> StatusPill(R.string.status_blocked, Palette.Blocked, Palette.AmberSoft)
            QueryStatus.FAILED -> StatusPill(R.string.status_failed, Palette.Warn, Palette.Warn.copy(alpha = 0.14f))
            QueryStatus.OK, QueryStatus.CACHED -> StatusPill(
                if (allowedByMe) R.string.status_exception else R.string.fw_allowed, Palette.Good, Palette.Good.copy(alpha = 0.14f),
            )
        }
        Text(
            entry.domain,
            color = Palette.Fg,
            fontFamily = DisplayFont,
            fontSize = 23.sp,
            lineHeight = 28.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.03).em,
        )

        Column {
            if (blocked) {
                val found = (reason as? Reason.Found)?.reason
                val by = when {
                    entry.byFirewall -> stringResource(R.string.fw_title)
                    reason is Reason.Loading -> "…"
                    found == null -> stringResource(R.string.detail_changed)
                    else -> (listOfNotNull(if (found.own) stringResource(R.string.bl_my) else null) + found.lists.map(::listTitle))
                        .joinToString("\n")
                }
                DetailRow(stringResource(R.string.detail_blocked_by), by)
                if (found != null && found.rule != entry.domain.lowercase(Locale.ROOT)) {
                    DetailRow(stringResource(R.string.detail_rule), found.rule)
                }
            }
            rememberAppIcon(group.uid, 34.dp)?.let { DetailRow(stringResource(R.string.detail_app), it.app.label) }
            DetailRow(stringResource(R.string.detail_time), TimeFormat.format(Date(entry.time)))
            if (group.count > 1) DetailRow(stringResource(R.string.stat_requests), formatCount(group.count.toLong()))
            DetailRow(stringResource(R.string.detail_type), group.types.joinToString(", ") { DnsMessage.typeName(it) })
            if (entry.status == QueryStatus.OK) {
                DetailRow(stringResource(R.string.detail_answer), stringResource(R.string.mon_ms, entry.latencyMs))
            }
        }

        // One main action for the state the domain is in, and copying next to it
        val act = { action: () -> Unit ->
            action()
            onDone()
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val main = Modifier.weight(1f).height(50.dp)
            val shape = RoundedCornerShape(16.dp)
            when {
                entry.byFirewall -> Unit
                blockedByMe -> Button({ act(onUnblock) }, main, shape = shape) { ActionLabel(R.string.mon_unblock) }
                allowedByMe -> OutlinedButton({ act(onDisallow) }, main, shape = shape) { ActionLabel(R.string.mon_disallow) }
                blocked -> Button({ act(onAllow) }, main, shape = shape) { ActionLabel(R.string.mon_allow) }
                else -> Button({ act(onBlock) }, main, shape = shape) { ActionLabel(R.string.mon_block) }
            }
            if (entry.byFirewall) {
                OutlinedButton({ act(onCopy) }, main, shape = shape) { ActionLabel(R.string.copy) }
            } else {
                // Only the sign, so the main action has room for its words in every language
                OutlinedButton({ act(onCopy) }, Modifier.size(50.dp), shape = shape, contentPadding = PaddingValues(0.dp)) {
                    Icon(painterResource(R.drawable.ic_copy), stringResource(R.string.copy), Modifier.size(20.dp))
                }
            }
        }
    }
}

@Composable
private fun ActionLabel(@StringRes text: Int) {
    Text(stringResource(text), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun DetailRow(label: String, value: String) {
    Column {
        HorizontalDivider(color = Palette.Line)
        Row(Modifier.padding(vertical = 11.dp), verticalAlignment = Alignment.Top) {
            Text(label, color = Palette.Fg3, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.weight(0.8f))
            Spacer(Modifier.width(12.dp))
            Text(value, color = Palette.Fg, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1.2f))
        }
    }
}

// First letter of the main part of a domain: "a" for app-measurement.com, "g" for www.google.com
private fun initialOf(domain: String): String {
    val parts = domain.split('.').filter { it.isNotEmpty() }
    val main = if (parts.size >= 2) parts[parts.size - 2] else parts.firstOrNull().orEmpty()
    return main.firstOrNull { it.isLetterOrDigit() }?.toString() ?: "·"
}
