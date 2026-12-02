package store.cloudtv.android

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.net.http.SslError
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val HOSTS = listOf(
    "cloudtv.store",
    "ultron3000.infinityfree.me",
    "cloudtv.free.je",
    "cloudtv.site.je"
)
private const val HOME_PATH = "/"
private val Ink = Color(0xFF080D18)
private val Panel = Color(0xFF111C2C)
private val Aqua = Color(0xFF75E5DC)
private val Violet = Color(0xFF9B8CFF)

class MainActivity : ComponentActivity() {
    private var webView: WebView? = null
    private var currentHost: String = HOSTS.first()
    private val attemptedHosts = linkedSetOf<String>()

    private fun trustedHost(host: String): Boolean = HOSTS.contains(host.lowercase())

    private fun loadHome() {
        attemptedHosts.clear()
        currentHost = HOSTS.first()
        webView?.loadUrl("https://$currentHost$HOME_PATH")
    }

    private fun failover(view: WebView?, failedUrl: String?): Boolean {
        val uri = runCatching { Uri.parse(failedUrl ?: return false) }.getOrNull() ?: return false
        val failedHost = uri.host?.lowercase() ?: return false
        if (!trustedHost(failedHost)) return false
        attemptedHosts.add(failedHost)
        val nextHost = HOSTS.firstOrNull { it !in attemptedHosts } ?: return false
        currentHost = nextHost
        val next = uri.buildUpon().authority(nextHost).scheme("https").build()
        view?.loadUrl(next.toString())
        return true
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(8, 13, 24)
        window.navigationBarColor = android.graphics.Color.rgb(8, 13, 24)

        setContent {
            MaterialTheme {
                val loading = remember { mutableStateOf(true) }
                val failed = remember { mutableStateOf(false) }
                val canGoBack = remember { mutableStateOf(false) }
                val guideOpen = remember { mutableStateOf(false) }
                val hostLabel = remember { mutableStateOf(currentHost) }

                BackHandler(enabled = guideOpen.value || canGoBack.value) {
                    if (guideOpen.value) guideOpen.value = false
                    else {
                        webView?.goBack()
                        canGoBack.value = webView?.canGoBack() == true
                    }
                }

                Column(
                    Modifier.fillMaxSize().background(Ink)
                        .windowInsetsPadding(WindowInsets.navigationBars)
                ) {
                    Header(host = hostLabel.value)
                    Box(Modifier.weight(1f).fillMaxWidth().background(Ink)) {
                        androidx.compose.ui.viewinterop.AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { context ->
                                WebView(context).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.loadsImagesAutomatically = true
                                    settings.mediaPlaybackRequiresUserGesture = true
                                    settings.javaScriptCanOpenWindowsAutomatically = false
                                    settings.setSupportMultipleWindows(false)
                                    settings.allowFileAccess = false
                                    settings.allowContentAccess = false
                                    settings.cacheMode = android.webkit.WebSettings.LOAD_DEFAULT
                                    webChromeClient = WebChromeClient()
                                    webViewClient = object : WebViewClient() {
                                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                            loading.value = true
                                            failed.value = false
                                            Uri.parse(url).host?.lowercase()?.let {
                                                if (trustedHost(it)) {
                                                    currentHost = it
                                                    hostLabel.value = it
                                                    attemptedHosts.add(it)
                                                }
                                            }
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            loading.value = false
                                            failed.value = false
                                            canGoBack.value = view?.canGoBack() == true
                                            attemptedHosts.clear()
                                            Uri.parse(url).host?.lowercase()?.let {
                                                if (trustedHost(it)) {
                                                    currentHost = it
                                                    hostLabel.value = it
                                                }
                                            }
                                        }

                                        override fun onReceivedError(
                                            view: WebView?, request: WebResourceRequest?,
                                            error: WebResourceError?
                                        ) {
                                            if (request?.isForMainFrame == true) {
                                                val moved = failover(view, request.url.toString())
                                                if (!moved) {
                                                    loading.value = false
                                                    failed.value = true
                                                }
                                            }
                                        }

                                        override fun onReceivedHttpError(
                                            view: WebView?, request: WebResourceRequest?,
                                            errorResponse: android.webkit.WebResourceResponse?
                                        ) {
                                            if (request?.isForMainFrame == true &&
                                                (errorResponse?.statusCode ?: 0) >= 500
                                            ) {
                                                val moved = failover(view, request.url.toString())
                                                if (!moved) {
                                                    loading.value = false
                                                    failed.value = true
                                                }
                                            }
                                        }

                                        override fun onReceivedSslError(
                                            view: WebView?, handler: SslErrorHandler?, error: SslError?
                                        ) {
                                            handler?.cancel()
                                            val moved = failover(view, error?.url)
                                            if (!moved) {
                                                loading.value = false
                                                failed.value = true
                                            }
                                        }

                                        override fun shouldOverrideUrlLoading(
                                            view: WebView?, request: WebResourceRequest?
                                        ): Boolean {
                                            val uri = request?.url ?: return false
                                            val host = uri.host.orEmpty().lowercase()
                                            if (uri.scheme == "https" && trustedHost(host)) {
                                                attemptedHosts.clear()
                                                return false
                                            }
                                            if (uri.scheme == "https" || uri.scheme == "mailto") {
                                                runCatching {
                                                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                                                }
                                                return true
                                            }
                                            return true
                                        }
                                    }
                                    webView = this
                                    loadUrl("https://$currentHost/")
                                }
                            }
                        )
                        if (loading.value) {
                            CircularProgressIndicator(
                                modifier = Modifier.align(Alignment.Center).size(34.dp),
                                color = Aqua,
                                strokeWidth = 3.dp
                            )
                        }
                        if (failed.value) {
                            Column(
                                Modifier.align(Alignment.Center).padding(28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text("All Cloud TV mirrors are unavailable", color = Color.White, fontSize = 18.sp)
                                Text("Check your connection or try again. Your last loaded page may be cached.", color = Color.LightGray)
                                Button(onClick = {
                                    failed.value = false
                                    loading.value = true
                                    loadHome()
                                }) { Text("Try mirrors again") }
                            }
                        }
                    }
                    BottomBar(
                        onHome = { loadHome() },
                        onBack = {
                            if (webView?.canGoBack() == true) webView?.goBack()
                            canGoBack.value = webView?.canGoBack() == true
                        },
                        onMovies = { openPath("movies.html") },
                        onLive = { openPath("test.html") },
                        onGuide = { guideOpen.value = true }
                    )
                }

                if (guideOpen.value) {
                    SmartGuide(
                        onDismiss = { guideOpen.value = false },
                        onChoose = { path ->
                            guideOpen.value = false
                            openPath(path)
                        }
                    )
                }
            }
        }
    }

    private fun openPath(path: String) {
        val safePath = path.removePrefix("/")
        attemptedHosts.clear()
        webView?.loadUrl("https://$currentHost/$safePath")
    }

    override fun onDestroy() {
        webView?.apply {
            stopLoading()
            webChromeClient = null
            webViewClient = WebViewClient()
            destroy()
        }
        webView = null
        super.onDestroy()
    }
}

@Composable
private fun Header(host: String) {
    Row(
        Modifier.fillMaxWidth().background(Panel).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(shape = RoundedCornerShape(13.dp), color = Aqua) {
            Icon(Icons.Default.Tv, contentDescription = null, tint = Ink, modifier = Modifier.padding(9.dp).size(22.dp))
        }
        Column {
            Text("CLOUD TV", color = Color.White, fontSize = 17.sp, letterSpacing = 2.sp)
            Text("MIRROR: $host", color = Aqua, fontSize = 8.sp, letterSpacing = 0.5.sp)
        }
        Box(Modifier.weight(1f))
        Icon(Icons.Default.AutoAwesome, contentDescription = "Smart guide", tint = Violet)
    }
}

@Composable
private fun BottomBar(
    onHome: () -> Unit,
    onBack: () -> Unit,
    onMovies: () -> Unit,
    onLive: () -> Unit,
    onGuide: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().background(Panel).padding(horizontal = 2.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        NavAction("Home", Icons.Default.Home, onHome)
        NavAction("Back", Icons.Default.ArrowBack, onBack)
        NavAction("Movies", Icons.Default.Movie, onMovies)
        NavAction("Live", Icons.Default.Tv, onLive)
        NavAction("Smart", Icons.Default.AutoAwesome, onGuide)
    }
}

@Composable
private fun NavAction(label: String, icon: ImageVector, action: () -> Unit) {
    TextButton(onClick = action, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 7.dp, vertical = 4.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = label, modifier = Modifier.size(19.dp), tint = Aqua)
            Text(label, fontSize = 9.sp, color = Color.White)
        }
    }
}

@Composable
private fun SmartGuide(onDismiss: () -> Unit, onChoose: (String) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Panel,
        title = { Text("Cloud TV Smart Guide", color = Color.White) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Quick discovery runs on your device. No AI subscription, account or viewing-history upload.",
                    color = Color.LightGray
                )
                TextButton(onClick = { onChoose("movies.html") }) { Text("I want a movie", color = Aqua) }
                TextButton(onClick = { onChoose("series.html") }) { Text("I want a series", color = Aqua) }
                TextButton(onClick = { onChoose("test.html") }) { Text("I want live TV", color = Aqua) }
                TextButton(onClick = { onChoose("pixar-animation.html") }) { Text("I want animation", color = Aqua) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close", color = Violet) } }
    )
}
