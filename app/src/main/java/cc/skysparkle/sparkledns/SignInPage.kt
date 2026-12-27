package cc.skysparkle.sparkledns

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle

// The Skysparkle account page inside the app, over whatever screen started the sign-in.
// Only skysparkle.cc opens here; the callback link ends the sign-in, and every other link goes to
// the browser. Cookies stay, so a second sign-in on this device needs no password.
@Composable
fun SignInPageHost() {
    val url by SkysparkleSignIn.page.collectAsStateWithLifecycle()
    url?.let { SignInPage(it) }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SignInPage(startUrl: String) {
    val context = LocalContext.current
    var progress by remember { mutableIntStateOf(0) }
    var host by remember { mutableStateOf(Uri.parse(startUrl).host.orEmpty()) }

    // Some devices have no working WebView (disabled, or being updated): the browser takes over
    val webView = remember {
        runCatching { WebView(context) }
            .onFailure { Log.w("SkysparkleDNS", "No WebView, signing in through the browser", it) }
            .getOrNull()
    }
    if (webView == null) {
        LaunchedEffect(startUrl) { SkysparkleSignIn.openInBrowser(context, startUrl) }
        return
    }

    DisposableEffect(webView) {
        webView.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(false)
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val link = request.url.toString()
                SkysparkleSignIn.callbackIn(link)?.let {
                    SkysparkleSignIn.handle(view.context, it)
                    return true
                }
                if (SkysparkleSignIn.isAccountPage(request.url)) return false
                // Anything else (e-mail, terms, payment pages, other apps) leaves the app
                if (!link.startsWith("intent:", ignoreCase = true)) {
                    runCatching {
                        view.context.startActivity(Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                host = Uri.parse(url.orEmpty()).host.orEmpty()
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progress = newProgress
            }
        }
        webView.loadUrl(startUrl)
        onDispose {
            webView.stopLoading()
            webView.destroy()
        }
    }

    Dialog(
        // Back walks the page history first, then closes the page
        onDismissRequest = { if (webView.canGoBack()) webView.goBack() else SkysparkleSignIn.closePage() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnClickOutside = false,
        ),
    ) {
        // The keyboard must push the form up rather than cover the password field
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        LaunchedEffect(window) { window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE) }

        Column(
            Modifier
                .fillMaxSize()
                .background(Palette.Bg)
                .systemBarsPadding()
                .imePadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(start = 4.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = SkysparkleSignIn::closePage) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.cancel), tint = Palette.Fg)
                }
                Spacer(Modifier.width(4.dp))
                Icon(painterResource(R.drawable.ic_privacy), contentDescription = null, tint = Palette.Fg2, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    host,
                    color = Palette.Fg,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = Palette.Accent,
                    trackColor = Palette.Line,
                )
            } else {
                Spacer(Modifier.fillMaxWidth().height(2.dp))
            }
            AndroidView(factory = { webView }, modifier = Modifier.fillMaxWidth().weight(1f))
        }
    }
}
