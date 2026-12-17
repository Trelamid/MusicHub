package com.musichub.ui

import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musichub.R
import com.musichub.core.HomeException
import com.musichub.core.youtubeSessionHeader
import com.musichub.recommendations.HomeRecommendationsController
import com.musichub.recommendations.YOUTUBE_ORIGIN
import kotlinx.coroutines.delay

private val youtubeHosts = setOf("www.youtube.com", "m.youtube.com", "youtube.com")
private val loginHosts = youtubeHosts + setOf(
    "accounts.google.com", "accounts.youtube.com", "consent.google.com", "consent.youtube.com",
    "myaccount.google.com"
)

internal fun trustedLoginHost(url: Uri): String? {
    if (url.scheme != "https" || url.userInfo != null || url.port !in setOf(-1, 443)) return null
    return url.host?.takeIf { it in loginHosts }
}

/** Only use cookies applicable to the ordinary YouTube origin, never Google account-site cookies. */
internal fun webLoginSession(raw: String?): String? {
    val header = try { youtubeSessionHeader(raw ?: return null) } catch (_: HomeException) { return null }
    val names = header.split("; ").map { it.substringBefore('=') }.toSet()
    return header.takeIf { "SAPISID" in names || "__Secure-3PAPISID" in names }
}

/** The provider renders its own login page. No credential fields, JS injection or UA override. */
@Composable
internal fun YouTubeLoginDialog(controller: HomeRecommendationsController, onDismiss: () -> Unit) {
    val state by controller.state.collectAsStateWithLifecycle()
    val dismiss by rememberUpdatedState(onDismiss)
    val cookies = remember { CookieManager.getInstance() }
    var browser by remember { mutableStateOf<WebView?>(null) }
    var host by remember { mutableStateOf("www.youtube.com") }
    var attempted by remember { mutableStateOf(false) }

    // Detect a return to YouTube even if the page navigates without a full reload.
    // Only the validated authenticated feed marks the account as connected.
    LaunchedEffect(browser, attempted, state.busy) {
        val view = browser ?: return@LaunchedEffect
        if (attempted || state.busy) return@LaunchedEffect
        while (true) {
            val currentHost = view.url?.let { trustedLoginHost(Uri.parse(it)) }
            if (currentHost != null && currentHost in youtubeHosts) {
                val session = webLoginSession(cookies.getCookie(YOUTUBE_ORIGIN))
                if (session != null && controller.connectSession(session, onConnected = { dismiss() })) {
                    attempted = true
                    break
                }
            }
            delay(750)
        }
    }

    Dialog(onDismissRequest = { if (!state.busy) dismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false,
            dismissOnClickOutside = false, securePolicy = SecureFlagPolicy.SecureOn)) {
        Surface(Modifier.fillMaxWidth().fillMaxHeight(0.94f)) {
            Column {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("YouTube", style = MaterialTheme.typography.titleMedium)
                        Text(host, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { dismiss() }, enabled = !state.busy) {
                        HubIcon(R.drawable.ic_close, "Закрыть")
                    }
                }
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (attempted && !state.busy && state.accountFailure != null) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(homeFailureMessage(state.accountFailure!!), Modifier.weight(1f),
                            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { attempted = false }) { Text("Повторить") }
                    }
                }
                AndroidView(
                    factory = { context ->
                        WebView(context).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            settings.javaScriptCanOpenWindowsAutomatically = false
                            settings.setSupportMultipleWindows(false)
                            cookies.setAcceptCookie(true)
                            // Account sign-in may need cross-site cookies during provider redirects.
                            cookies.setAcceptThirdPartyCookies(this, true)
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                    request.isForMainFrame && trustedLoginHost(request.url) == null

                                override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                                    val trusted = trustedLoginHost(Uri.parse(url))
                                    if (trusted == null) view.stopLoading() else host = trusted
                                }
                            }
                            browser = this
                            // Start with a fresh app-local WebView session for account selection.
                            cookies.removeAllCookies {
                                if (browser === this) loadUrl(YOUTUBE_ORIGIN)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    onReset = null,
                    onRelease = { view ->
                        browser = null
                        view.stopLoading()
                        view.clearHistory()
                        view.clearCache(true)
                        view.destroy()
                        // The encrypted session store is the only retained copy used by MusicHub.
                        cookies.removeAllCookies { cookies.flush() }
                        WebStorage.getInstance().deleteAllData()
                    }
                )
            }
        }
    }
}
