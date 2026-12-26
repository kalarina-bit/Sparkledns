package cc.skysparkle.sparkledns

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.skysparkle.alata.sdk.AlataLicense
import cc.skysparkle.alata.sdk.AlataLicense.Result
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// The app works only when the Alata store has installed it: https://alata.skysparkle.cc/developers/sdk
// Debug builds always pass, the library sees to that.
object Store {
    // Skysparkle DNS in the catalogue; the Alata app opens this address on the same page
    internal const val PAGE = "https://alata.skysparkle.cc/g/skysparkle-dns-private-doh"

    // Result of the last check in this process, null until the first one is done
    private val _result = MutableStateFlow<Result?>(null)
    val result: StateFlow<Result?> = _result

    private var checking = false

    // For everything that runs without the screens: always-on VPN, start on boot, the tile
    fun allows(context: Context): Boolean = BuildConfig.DEBUG || Prefs(context).storeConfirmed

    // Main thread only; the library itself works in the background and answers here
    fun check(context: Context) {
        if (checking) return
        checking = true
        val app = context.applicationContext
        AlataLicense.check(app) { answer ->
            checking = false
            val prefs = Prefs(app)
            // Without a network Alata cannot renew its ticket. A copy it has confirmed before stays
            // open then: the way to switch the DNS off must never be locked behind that same DNS.
            val result = if (answer == Result.OFFLINE && prefs.storeConfirmed) Result.LICENSED else answer
            val ok = result == Result.LICENSED
            if (prefs.storeConfirmed != ok) prefs.storeConfirmed = ok
            // The buttons are gone together with the screens, so a running tunnel must not stay behind
            if (!ok && DohVpnService.active.value != null) sendAction(app, DohVpnService.ACTION_STOP)
            _result.value = result
        }
    }

    fun open(context: Context) {
        val launch = context.packageManager.getLaunchIntentForPackage(AlataLicense.STORE)
        if (launch != null && runCatching { context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
        openSite(context)
    }

    // The page of Skysparkle DNS, right inside Alata when it is installed
    fun openPage(context: Context) {
        val inStore = Intent(Intent.ACTION_VIEW, Uri.parse(PAGE)).setPackage(AlataLicense.STORE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(inStore) }.isFailure) openPageOnSite(context)
    }

    fun openPageOnSite(context: Context) = openUrl(context, PAGE)

    fun openSite(context: Context) = openUrl(context, AlataLicense.STORE_URL)
}

// Shows [content] to a copy that Alata has installed, otherwise explains where to get one
@Composable
fun StoreGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val result by Store.result.collectAsStateWithLifecycle()
    // Checked again on every return to the app: the user may just have installed Alata
    LifecycleResumeEffect(Unit) {
        Store.check(context)
        onPauseOrDispose { }
    }
    // A confirmed copy opens at once and is checked meanwhile
    val confirmed = remember { Store.allows(context) }
    when (val current = result) {
        null -> if (confirmed) content() else StoreChecking()
        Result.LICENSED -> content()
        else -> StorePage(current)
    }
}

@Composable
private fun StoreChecking() {
    Box(Modifier.fillMaxSize().background(Palette.Bg), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(28.dp), color = Palette.Amber, trackColor = Palette.Line, strokeWidth = 3.dp)
    }
}

@StringRes
private fun reasonText(result: Result): Int = when (result) {
    Result.STORE_MISSING -> R.string.store_missing
    Result.STORE_NOT_GENUINE -> R.string.store_not_genuine
    Result.NOT_FROM_STORE -> R.string.store_not_from
    Result.NOT_IN_STORE -> R.string.store_not_listed
    Result.OFFLINE, Result.LICENSED -> R.string.store_offline
}

@Composable
internal fun StorePage(result: Result) {
    val context = LocalContext.current
    Box(
        Modifier
            .fillMaxSize()
            .background(Palette.Bg)
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Image(remember { AppLogo.get(context) }, contentDescription = null, modifier = Modifier.size(168.dp))
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.store_title),
                color = Palette.Fg,
                fontFamily = DisplayFont,
                fontSize = 27.sp,
                lineHeight = 32.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.03).em,
                textAlign = TextAlign.Center,
            )
            Text(
                stringResource(reasonText(result)),
                color = Palette.Fg2,
                fontSize = 16.sp,
                lineHeight = 23.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            val button = Modifier.fillMaxWidth().height(52.dp)
            val shape = RoundedCornerShape(16.dp)
            when (result) {
                Result.STORE_MISSING, Result.STORE_NOT_GENUINE -> {
                    Button({ Store.openSite(context) }, button, shape = shape) { StoreLabel(R.string.store_get) }
                    OutlinedButton({ Store.openPageOnSite(context) }, button, shape = shape) { StoreLabel(R.string.store_page) }
                }
                Result.NOT_FROM_STORE -> Button({ Store.openPage(context) }, button, shape = shape) { StoreLabel(R.string.store_open_page) }
                Result.NOT_IN_STORE -> Button({ Store.open(context) }, button, shape = shape) { StoreLabel(R.string.store_open) }
                Result.OFFLINE, Result.LICENSED -> Unit
            }
            OutlinedButton({ Store.check(context) }, button, shape = shape) {
                StoreLabel(R.string.store_retry)
            }
        }
    }
}

@Composable
private fun StoreLabel(@StringRes text: Int) {
    Text(stringResource(text), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
}
