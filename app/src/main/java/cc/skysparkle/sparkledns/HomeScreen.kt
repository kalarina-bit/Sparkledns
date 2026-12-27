package cc.skysparkle.sparkledns

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val HOUR_MS = 3_600_000L

// One bar of the chart: an hour, or a day in the 7-day view
private data class Bar(val total: Long, val blocked: Long)

// Bars with the labels under them: the first hour of the day view, or every day of the week.
// A refresh that brings equal data leaves the chart alone.
private data class Chart(val period: StatsPeriod, val bars: List<Bar>, val labels: List<String>)

private fun chartLabelStyle(color: Color) = TextStyle(color = color, fontSize = 10.sp)

@Composable
fun HomeScreen(
    bottomPadding: Dp,
    onOpenBlocklist: () -> Unit,
    onOpenServers: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val active by DohVpnService.active.collectAsStateWithLifecycle()
    val running = active != null
    val lists by Blocklist.lists.collectAsStateWithLifecycle()
    val total by Blocklist.total.collectAsStateWithLifecycle()
    val blocking by Blocklist.enabled.collectAsStateWithLifecycle()
    val listsReady by Blocklist.ready.collectAsStateWithLifecycle()
    val download by Blocklist.busy.collectAsStateWithLifecycle()
    val downloadError by Blocklist.error.collectAsStateWithLifecycle()

    var period by rememberSaveable { mutableStateOf(StatsPeriod.DAY) }
    var summary by remember { mutableStateOf(StatsStore.summary(period.hours)) }
    var chartData by remember { mutableStateOf(buildChart(period)) }
    // The trackers stuck in the stone; each keeps its place while newer ones come in
    var caught by remember { mutableStateOf(trap(emptyList(), latestCaught())) }
    fun refreshStats() {
        summary = StatsStore.summary(period.hours)
        chartData = buildChart(period)
        caught = trap(caught, latestCaught())
    }
    OnQueryLogChange { refreshStats() }
    val statsVersion by StatsStore.version.collectAsStateWithLifecycle()
    LaunchedEffect(statsVersion, period) { refreshStats() }

    // The server is picked in Settings; this screen is composed anew each time it is shown
    val selected = remember { prefs.resolve() }
    val canConnect = selected.url.toHttpUrlOrNull()?.isHttps == true
    val needsKey = selected.id == Providers.DEFAULT_ID && !canConnect
    val shown = active ?: selected
    val standIn by DohVpnService.standIn.collectAsStateWithLifecycle()
    val paused = rememberPaused()
    val usesHttp3 = shown.http3 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE

    val crashReport by CrashLog.report.collectAsStateWithLifecycle()
    val shownReport = rememberLast(crashReport).orEmpty() // kept while the card animates out
    // Strict Private DNS makes Android ignore the VPN's DNS server; followed while Home is visible
    val privateDnsHost by remember { privateDnsHosts(context) }.collectAsStateWithLifecycle(initialValue = null)

    var busy by rememberVpnBusy(active)

    val vpnPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (it.resultCode == Activity.RESULT_OK) sendAction(context, DohVpnService.ACTION_START)
        else busy = false
    }

    fun connectVpn() {
        val permission = VpnService.prepare(context)
        if (permission != null) vpnPermission.launch(permission)
        else sendAction(context, DohVpnService.ACTION_START)
    }

    // The status notification is optional: connect whatever the user answers
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { connectVpn() }

    fun toggle() {
        if (busy) return
        busy = true
        haptics.performHapticFeedback(if (running) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
        if (running) {
            sendAction(context, DohVpnService.ACTION_STOP)
            return
        }
        val needsNotificationPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needsNotificationPermission) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        else connectVpn()
    }

    // What the blocklist card offers: nothing, switching blocking back on, or a first list
    val proList = lists.firstOrNull { it.url == HAGEZI_PRO_URL }
    val offer = when {
        !listsReady -> BlocklistOffer.NONE
        !blocking -> BlocklistOffer.SWITCH_ON
        total == 0 && lists.none { it.enabled } -> BlocklistOffer.FIRST_LIST
        else -> BlocklistOffer.NONE
    }
    fun acceptOffer() {
        when (offer) {
            BlocklistOffer.SWITCH_ON -> Blocklist.setEnabled(context, true)
            BlocklistOffer.FIRST_LIST ->
                if (proList != null) scope.editBlocklist(context) { Blocklist.setListEnabled(context, HAGEZI_PRO_URL, true) }
                else Blocklist.download(context, HAGEZI_PRO_URL)
            BlocklistOffer.NONE -> Unit
        }
    }

    val wide = windowWidth() >= WideLayoutWidth
    val side = sidePadding(windowWidth(), if (wide) MaxWideContentWidth else MaxContentWidth)
    // A tall screen gets a taller chart instead of empty space under the content
    val chartHeight = if (wide) {
        (windowHeight() - 420.dp).coerceIn(160.dp, 360.dp)
    } else {
        (windowHeight() - 760.dp).coerceIn(140.dp, 240.dp)
    }

    // The stone leaves room for the buttons and the numbers on a small phone
    val stoneWidth = (windowHeight() * 0.36f).coerceIn(200.dp, 330.dp)

    val status: @Composable () -> Unit = {
        StatusHeader(
            running = running,
            text = when {
                !running -> stringResource(R.string.home_off_desc)
                standIn != null -> stringResource(R.string.home_via_backup, standIn!!.displayName(context))
                else -> stringResource(R.string.home_via, shown.displayName(context)) + if (usesHttp3) " · HTTP/3" else ""
            },
            onOpenServers = onOpenServers,
        )
        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            AmberStone(
                on = running,
                resting = paused,
                caught = if (paused) emptyList() else caught,
                enabled = !busy && (running || canConnect),
                description = stringResource(if (running) R.string.disconnect else R.string.connect),
                onToggle = ::toggle,
                modifier = Modifier.width(stoneWidth),
            )
            val hint = when {
                !running -> stringResource(R.string.stone_hint_off)
                paused -> null
                blocking && total > 0 && caught.all { it == null } -> stringResource(R.string.stone_empty)
                else -> null
            }
            if (hint != null) {
                Text(hint, color = Palette.Fg3, fontSize = 13.sp, lineHeight = 18.sp, textAlign = TextAlign.Center)
            }
            StoneActions(
                running = running,
                paused = paused,
                canPause = blocking && total > 0,
                enabled = !busy && (running || canConnect),
                onToggle = ::toggle,
            )
        }
        if (needsKey && !running) {
            HintCard(
                text = stringResource(R.string.key_needed),
                icon = R.drawable.ic_alert,
                tint = Palette.Amber,
                action = { TextButton(onClick = onOpenServers) { Text(stringResource(R.string.key_add)) } },
            )
        }
        PrivateDnsWarning(privateDnsHost, prefs)
    }
    val stats: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StatBlock(formatCompact(summary.total), stringResource(R.string.stat_requests), Modifier.weight(1f))
            StatBlock(
                formatCompact(summary.blocked),
                stringResource(R.string.mon_blocked),
                Modifier.weight(1f),
                valueColor = Palette.Blocked,
            )
            StatBlock(stringResource(R.string.mon_ms, summary.avgLatencyMs), stringResource(R.string.stat_avg), Modifier.weight(1f))
        }
    }
    val chart: @Composable () -> Unit = {
        ChartSection(chartData, period, chartHeight, onPeriod = { period = it })
    }
    val blocklist: @Composable () -> Unit = {
        BlocklistCard(
            info = stringResource(R.string.home_lists_info, lists.count { it.enabled }, formatCount(total.toLong())),
            offer = offer,
            downloading = download == HAGEZI_PRO_URL,
            error = if (offer == BlocklistOffer.FIRST_LIST) downloadError else null,
            canAccept = download == null,
            onAccept = ::acceptOffer,
            onClick = onOpenBlocklist,
        )
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(start = side, end = side, top = 16.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        AnimatedVisibility(visible = crashReport != null, enter = Motion.expandIn, exit = Motion.collapseOut) {
            CrashCard(
                report = shownReport,
                onCopy = {
                    context.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("Skysparkle DNS crash", shownReport))
                },
                onDismiss = { CrashLog.clear(context) },
            )
        }

        if (wide) {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    status()
                    blocklist()
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    stats()
                    chart()
                }
            }
        } else {
            status()
            stats()
            chart()
            blocklist()
        }
    }
}

// Names of the trackers blocked last, newest first. Apps cut off by the firewall are left out:
// their domains are not trackers.
private fun latestCaught(): List<String> = QueryLog.snapshot().asSequence()
    .filter { it.status == QueryStatus.BLOCKED && !it.byFirewall }
    .map { caughtLabel(it.domain) }
    .distinct()
    .take(CAUGHT_SLOTS)
    .toList()

// True during a break from blocking; turns false by itself when the break is over
@Composable
internal fun rememberPaused(): Boolean {
    val until by Pause.until.collectAsStateWithLifecycle()
    val paused by produceState(Pause.isActive(), until) {
        value = Pause.isActive()
        while (value) {
            delay(Pause.remaining().coerceIn(200L, 60_000L))
            value = Pause.isActive()
        }
    }
    return paused
}

// Whether the phone is protected and through which server; tapping it opens the server list
@Composable
private fun StatusHeader(running: Boolean, text: String, onOpenServers: () -> Unit) {
    Column {
        AnimatedContent(
            targetState = running,
            transitionSpec = { fadeIn(Motion.enterFade) togetherWith fadeOut(Motion.exitFade) },
            label = "status",
        ) { on ->
            Text(
                stringResource(if (on) R.string.home_protected else R.string.home_unprotected),
                color = Palette.Fg,
                fontFamily = DisplayFont,
                fontSize = 30.sp,
                lineHeight = 34.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.035).em,
            )
        }
        val dot by animateColorAsState(if (running) Palette.Amber else Palette.Track, Motion.color, label = "dot")
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClickLabel = stringResource(R.string.change_server), onClick = onOpenServers)
                .heightIn(min = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .drawBehind { drawRect(dot) }
            )
            Spacer(Modifier.width(9.dp))
            Text(
                text,
                color = Palette.Fg2,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(2.dp))
            Chevron(Modifier.size(16.dp))
        }
    }
}

// Buttons under the stone: connect, or a break from blocking and disconnect
@Composable
private fun StoneActions(running: Boolean, paused: Boolean, canPause: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    if (!running) {
        Button(onClick = onToggle, enabled = enabled, shape = shape, modifier = Modifier.fillMaxWidth().height(52.dp)) {
            Text(stringResource(R.string.connect), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
        return
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AnimatedVisibility(visible = paused, enter = Motion.expandIn, exit = Motion.collapseOut) {
            // Keeps its text while it animates out
            val end = rememberLast(if (paused) Pause.endTime(context) else null).orEmpty()
            Text(
                stringResource(R.string.paused_until, end),
                color = Palette.Fg,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(Palette.AmberSoft)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (paused) {
                Button(onClick = Pause::stop, shape = shape, modifier = Modifier.weight(1f).height(48.dp)) {
                    Text(stringResource(R.string.resume), fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            } else if (canPause) {
                Box(Modifier.weight(1f)) {
                    OutlinedButton(onClick = { menu = true }, shape = shape, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                        Icon(painterResource(R.drawable.ic_pause), contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.pause), maxLines = 1)
                    }
                    PauseMenu(expanded = menu, onDismiss = { menu = false })
                }
            }
            OutlinedButton(
                onClick = onToggle,
                enabled = enabled,
                shape = shape,
                modifier = Modifier.weight(1f).height(48.dp),
            ) {
                Text(stringResource(R.string.disconnect), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun PauseMenu(expanded: Boolean, onDismiss: () -> Unit) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.widthIn(max = 260.dp).padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp)) {
            Text(stringResource(R.string.pause_title), color = Palette.Fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.pause_text), color = Palette.Fg2, fontSize = 13.sp, lineHeight = 18.sp)
        }
        Pause.Minutes.forEach { minutes ->
            DropdownMenuItem(
                text = {
                    Text(
                        if (minutes < 60) stringResource(R.string.pause_minutes, minutes) else stringResource(R.string.pause_hour),
                        fontSize = 15.sp,
                    )
                },
                onClick = {
                    onDismiss()
                    Pause.start(minutes)
                },
            )
        }
    }
}

@Composable
private fun PrivateDnsWarning(privateDnsHost: String?, prefs: Prefs) {
    val context = LocalContext.current
    val shownHost = rememberLast(privateDnsHost).orEmpty()
    var dismissedHost by remember { mutableStateOf(prefs.dismissedPrivateDns) }
    AnimatedVisibility(
        visible = privateDnsHost != null && privateDnsHost != dismissedHost,
        enter = Motion.expandIn,
        exit = Motion.collapseOut,
    ) {
        HintCard(
            text = stringResource(R.string.hint, shownHost),
            icon = R.drawable.ic_alert,
            tint = WarningColor,
            action = {
                TextButton(onClick = { openNetworkSettings(context) }) { Text(stringResource(R.string.open_settings)) }
            },
            onDismiss = {
                dismissedHost = shownHost
                prefs.dismissedPrivateDns = shownHost
            },
        )
    }
}

@Composable
fun StatBlock(value: String, label: String, modifier: Modifier = Modifier, valueColor: Color = Palette.Fg) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            value,
            color = valueColor,
            fontFamily = DisplayFont,
            fontSize = 22.sp,
            lineHeight = 28.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.03).em,
            maxLines = 1,
        )
        // Long labels get a little smaller on narrow phones instead of being cut
        Text(
            label,
            color = Palette.Fg2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 12.sp, stepSize = 0.5.sp),
        )
    }
}

@Composable
private fun ChartSection(chart: Chart, period: StatsPeriod, height: Dp, onPeriod: (StatsPeriod) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PeriodChip(period, onPeriod)
            Spacer(Modifier.weight(1f))
            LegendItem(stringResource(R.string.stat_requests), Palette.Bar)
            Spacer(Modifier.width(14.dp))
            LegendItem(stringResource(R.string.mon_blocked), Palette.Amber)
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(height),
            contentAlignment = Alignment.Center,
        ) {
            if (chart.bars.all { it.total == 0L }) {
                Text(
                    stringResource(R.string.chart_empty),
                    color = Palette.Fg3,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
            } else {
                TrafficChart(chart.bars, Modifier.fillMaxWidth().height(height))
            }
        }
        // Hours: first hour on the left, now on the right. Days: a label under every bar.
        Row(Modifier.fillMaxWidth()) {
            if (chart.period == StatsPeriod.DAY) {
                Text(chart.labels.firstOrNull().orEmpty(), color = Palette.Fg3, fontSize = 11.sp, modifier = Modifier.weight(1f))
                Text(stringResource(R.string.chart_now), color = Palette.Fg3, fontSize = 11.sp)
            } else {
                chart.labels.forEachIndexed { index, label ->
                    Text(
                        label,
                        color = if (index == chart.labels.lastIndex) Palette.Fg else Palette.Fg3,
                        fontSize = 11.sp,
                        maxLines = 1,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun LegendItem(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(8.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(color)
        )
        Spacer(Modifier.width(6.dp))
        Text(label, color = Palette.Fg2, fontSize = 11.sp)
    }
}

// One bar per hour or day: requests with the blocked part, in amber, at the bottom.
// Empty slots show a short stub, so a mostly empty day reads as empty instead of broken.
@Composable
private fun TrafficChart(bars: List<Bar>, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val labelStyle = chartLabelStyle(Palette.Fg3)
    // Scale, grid and grid labels are worked out when the bars or the size change, not every frame
    Spacer(
        modifier.drawWithCache {
            val n = bars.size
            if (n == 0) return@drawWithCache onDrawBehind {}
            val maxValue = niceCeiling(bars.maxOf { it.total }.coerceAtLeast(1L))
            val top = 16.dp.toPx()
            val base = size.height - 2.dp.toPx()
            val span = base - top
            val slot = size.width / n
            val barWidth = (slot * if (n > 10) 0.62f else 0.5f).coerceAtLeast(2.dp.toPx())
            val radius = CornerRadius((barWidth / 2).coerceAtMost(4.dp.toPx()))
            val stub = 2.dp.toPx()
            val minBar = 4.dp.toPx()
            val minBlocked = 2.dp.toPx()
            val gridWidth = 1.dp.toPx()
            val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx()))
            fun height(value: Long) = value.toFloat() / maxValue * span

            val grid = listOf(maxValue / 2, maxValue).filter { it > 0 }.map { value ->
                val y = base - height(value)
                val labelTop = y - 14.dp.toPx()
                // The same constraints drawText() would use for a label at this spot
                val label = measurer.measure(
                    text = formatCompact(value),
                    style = labelStyle,
                    constraints = Constraints(
                        maxWidth = ceil(size.width).roundToInt().coerceAtLeast(0),
                        maxHeight = ceil(size.height - labelTop).roundToInt().coerceAtLeast(0),
                    ),
                    layoutDirection = layoutDirection,
                    density = this,
                )
                GridLine(y, labelTop, label)
            }

            onDrawBehind {
                grid.forEach { line ->
                    drawLine(
                        color = Palette.Line,
                        start = Offset(0f, line.y),
                        end = Offset(size.width, line.y),
                        strokeWidth = gridWidth,
                        pathEffect = dash,
                    )
                    drawText(line.label, topLeft = Offset(0f, line.labelTop))
                }

                bars.forEachIndexed { index, bar ->
                    val x = index * slot + (slot - barWidth) / 2
                    if (bar.total == 0L) {
                        drawRoundRect(Palette.Line, Offset(x, base - stub), Size(barWidth, stub), CornerRadius(stub / 2))
                        return@forEachIndexed
                    }
                    val current = index == n - 1
                    val h = height(bar.total).coerceAtLeast(minBar)
                    drawRoundRect(
                        if (current) Palette.Accent else Palette.Bar,
                        Offset(x, base - h),
                        Size(barWidth, h),
                        radius,
                    )
                    if (bar.blocked > 0) {
                        val hb = height(bar.blocked).coerceIn(minBlocked, h)
                        if (hb >= h - radius.x) {
                            drawRoundRect(Palette.Amber, Offset(x, base - hb), Size(barWidth, hb), radius)
                        } else {
                            drawRect(Palette.Amber, Offset(x, base - hb), Size(barWidth, hb))
                        }
                    }
                }
            }
        }
    )
}

private class GridLine(val y: Float, val labelTop: Float, val label: TextLayoutResult)

// 1, 2 or 5 times a power of ten, at least [value]: keeps the grid labels round
private fun niceCeiling(value: Long): Long {
    var magnitude = 1L
    while (magnitude * 10 <= value) magnitude *= 10
    for (factor in longArrayOf(1, 2, 5)) {
        if (factor * magnitude >= value) return factor * magnitude
    }
    return 10 * magnitude
}

// Date formats of the chart for the current locale and time zone. The chart is refreshed up to
// once a second, so they are kept rather than built anew each time. Main thread only.
private class ChartFormats(val locale: Locale, val zone: String) {
    val hour = SimpleDateFormat("HH:00", locale)
    val day = SimpleDateFormat("EEE", locale)
}

private var chartFormats: ChartFormats? = null

private fun chartFormats(): ChartFormats {
    val locale = Locale.getDefault()
    val zone = TimeZone.getDefault().id
    return chartFormats?.takeIf { it.locale == locale && it.zone == zone }
        ?: ChartFormats(locale, zone).also { chartFormats = it }
}

// 24 hourly bars, or 7 bars for the calendar days of the last week (today last)
private fun buildChart(period: StatsPeriod, now: Long = System.currentTimeMillis()): Chart {
    val hours = StatsStore.hourly(period.hours, now)
    val firstHour = now / HOUR_MS - (hours.size - 1)
    val formats = chartFormats()
    if (period == StatsPeriod.DAY) {
        // Only the first hour gets a label; the other end of the axis says "now"
        val label = formats.hour.format(Date(firstHour * HOUR_MS))
        return Chart(period, hours.map { Bar(it.total, it.blocked) }, listOf(label))
    }
    val calendar = Calendar.getInstance()
    fun dayKey(time: Long): Int {
        calendar.timeInMillis = time
        return calendar.get(Calendar.YEAR) * 1000 + calendar.get(Calendar.DAY_OF_YEAR)
    }
    val dayStarts = (6 downTo 0).map { back ->
        calendar.timeInMillis = now
        calendar.add(Calendar.DAY_OF_YEAR, -back)
        calendar.timeInMillis
    }
    val keys = dayStarts.map { dayKey(it) }
    val totals = LongArray(7)
    val blocked = LongArray(7)
    hours.forEachIndexed { index, point ->
        val day = keys.indexOf(dayKey((firstHour + index) * HOUR_MS))
        if (day >= 0) {
            totals[day] += point.total
            blocked[day] += point.blocked
        }
    }
    return Chart(period, List(7) { Bar(totals[it], blocked[it]) }, dayStarts.map { formats.day.format(Date(it)) })
}

private enum class BlocklistOffer { NONE, SWITCH_ON, FIRST_LIST }

@Composable
private fun BlocklistCard(
    info: String,
    offer: BlocklistOffer,
    downloading: Boolean,
    error: String?,
    canAccept: Boolean,
    onAccept: () -> Unit,
    onClick: () -> Unit,
) {
    val subtitle = when {
        error != null -> stringResource(R.string.bl_download_failed, error)
        offer == BlocklistOffer.SWITCH_ON -> stringResource(R.string.blocklist_cta_master)
        offer == BlocklistOffer.FIRST_LIST -> stringResource(R.string.blocklist_cta_lists)
        else -> info
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .appCard()
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val idle = offer != BlocklistOffer.NONE
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(if (idle) Palette.Line else Palette.Amber),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_privacy),
                contentDescription = null,
                tint = if (idle) Palette.Fg2 else Palette.OnAmber,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(stringResource(R.string.blocklist_title), color = Palette.Fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(
                subtitle,
                color = if (error != null) Palette.Bad else Palette.Fg2,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        if (offer == BlocklistOffer.NONE) {
            Chevron()
        } else {
            Button(
                onClick = onAccept,
                enabled = canAccept && !downloading,
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 14.dp),
                modifier = Modifier.heightIn(min = 40.dp),
            ) {
                if (downloading) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Palette.Fg2)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.downloading), fontSize = 13.sp, maxLines = 1)
                } else {
                    Text(stringResource(R.string.turn_on), fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1)
                }
            }
        }
    }
}
