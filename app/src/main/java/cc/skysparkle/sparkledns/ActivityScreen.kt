package cc.skysparkle.sparkledns

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.annotation.DrawableRes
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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

// Colors of the company slices, then the rest: shades from white to graphite
private val SliceColors = listOf(Palette.Accent, Color(0xFFB9B9C0), Color(0xFF84848C), Color(0xFF5A5A62))
private val OtherColor = Palette.Track

private class Slice(val label: String, val share: Float, val color: Color)

// One row of the log: every query for a domain, shown by its newest one, with the icon of the app
// that asked for it most recently. A data class, so a rebuilt list with the same groups counts
// as unchanged.
private data class DomainGroup(val latest: QueryEntry, val types: List<Int>, val count: Int, val uid: Int)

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

    fun toggleBlock(domain: String, unblock: Boolean) {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                tryEdit {
                    if (unblock) {
                        Blocklist.removeCustom(context, domain)
                        true
                    } else {
                        Blocklist.addCustom(context, domain)
                    }
                }
            }
            val ok = result.getOrElse {
                showEditError(context, it)
                return@launch
            }
            val message = when {
                !ok -> context.getString(R.string.bl_invalid)
                unblock -> context.getString(R.string.mon_unblocked, domain)
                else -> context.getString(R.string.mon_blocked_added, domain)
            }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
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
            val blockedByMe = entry.domain in customSet
            QueryRow(
                modifier = Modifier.animateItem(),
                entry = entry,
                uid = group.uid,
                types = group.types,
                count = group.count,
                first = index == 0,
                blockedByMe = blockedByMe,
                onBlock = { toggleBlock(entry.domain, unblock = false) },
                onUnblock = { toggleBlock(entry.domain, unblock = true) },
                onCopy = { copy(entry.domain) },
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
        StatBlock(formatCompact(summary.blocked), stringResource(R.string.mon_blocked), Modifier.weight(1f))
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
            fontSize = 17.sp,
            fontWeight = FontWeight.ExtraBold,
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
                                    fontWeight = if (option == filter) FontWeight.Bold else FontWeight.Normal,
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
    val slices = remember(summary, recent, other) { companySlices(summary, recent, other) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .appCard()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(R.string.companies_title), color = Palette.Fg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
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
                            Text(percentLabel(slice.share), color = Palette.Fg, fontSize = 12.sp, fontWeight = FontWeight.Bold)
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
private fun companySlices(summary: StatsSummary, recent: List<QueryEntry>, otherLabel: String): List<Slice> {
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
        .take(SliceColors.size)
        .mapIndexed { index, (label, share) -> Slice(label, share, SliceColors[index]) }
    val rest = (1f - slices.sumOf { it.share.toDouble() }.toFloat()).coerceAtLeast(0f)
    return if (rest >= 0.005f) slices + Slice(otherLabel, rest, OtherColor) else slices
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
                drawArc(OtherColor, 0f, 360f, useCenter = false, topLeft = topLeft, size = arcSize, style = stroke)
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
    onBlock: () -> Unit,
    onUnblock: () -> Unit,
    onCopy: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val (avatarBackground, avatarColor) = when (entry.status) {
        QueryStatus.BLOCKED -> Palette.Blocked.copy(alpha = 0.14f) to Palette.Blocked
        QueryStatus.CACHED -> CachedColor.copy(alpha = 0.14f) to CachedColor
        QueryStatus.FAILED -> WarningColor.copy(alpha = 0.14f) to WarningColor
        QueryStatus.OK -> Color(0xFF2A2C33) to Palette.Fg
    }
    val detail = when (entry.status) {
        QueryStatus.OK -> stringResource(R.string.mon_ms, entry.latencyMs)
        QueryStatus.CACHED -> stringResource(R.string.status_cached)
        QueryStatus.BLOCKED -> stringResource(if (blockedByMe) R.string.bl_my else R.string.tab_blocklist)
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
                    .clickable { menu = true }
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
                        Text(initialOf(entry.domain), color = avatarColor, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        entry.domain,
                        color = Palette.Fg,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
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
                        Text(stringResource(R.string.status_blocked), color = Palette.Blocked, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    } else if (entry.status == QueryStatus.FAILED) {
                        Text(stringResource(R.string.status_failed), color = WarningColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    Text(TimeFormat.format(Date(entry.time)), color = Palette.Fg3, fontSize = 12.sp)
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (blockedByMe) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.mon_unblock)) },
                    leadingIcon = { MenuIcon(R.drawable.ic_check) },
                    onClick = {
                        menu = false
                        onUnblock()
                    },
                )
            } else if (entry.status != QueryStatus.BLOCKED) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.mon_block)) },
                    leadingIcon = { MenuIcon(R.drawable.ic_tab_block) },
                    onClick = {
                        menu = false
                        onBlock()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.copy)) },
                leadingIcon = { MenuIcon(R.drawable.ic_copy) },
                onClick = {
                    menu = false
                    onCopy()
                },
            )
        }
    }
}

@Composable
private fun MenuIcon(@DrawableRes icon: Int) {
    Icon(painterResource(icon), contentDescription = null, tint = Palette.Fg2, modifier = Modifier.size(20.dp))
}

// First letter of the main part of a domain: "a" for app-measurement.com, "g" for www.google.com
private fun initialOf(domain: String): String {
    val parts = domain.split('.').filter { it.isNotEmpty() }
    val main = if (parts.size >= 2) parts[parts.size - 2] else parts.firstOrNull().orEmpty()
    return main.firstOrNull { it.isLetterOrDigit() }?.toString() ?: "·"
}
