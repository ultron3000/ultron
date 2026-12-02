package store.cloudtv.android

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private const val HOME_URL = "https://cloudtv.store/"
private val Ink = Color(0xFF080D18)
private val Panel = Color(0xFF111C2C)
private val Aqua = Color(0xFF75E5DC)
private val Violet = Color(0xFF9B8CFF)

class MainActivity : ComponentActivity() {
    private var webView: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(8, 13, 24)
        window.navigationBarColor = android.graphics.Color.rgb(8, 13, 24)
        setContent {
            MaterialTheme {
                val loading = remember { mutableStateOf(true) }
                val failed = remember { mutableStateOf(false) }
                val refreshKey = remember { mutableIntStateOf(0) }
                val canGoBack = remember { mutableStateOf(false) }

                BackHandler(enabled = canGoBack.value) {
                    webView?.goBack()
                    canGoBack.value = webView?.canGoBack() == true
                }

                Column(
                    Modifier.fillMaxSize().background(Ink)
                        .windowInsetsPadding(WindowInsets.navigationBars)
                ) {
                    Header()
                    Box(Modifier.weight(1f).fillMaxWidth().background(Ink)) {
                        AndroidView(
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
                                        }
                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            loading.value = false
                                            failed.value = false
                                            canGoBack.value = view?.canGoBack() == true
                                        }
                                        override fun onReceivedError(
                                            view: WebView?, request: WebResourceRequest?,
                                            error: WebResourceError?
                                        ) {
                                            if (request?.isForMainFrame == true) {
                                                loading.value = false
                                                failed.value = true
                                            }
                                        }
                                        override fun shouldOverrideUrlLoading(
                                            view: WebView?, request: WebResourceRequest?
                                        ): Boolean {
                                            val uri = request?.url ?: return false
                                            val host = uri.host.orEmpty().lowercase()
                                            val internal = host == "cloudtv.store" ||
                                                host == "www.cloudtv.store" ||
                                                host == "ultron3000.infinityfree.me" ||
                                                host == "cloudtv.free.je" ||
                                                host == "cloudtv.site.je"
                                            if (uri.scheme == "https" && internal) return false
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
                                    loadUrl(HOME_URL)
                                }
                            },
                            update = { view ->
                                if (refreshKey.intValue > 0 && view.url != HOME_URL) view.loadUrl(HOME_URL)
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
                                Text("Connection unavailable", color = Color.White, fontSize = 18.sp)
                                Text("Check your internet connection and try again.", color = Color.LightGray)
                                Button(onClick = {
                                    failed.value = false
                                    loading.value = true
                                    webView?.reload()
                                }) { Text("Try again") }
                            }
                        }
                    }
                    BottomBar(
                        onHome = { webView?.loadUrl(HOME_URL) },
                        onBack = {
                            if (webView?.canGoBack() == true) webView?.goBack()
                            canGoBack.value = webView?.canGoBack() == true
                        },
                        onRefresh = { loading.value = true; failed.value = false; webView?.reload() },
                        onBrowser = {
                            runCatching {
                                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(HOME_URL)))
                            }
                        }
                    )
                }
            }
        }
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
private fun Header() {
    Row(
        Modifier.fillMaxWidth().background(Panel).padding(horizontal = 18.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        Surface(shape = RoundedCornerShape(13.dp), color = Aqua) {
            Icon(Icons.Default.Tv, contentDescription = null, tint = Ink, modifier = Modifier.padding(9.dp).size(22.dp))
        }
        Column {
            Text("CLOUD TV", color = Color.White, fontSize = 17.sp, letterSpacing = 2.sp)
            Text("YOUR ENTERTAINMENT UNIVERSE", color = Aqua, fontSize = 9.sp, letterSpacing = 1.2.sp)
        }
        Box(Modifier.weight(1f))
        Text("LIVE", color = Violet, fontSize = 10.sp, letterSpacing = 1.5.sp)
    }
}

@Composable
private fun BottomBar(
    onHome: () -> Unit,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onBrowser: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().background(Panel).padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        NavAction("Home", Icons.Default.Home, onHome)
        NavAction("Back", Icons.Default.ArrowBack, onBack)
        NavAction("Reload", Icons.Default.Refresh, onRefresh)
        NavAction("Browser", Icons.Default.OpenInBrowser, onBrowser)
    }
}

@Composable
private fun NavAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, action: () -> Unit) {
    Button(
        onClick = action,
        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = Aqua)
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = label, modifier = Modifier.size(19.dp))
            Text(label, fontSize = 10.sp, color = Color.White)
        }
    }
}
