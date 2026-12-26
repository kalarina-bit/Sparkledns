package cc.skysparkle.sparkledns

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
fun SettingsScreen(
    bottomPadding: Dp,
    onOpenApps: () -> Unit,
    onOpenFirewall: () -> Unit,
    onOpenAbout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val scope = rememberCoroutineScope()
    val side = sidePadding(windowWidth())
    val active by DohVpnService.active.collectAsStateWithLifecycle()

    var selected by remember { mutableStateOf(prefs.providerId) }
    var customServers by remember { mutableStateOf(prefs.customServers) }
    var keyInput by remember { mutableStateOf(prefs.skysparkleKey) }
    var testResult by rememberSaveable(stateSaver = TestResultSaver) { mutableStateOf<TestResult?>(null) }
    var shownResult by rememberSaveable(stateSaver = TestResultSaver) { mutableStateOf<TestResult?>(null) } // kept while the card animates out
    var testing by remember { mutableStateOf(false) }
    val excludedCount = remember { prefs.excludedApps.size }
    var backupId by remember { mutableStateOf(prefs.backupId) }
    var showBackup by rememberSaveable { mutableStateOf(false) }

    val selectedProvider = remember(selected, customServers, keyInput) { prefs.resolve() }
    val canConnect = selectedProvider.url.toHttpUrlOrNull()?.isHttps == true

    // Picking a server never touches a live connection; switching is an explicit action
    val pendingSwitch = active?.let { it != selectedProvider && canConnect } == true
    var busy by rememberVpnBusy(active)

    fun select(id: String) {
        selected = id
        prefs.providerId = id
        testResult = null
    }

    fun saveCustom(servers: List<CustomServer>) {
        customServers = servers
        prefs.customServers = servers
    }

    // A new server opens right away so its address can be typed in
    fun addCustom() {
        val server = CustomServer(CustomServers.newId())
        saveCustom(customServers + server)
        select(server.providerId)
    }

    // A live connection keeps running; if it used this server, "Switch to" offers the new choice
    fun deleteCustom(server: CustomServer) {
        saveCustom(customServers.filter { it.id != server.id })
        if (selected == server.providerId) select(Providers.DEFAULT_ID)
    }

    // Signed in from the key field: the key is already saved, show it and select the server
    SignInResult { key ->
        keyInput = key
        selected = Providers.DEFAULT_ID
        testResult = null
    }

    fun runTest() {
        val provider = prefs.resolve()
        testing = true
        testResult = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { testProvider(context, provider) }
            shownResult = result
            testResult = result
            testing = false
        }
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(start = side, end = side, top = 16.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ScreenTitle(stringResource(R.string.tab_settings), Modifier.heightIn(min = 44.dp))

        SectionLabel(stringResource(R.string.servers), Modifier.padding(top = 8.dp))
        Column(Modifier.fillMaxWidth().appCard()) {
            Providers.builtIn.forEachIndexed { index, provider ->
                if (index > 0) ListDivider()
                ServerRow(
                    title = provider.name,
                    subtitle = hostOf(provider.url) + if (provider.http3) " · HTTP/3" else "",
                    selected = selected == provider.id,
                    onPolicy = provider.policy?.let { url -> { openUrl(context, url) } },
                    onDonate = provider.donate?.let { url -> { openUrl(context, url) } },
                    onClick = { select(provider.id) },
                )
                if (provider.id == Providers.DEFAULT_ID) {
                    AnimatedVisibility(visible = selected == Providers.DEFAULT_ID, enter = Motion.expandIn, exit = Motion.collapseOut) {
                        KeyField(key = keyInput)
                    }
                }
            }
            customServers.forEach { server ->
                key(server.id) {
                    ListDivider()
                    val isSelected = selected == server.providerId
                    ServerRow(
                        title = server.name.ifEmpty { stringResource(R.string.custom) },
                        subtitle = if (server.name.isEmpty()) "DNS-over-HTTPS (RFC 8484)"
                        else stringResource(R.string.custom) + if (server.http3) " · HTTP/3" else "",
                        selected = isSelected,
                        onClick = { select(server.providerId) },
                    )
                    AnimatedVisibility(visible = isSelected, enter = Motion.expandIn, exit = Motion.collapseOut) {
                        CustomServerEditor(
                            server = server,
                            onChange = { changed -> saveCustom(customServers.map { if (it.id == changed.id) changed else it }) },
                            onDelete = { deleteCustom(server) },
                        )
                    }
                }
            }
            ListDivider()
            AddServerRow(onClick = ::addCustom)
        }

        Column(Modifier.fillMaxWidth().appCard()) {
            val backup = remember(selected, customServers, keyInput, backupId) { prefs.resolveBackup() }
            NavRow(
                icon = R.drawable.ic_swap,
                title = stringResource(R.string.backup_title),
                subtitle = backup?.displayName(context) ?: stringResource(R.string.backup_desc),
                onClick = { showBackup = true },
            )
        }
        if (showBackup) {
            BackupDialog(
                options = (Providers.builtIn.map { it.id } + customServers.map { it.providerId })
                    .filter { it != selected }
                    .map { prefs.resolve(it) }
                    .filter { it.url.toHttpUrlOrNull()?.isHttps == true },
                picked = backupId,
                onPick = { id ->
                    backupId = id
                    prefs.backupId = id
                    // Takes effect with a new session, which replaces the running one in place
                    if (active != null) sendAction(context, DohVpnService.ACTION_START)
                },
                onDismiss = { showBackup = false },
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = ::runTest,
                enabled = !testing && canConnect,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp),
            ) {
                Icon(painterResource(R.drawable.ic_speed), contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(if (testing) R.string.testing else R.string.test), maxLines = 1)
            }

            // The button keeps its label while it animates out
            val switchName = rememberLast(if (pendingSwitch) selectedProvider.displayName(context) else null).orEmpty()
            AnimatedVisibility(visible = pendingSwitch, modifier = Modifier.weight(1f)) {
                Button(
                    onClick = {
                        if (!busy) {
                            busy = true
                            sendAction(context, DohVpnService.ACTION_START)
                        }
                    },
                    enabled = !busy,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_swap), contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.switch_to, switchName),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        AnimatedVisibility(visible = testResult != null, enter = Motion.expandIn, exit = Motion.collapseOut) {
            shownResult?.let { result ->
                HintCard(
                    text = result.text,
                    icon = if (result.ok) R.drawable.ic_check else R.drawable.ic_alert,
                    tint = if (result.ok) Palette.Good else Palette.Bad,
                    onDismiss = { testResult = null },
                )
            }
        }

        SectionLabel(stringResource(R.string.theme_title), Modifier.padding(top = 8.dp))
        ThemePicker(onPick = { prefs.theme = it })

        SectionLabel(stringResource(R.string.settings_general), Modifier.padding(top = 8.dp))
        Column(Modifier.fillMaxWidth().appCard()) {
            NavRow(
                icon = R.drawable.ic_tab_apps,
                title = stringResource(R.string.settings_apps),
                subtitle = if (excludedCount > 0) stringResource(R.string.apps_count, excludedCount)
                else stringResource(R.string.settings_apps_desc),
                onClick = onOpenApps,
            )
            ListDivider()
            val firewallRules by AppFirewall.rules.collectAsStateWithLifecycle()
            NavRow(
                icon = R.drawable.ic_tab_block,
                title = stringResource(R.string.fw_title),
                subtitle = if (firewallRules.count > 0) stringResource(R.string.fw_count, firewallRules.count)
                else stringResource(R.string.fw_desc),
                onClick = onOpenFirewall,
            )
            ListDivider()
            NavRow(
                icon = R.drawable.ic_tab_info,
                title = stringResource(R.string.tab_about),
                subtitle = "${stringResource(R.string.about_version)} ${BuildConfig.VERSION_NAME}",
                onClick = onOpenAbout,
            )
        }

        SectionLabel(stringResource(R.string.settings_behavior), Modifier.padding(top = 8.dp))
        BehaviorCard()
    }
}

// Follow the system, light or dark; the whole app changes at once
@Composable
private fun ThemePicker(onPick: (AppTheme) -> Unit) {
    val current by AppTheme.current.collectAsStateWithLifecycle()
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Palette.Card)
            .padding(4.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        AppTheme.entries.forEach { theme ->
            val picked = theme == current
            val background by animateColorAsState(if (picked) Palette.Accent else Palette.Card, Motion.color, label = "theme")
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .drawBehind { drawRect(background) }
                    .selectable(selected = picked, role = Role.RadioButton) {
                        AppTheme.current.value = theme
                        onPick(theme)
                    }
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(theme.label),
                    color = if (picked) Palette.AccentInk else Palette.Fg2,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// Which server answers when the main one is silent
@Composable
private fun BackupDialog(options: List<DohProvider>, picked: String?, onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.backup_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.backup_note),
                    color = Palette.Fg2,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    modifier = Modifier.padding(bottom = 10.dp),
                )
                val current = options.firstOrNull { it.id == picked }?.id
                (listOf(null) + options).forEach { option ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .selectable(selected = option?.id == current, onClick = { onPick(option?.id) }, role = Role.RadioButton)
                            .heightIn(min = 46.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = option?.id == current, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(option?.displayName(context) ?: stringResource(R.string.auto_off), color = Palette.Fg, fontSize = 15.sp)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.done)) } },
        containerColor = Palette.CardHigh,
    )
}

// How "Block apps" is enforced, and whether protection starts with the device
@Composable
private fun BehaviorCard() {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val scope = rememberCoroutineScope()
    var method by remember { mutableStateOf(prefs.firewallMethod) }
    var startOnBoot by remember { mutableStateOf(prefs.startOnBoot) }
    var working by remember { mutableStateOf(false) }
    val shizuku by ShizukuShell.status.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { ShizukuShell.refresh() }

    // Root asks its su prompt first. A method whose rules cannot be applied is undone at once,
    // so the apps are never left without the blocking the user chose.
    fun switchTo(next: FirewallMethod) {
        working = true
        scope.launch {
            val error = withContext(Dispatchers.IO) {
                if (next == FirewallMethod.ROOT && !RootShell.available()) return@withContext context.getString(R.string.root_denied)
                prefs.firewallMethod = next
                val failed = FirewallBackend.apply(context) ?: return@withContext null
                prefs.firewallMethod = FirewallMethod.VPN
                FirewallBackend.apply(context)
                context.getString(R.string.fw_apply_failed, failed)
            }
            method = prefs.firewallMethod
            working = false
            error?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
        }
    }

    Column(Modifier.fillMaxWidth().appCard()) {
        SwitchRow(
            icon = R.drawable.ic_root,
            title = stringResource(R.string.use_root),
            subtitle = stringResource(R.string.use_root_desc),
            checked = method == FirewallMethod.ROOT,
            enabled = !working,
        ) { on -> switchTo(if (on) FirewallMethod.ROOT else FirewallMethod.VPN) }
        ListDivider()
        val shizukuSelected = method == FirewallMethod.SHIZUKU
        SwitchRow(
            icon = R.drawable.ic_shizuku,
            title = stringResource(R.string.use_shizuku),
            subtitle = stringResource(
                if (shizuku == ShizukuShell.Status.NOT_RUNNING) R.string.shizuku_not_running else R.string.use_shizuku_desc,
            ),
            checked = shizukuSelected,
            // A stopped Shizuku can still be switched off
            enabled = !working && (shizuku != ShizukuShell.Status.NOT_RUNNING || shizukuSelected),
        ) { on ->
            if (!on) {
                switchTo(FirewallMethod.VPN)
            } else {
                ShizukuShell.requestPermission { granted ->
                    if (granted) switchTo(FirewallMethod.SHIZUKU)
                    else Toast.makeText(context, R.string.shizuku_denied, Toast.LENGTH_SHORT).show()
                }
            }
        }
        ListDivider()
        SwitchRow(
            icon = R.drawable.ic_vpn,
            title = stringResource(R.string.use_vpn),
            subtitle = stringResource(R.string.use_vpn_desc),
            checked = method == FirewallMethod.VPN,
            // The tunnel is the fallback: it cannot be switched off, only replaced by another method
            enabled = !working,
        ) { on -> if (on) switchTo(FirewallMethod.VPN) }
        ListDivider()
        SwitchRow(
            icon = R.drawable.ic_boot,
            title = stringResource(R.string.start_on_boot),
            subtitle = stringResource(R.string.start_on_boot_desc),
            checked = startOnBoot,
        ) { on ->
            startOnBoot = on
            prefs.startOnBoot = on
            // Android asks for the VPN permission only in the app, never at boot
            if (on && android.net.VpnService.prepare(context) != null) {
                Toast.makeText(context, R.string.boot_needs_vpn, Toast.LENGTH_LONG).show()
            }
        }
        ListDivider()
        BatteryRow()
    }
}

// Under battery optimization Android (and even more OnePlus, Xiaomi and others) holds back the
// blocklist update job and may stop protection in the background. No special permission: the app
// only opens the system page where the user lifts the restriction.
@Composable
private fun BatteryRow() {
    val context = LocalContext.current
    val power = remember { context.getSystemService(PowerManager::class.java) }
    fun unrestricted() = power?.isIgnoringBatteryOptimizations(context.packageName) == true
    var allowed by remember { mutableStateOf(unrestricted()) }
    // Comes back from the system page with the new state
    LifecycleResumeEffect(Unit) {
        allowed = unrestricted()
        onPauseOrDispose { }
    }
    SwitchRow(
        icon = R.drawable.ic_battery,
        title = stringResource(R.string.battery_title),
        subtitle = stringResource(if (allowed) R.string.battery_on else R.string.battery_off),
        checked = allowed,
    ) {
        // Android 12+ has "App battery usage: Unrestricted" in the app's own info page, where
        // OnePlus also keeps "Allow background activity"; older versions only have the full list
        val details = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val intent = if (details) {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        } else {
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        }
        val opened = runCatching { context.startActivity(intent) }.isSuccess ||
            runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }.isSuccess
        if (opened) {
            Toast.makeText(context, if (details) R.string.battery_hint_details else R.string.battery_hint_list, Toast.LENGTH_LONG).show()
        }
    }
}

@Composable
private fun SwitchRow(
    @DrawableRes icon: Int,
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    val alpha = if (enabled) 1f else 0.5f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 64.dp)
            .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = Palette.Accent.copy(alpha = alpha), modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Palette.Fg.copy(alpha = alpha), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = Palette.Fg3.copy(alpha = alpha), fontSize = 12.sp, lineHeight = 16.sp)
        }
        Spacer(Modifier.width(12.dp))
        AppSwitch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

// Address, bootstrap IPs and HTTP/3 of a custom server; every change is saved at once
@Composable
private fun CustomServerEditor(server: CustomServer, onChange: (CustomServer) -> Unit, onDelete: () -> Unit) {
    val valid = remember(server.url) { server.url.trim().toHttpUrlOrNull()?.isHttps == true }
    Column(
        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = server.label,
            onValueChange = { onChange(server.copy(label = it)) },
            label = { Text(stringResource(R.string.custom_name)) },
            placeholder = { Text(server.url.trim().toHttpUrlOrNull()?.host ?: stringResource(R.string.custom), color = Palette.Fg3) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = server.url,
            onValueChange = { onChange(server.copy(url = it)) },
            label = { Text(stringResource(R.string.custom_url)) },
            singleLine = true,
            isError = !valid,
            shape = RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )
        if (!valid) {
            Text(stringResource(R.string.invalid_url), color = Palette.Bad, fontSize = 12.sp)
        }
        OutlinedTextField(
            value = server.bootstrap,
            onValueChange = { onChange(server.copy(bootstrap = it)) },
            label = { Text(stringResource(R.string.custom_bootstrap)) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(
                    value = server.http3,
                    role = Role.Switch,
                    onValueChange = { onChange(server.copy(http3 = it)) },
                )
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.http3), color = Palette.Fg, fontSize = 15.sp)
                Text(stringResource(R.string.http3_note), color = Palette.Fg3, fontSize = 12.sp)
            }
            Spacer(Modifier.width(12.dp))
            AppSwitch(checked = server.http3, onCheckedChange = null)
        }
        TextButton(onClick = onDelete, modifier = Modifier.align(Alignment.End)) {
            Icon(painterResource(R.drawable.ic_delete), contentDescription = null, tint = Palette.Bad, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.delete_server), color = Palette.Bad)
        }
    }
}

@Composable
private fun AddServerRow(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_add), contentDescription = null, tint = Palette.Accent, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(stringResource(R.string.add_server), color = Palette.Fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

// Access key for the Skysparkle server. It comes only from signing in; the address can be
// copied to use the same key in a browser or on another device
@Composable
internal fun KeyField(key: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val hasKey = SkysparkleKey.parse(key) != null
    Column(
        modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // The line keeps its text while it animates out
        val shownKey = rememberLast(key.takeIf { hasKey }).orEmpty()
        AnimatedVisibility(visible = hasKey, enter = Motion.expandIn, exit = Motion.collapseOut) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.key_status, shownKey.take(4)),
                    color = Palette.Fg2,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { copyKeyAddress(context, shownKey) }) {
                    Text(stringResource(R.string.key_copy))
                }
            }
        }
        SignInButton(again = hasKey, modifier = Modifier.fillMaxWidth())
    }
}

// Starts the browser sign-in; shows progress while the app waits for it. Filled while there is
// no key yet; once there is one, signing in again is a rare action and must not compete with
// the filled "Switch to" button below the server list
@Composable
internal fun SignInButton(again: Boolean, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(14.dp)) {
    val context = LocalContext.current
    val signIn by SkysparkleSignIn.state.collectAsStateWithLifecycle()
    val working = signIn == SkysparkleSignIn.State.Waiting || signIn == SkysparkleSignIn.State.Exchanging
    val onClick = { SkysparkleSignIn.start(context) }
    val content: @Composable RowScope.() -> Unit = {
        if (working) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = LocalContentColor.current)
            Spacer(Modifier.width(10.dp))
        }
        Text(
            stringResource(if (working) R.string.sign_in_working else if (again) R.string.sign_in_again else R.string.sign_in),
            fontWeight = if (again) null else FontWeight.SemiBold,
        )
    }
    if (again) {
        OutlinedButton(onClick = onClick, enabled = !working, shape = shape, modifier = modifier, content = content)
    } else {
        Button(onClick = onClick, enabled = !working, shape = shape, modifier = modifier, content = content)
    }
}

// The key is personal, so the clipboard is told to hide it from previews (Android 13+),
// and Android 13+ confirms the copy itself
private fun copyKeyAddress(context: Context, key: String) {
    val clip = ClipData.newPlainText("Skysparkle", SkysparkleKey.url(key))
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, R.string.key_copied, Toast.LENGTH_SHORT).show()
    }
}

// Result of the Skysparkle sign-in, shown once on the screen that started it
@Composable
internal fun SignInResult(onKey: (String) -> Unit) {
    val context = LocalContext.current
    val signIn by SkysparkleSignIn.state.collectAsStateWithLifecycle()
    LaunchedEffect(signIn) {
        when (val s = signIn) {
            is SkysparkleSignIn.State.Done -> {
                onKey(s.key)
                Toast.makeText(context, R.string.sign_in_done, Toast.LENGTH_SHORT).show()
                SkysparkleSignIn.consume()
            }
            is SkysparkleSignIn.State.Failed -> {
                Toast.makeText(context, s.message, Toast.LENGTH_LONG).show()
                SkysparkleSignIn.consume()
            }
            else -> Unit
        }
    }
}

@Composable
private fun ServerRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onPolicy: (() -> Unit)? = null,
    onDonate: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val highlight by animateColorAsState(
        if (selected) Palette.AmberSoft.copy(alpha = Palette.AmberSoft.alpha * 0.45f) else Palette.AmberSoft.copy(alpha = 0f),
        animationSpec = Motion.color,
        label = "highlight",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // Read when drawing, so the fade does not recompose the row every frame
            .drawBehind { drawRect(highlight) }
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .heightIn(min = 60.dp)
            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = Palette.Fg,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(subtitle, color = Palette.Fg3, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onDonate != null) LinkButton(R.drawable.ic_donate, stringResource(R.string.donate), onDonate)
        if (onPolicy != null) LinkButton(R.drawable.ic_policy, stringResource(R.string.about_privacy_policy), onPolicy)
        Spacer(Modifier.width(4.dp))
        if (selected) {
            Icon(
                painterResource(R.drawable.ic_check),
                contentDescription = null,
                tint = Palette.Accent,
                modifier = Modifier.size(22.dp),
            )
        } else {
            Spacer(Modifier.size(22.dp))
        }
        Spacer(Modifier.width(6.dp))
    }
}

// Small button next to a server that opens one of its pages
@Composable
private fun LinkButton(@DrawableRes icon: Int, description: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(40.dp)) {
        Icon(painterResource(icon), contentDescription = description, tint = Palette.Fg3, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun NavRow(@DrawableRes icon: Int, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 60.dp)
            .padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = Palette.Accent, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Palette.Fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = Palette.Fg3, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Chevron()
    }
}
