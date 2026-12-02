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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Brush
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
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Public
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
private val Ink = Color(0xFF050816)
private val Panel = Color(0xFF0D1530)
private val Aqua = Color(0xFF56F0FF)
private val Violet = Color(0xFFB18CFF)
private val Gold = Color(0xFFFFD98A)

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
                        onSearch = { openPath("search.html") },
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
    Column(
        Modifier.fillMaxWidth()
            .background(Brush.horizontalGradient(listOf(Color(0xFF101B3B), Color(0xFF080D20), Color(0xFF24143E))))
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Surface(shape = RoundedCornerShape(15.dp), color = Color(0xFF172E50), border = BorderStroke(1.dp, Aqua.copy(alpha = .7f))) {
                Icon(Icons.Default.Public, contentDescription = "Global network", tint = Aqua, modifier = Modifier.padding(10.dp).size(23.dp))
            }
            Column {
                Text("CLOUD TV", color = Color.White, fontSize = 18.sp, letterSpacing = 2.6.sp)
                Text("ORBITAL ENTERTAINMENT NETWORK", color = Aqua, fontSize = 8.sp, letterSpacing = 1.1.sp)
            }
            Box(Modifier.weight(1f))
            Surface(shape = CircleShape, color = Color(0xFF183B3C), border = BorderStroke(1.dp, Aqua.copy(alpha = .6f))) {
                Row(Modifier.padding(horizontal = 9.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.size(6.dp).background(Aqua, CircleShape))
                    Text("4 RELAYS", color = Aqua, fontSize = 8.sp, letterSpacing = .6.sp)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = Gold, modifier = Modifier.size(13.dp))
            Text("GLOBAL LINK  •  $host", color = Color(0xFFB9C8E8), fontSize = 9.sp)
            Box(Modifier.weight(1f))
            Text("SMART DISCOVERY", color = Violet, fontSize = 8.sp, letterSpacing = .7.sp)
        }
    }
}

@Composable
private fun BottomBar(
    onHome: () -> Unit,
    onBack: () -> Unit,
    onMovies: () -> Unit,
    onLive: () -> Unit,
    onSearch: () -> Unit,
    onGuide: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth()
            .background(Brush.horizontalGradient(listOf(Color(0xFF101B3B), Color(0xFF080D20), Color(0xFF24143E))))
            .padding(horizontal = 1.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        NavAction("Home", Icons.Default.Home, onHome)
        NavAction("Search", Icons.Default.Search, onSearch)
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
        title = { Text("ORBITAL INTELLIGENCE", color = Color.White) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Quick discovery runs on your device. No AI subscription, account or viewing-history upload.",
                    color = Color.LightGray
                )
                TextButton(onClick = { onChoose("movies.html") }) { Text("Explore movies", color = Aqua) }
                TextButton(onClick = { onChoose("series.html") }) { Text("Explore series", color = Aqua) }
                TextButton(onClick = { onChoose("test.html") }) { Text("Open live channels", color = Aqua) }
                TextButton(onClick = { onChoose("pixar-animation.html") }) { Text("Explore animation", color = Aqua) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close", color = Violet) } }
    )
}
