package store.cloudtv.android

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private val RelayHosts = listOf(
    "cloudtv.store",
    "ultron3000.infinityfree.me",
    "cloudtv.free.je",
    "cloudtv.site.je"
)
private val AppBackground = Color(0xFF070B14)
private val AppPanel = Color(0xFF111A2B)
private val AppPanel2 = Color(0xFF17243A)
private val AppCyan = Color(0xFF54E8F2)
private val AppViolet = Color(0xFF9A82FF)
private val AppMuted = Color(0xFF9BAAC1)

private data class Channel(
    val id: String,
    val title: String,
    val streamUrl: String,
    val imageUrl: String,
    val category: String,
    val language: String
)

class MainActivity : ComponentActivity() {
    private val channels = mutableStateListOf<Channel>()
    private val isLoading = mutableStateOf(true)
    private val loadMessage = mutableStateOf("Connecting to Cloud TV relays…")
    private val selectedChannel = mutableStateOf<Channel?>(null)
    private val playerMessage = mutableStateOf("Choose a channel to begin")
    private val fallbackUrl = mutableStateOf<String?>(null)
    private val favouriteIds = mutableStateOf<Set<String>>(emptySet())
    private lateinit var exoPlayer: ExoPlayer
    private var fallbackWebView: WebView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(7, 11, 20)
        window.navigationBarColor = android.graphics.Color.rgb(7, 11, 20)

        favouriteIds.value = getSharedPreferences("cloudtv-local", Context.MODE_PRIVATE)
            .getStringSet("favourites", emptySet())?.toSet() ?: emptySet()

        exoPlayer = ExoPlayer.Builder(this).build().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true
            )
            playWhenReady = true
            addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    playerMessage.value = when (playbackState) {
                        Player.STATE_BUFFERING -> "BUFFERING · CONNECTING TO STREAM"
                        Player.STATE_READY -> "LIVE · PLAYER READY"
                        Player.STATE_ENDED -> "STREAM ENDED"
                        else -> if (selectedChannel.value == null) "Choose a channel to begin" else "PLAYER READY"
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    playerMessage.value = "Playback error · ${error.errorCodeName}"
                }
            })
        }

        setContent {
            CloudTvApp(
                channels = channels,
                isLoading = isLoading.value,
                loadMessage = loadMessage.value,
                selected = selectedChannel.value,
                playerMessage = playerMessage.value,
                fallbackUrl = fallbackUrl.value,
                favourites = favouriteIds.value,
                player = exoPlayer,
                onReload = { loadChannels() },
                onSelect = { playChannel(it) },
                onToggleFavourite = { toggleFavourite(it) },
                onClosePlayer = {
                    selectedChannel.value = null
                    fallbackUrl.value = null
                    exoPlayer.pause()
                    exoPlayer.clearMediaItems()
                    playerMessage.value = "Choose a channel to begin"
                }
            )
        }
        loadChannels()
    }

    private fun loadChannels() {
        isLoading.value = true
        loadMessage.value = "Loading the latest channels3.json…"
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                var lastError: Exception? = null
                for (host in RelayHosts) {
                    try {
                        val connection = URL("https://$host/channels3.json").openConnection() as HttpURLConnection
                        connection.connectTimeout = 9000
                        connection.readTimeout = 15000
                        connection.setRequestProperty("Accept", "application/json")
                        connection.setRequestProperty("Cache-Control", "no-cache")
                        connection.connect()
                        val body = connection.inputStream.bufferedReader().use { it.readText() }
                        connection.disconnect()
                        val parsed = parseChannels(JSONArray(body))
                        if (parsed.isNotEmpty()) return@withContext Pair(parsed, "Connected · $host")
                        lastError = IllegalStateException("No channel records found on $host")
                    } catch (error: Exception) {
                        lastError = error
                    }
                }
                throw (lastError ?: IllegalStateException("No Cloud TV relay responded"))
            }
            result.onSuccess { (items, message) ->
                channels.clear()
                channels.addAll(items)
                loadMessage.value = "$message · ${items.size} channels indexed"
                isLoading.value = false
            }.onFailure { error ->
                loadMessage.value = "Channel guide unavailable · ${error.message ?: "Check your connection"}"
                isLoading.value = false
            }
        }
    }

    private fun parseChannels(json: JSONArray): List<Channel> {
        val parsed = ArrayList<Channel>(json.length())
        for (index in 0 until json.length()) {
            val item = json.optJSONObject(index) ?: continue
            val rawVideo = item.opt("video")
            val stream = when (rawVideo) {
                is String -> rawVideo
                is JSONObject -> rawVideo.optString("url")
                    .ifBlank { rawVideo.optString("mpd") }
                    .ifBlank { rawVideo.optString("m3u8") }
                    .ifBlank { rawVideo.optString("high") }
                else -> item.optString("url").ifBlank { item.optString("streamUrl") }
            }.trim()
            if (stream.isBlank()) continue
            val title = item.optString("title").ifBlank {
                item.optString("name").ifBlank { "Channel ${index + 1}" }
            }
            parsed += Channel(
                id = item.optString("id").ifBlank { index.toString() },
                title = title,
                streamUrl = stream,
                imageUrl = item.optString("image").ifBlank { item.optString("logo") },
                category = item.optString("category").ifBlank { "Other" },
                language = item.optString("language")
            )
        }
        return parsed
    }

    private fun isDirectMedia(url: String): Boolean {
        val clean = url.substringBefore("?").lowercase()
        return clean.endsWith(".m3u8") || clean.endsWith(".mpd") ||
            clean.endsWith(".mp4") || clean.endsWith(".m4v") ||
            clean.endsWith(".webm") || clean.endsWith(".mp3") ||
            clean.endsWith(".aac") || clean.endsWith(".ts")
    }

    private fun playChannel(channel: Channel) {
        selectedChannel.value = channel
        fallbackWebView?.stopLoading()
        fallbackUrl.value = null
        if (isDirectMedia(channel.streamUrl)) {
            fallbackWebView?.loadUrl("about:blank")
            exoPlayer.stop()
            exoPlayer.clearMediaItems()
            exoPlayer.setMediaItem(MediaItem.fromUri(channel.streamUrl))
            exoPlayer.prepare()
            exoPlayer.playWhenReady = true
            playerMessage.value = "CONNECTING · ${channel.title}"
        } else {
            exoPlayer.pause()
            exoPlayer.clearMediaItems()
            fallbackUrl.value = channel.streamUrl
            playerMessage.value = "Opening channel's web player · ${channel.title}"
        }
    }

    private fun toggleFavourite(channel: Channel) {
        val next = favouriteIds.value.toMutableSet()
        if (!next.add(channel.id)) next.remove(channel.id)
        favouriteIds.value = next
        getSharedPreferences("cloudtv-local", Context.MODE_PRIVATE)
            .edit().putStringSet("favourites", next).apply()
    }

    override fun onDestroy() {
        fallbackWebView?.apply {
            stopLoading()
            loadUrl("about:blank")
            destroy()
        }
        exoPlayer.release()
        super.onDestroy()
    }
}

@Composable
private fun CloudTvApp(
    channels: List<Channel>,
    isLoading: Boolean,
    loadMessage: String,
    selected: Channel?,
    playerMessage: String,
    fallbackUrl: String?,
    favourites: Set<String>,
    player: ExoPlayer,
    onReload: () -> Unit,
    onSelect: (Channel) -> Unit,
    onToggleFavourite: (Channel) -> Unit,
    onClosePlayer: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("All") }
    var favouritesOnly by remember { mutableStateOf(false) }
    val categories = remember(channels) {
        listOf("All", "Favourites") + channels.map { it.category }.distinct().sorted()
    }
    val filtered = remember(channels, query, category, favouritesOnly, favourites) {
        channels.filter { channel ->
            val q = query.trim().lowercase()
            val matchesQuery = q.isBlank() ||
                channel.title.lowercase().contains(q) ||
                channel.category.lowercase().contains(q) ||
                channel.language.lowercase().contains(q)
            val matchesCategory = when (category) {
                "All" -> true
                "Favourites" -> channel.id in favourites
                else -> channel.category.equals(category, ignoreCase = true)
            }
            matchesQuery && matchesCategory && (!favouritesOnly || channel.id in favourites)
        }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = AppCyan,
            secondary = AppViolet,
            background = AppBackground,
            surface = AppPanel,
            onSurface = Color.White
        )
    ) {
        Column(
            Modifier.fillMaxSize()
                .background(Brush.verticalGradient(listOf(Color(0xFF0D1730), AppBackground, Color(0xFF090D18))))
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(44.dp).clip(RoundedCornerShape(14.dp))
                        .background(Brush.linearGradient(listOf(AppCyan.copy(alpha = .25f), AppViolet.copy(alpha = .28f)))),
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Default.Tv, null, tint = AppCyan, modifier = Modifier.size(25.dp)) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("CLOUD TV", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
                    Text("NEXUS · PERSONAL ENTERTAINMENT OS", color = AppCyan, fontSize = 8.sp, letterSpacing = 1.1.sp)
                }
                Surface(shape = CircleShape, color = Color(0xFF15333B)) {
                    Text("ON DEVICE", color = AppCyan, fontSize = 8.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp))
                }
            }

            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
                if (selected == null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("YOUR SIGNAL, YOUR SCREEN", color = AppViolet, fontSize = 9.sp, letterSpacing = 1.4.sp)
                            Text("Discover live TV.", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                        }
                        IconButton(onClick = onReload) {
                            Icon(Icons.Default.Refresh, "Refresh channel list", tint = AppCyan)
                        }
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("NOW TUNED IN", color = AppViolet, fontSize = 9.sp, letterSpacing = 1.3.sp)
                            Text(selected.title, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = onClosePlayer) { Icon(Icons.Default.Close, "Close player", tint = Color.White) }
                    }
                }

                Card(
                    Modifier.fillMaxWidth().height(218.dp),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.Black)
                ) {
                    when {
                        fallbackUrl != null -> {
                            val context = LocalContext.current
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = {
                                    WebView(context).apply {
                                        settings.javaScriptEnabled = true
                                        settings.domStorageEnabled = true
                                        settings.mediaPlaybackRequiresUserGesture = false
                                        settings.javaScriptCanOpenWindowsAutomatically = false
                                        settings.setSupportMultipleWindows(false)
                                        webChromeClient = WebChromeClient()
                                        webViewClient = WebViewClient()
                                        loadUrl(fallbackUrl)
                                    }
                                },
                                update = { view ->
                                    if (view.url != fallbackUrl) view.loadUrl(fallbackUrl)
                                }
                            )
                        }
                        selected != null -> {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { context ->
                                    PlayerView(context).apply {
                                        layoutParams = ViewGroup.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT
                                        )
                                        this.player = player
                                        useController = true
                                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                        setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
                                    }
                                },
                                update = { it.player = player }
                            )
                        }
                        else -> {
                            Box(
                                Modifier.fillMaxSize().background(
                                    Brush.linearGradient(listOf(Color(0xFF132442), Color(0xFF090D18), Color(0xFF21183A)))
                                ),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(Icons.Default.PlayArrow, null, tint = AppCyan, modifier = Modifier.size(52.dp))
                                    Text("YOUR ENTERTAINMENT HUB", color = Color.White, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                                    Text("Select a channel below to start streaming", color = AppMuted, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(if (playerMessage.startsWith("LIVE")) AppCyan else AppViolet))
                    Spacer(Modifier.width(7.dp))
                    Text(playerMessage, color = AppMuted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Search channels, languages, categories…", fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, null, tint = AppCyan) },
                    shape = RoundedCornerShape(15.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AppCyan,
                        unfocusedBorderColor = Color(0xFF293954),
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        cursorColor = AppCyan
                    )
                )

                Spacer(Modifier.height(9.dp))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    categories.forEach { item ->
                        FilterChip(
                            selected = category == item,
                            onClick = { category = item },
                            label = { Text(item, fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = AppCyan.copy(alpha = .18f),
                                selectedLabelColor = AppCyan,
                                labelColor = AppMuted
                            )
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (isLoading) loadMessage else "${filtered.size} CHANNELS · ${channels.size} INDEXED",
                        color = AppMuted,
                        fontSize = 9.sp,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    TextButton(onClick = { favouritesOnly = !favouritesOnly; category = if (favouritesOnly) "All" else "Favourites" }) {
                        Icon(Icons.Default.Favorite, null, tint = AppViolet, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (favouritesOnly) "All channels" else "Favourites", fontSize = 10.sp, color = AppViolet)
                    }
                }
            }

            if (isLoading && channels.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = AppCyan)
                }
            } else if (channels.isEmpty()) {
                Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(loadMessage, color = Color.White)
                    Button(onClick = onReload) { Text("Retry") }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(filtered, key = { it.id + it.title }) { channel ->
                        ChannelTile(
                            channel = channel,
                            selected = selected?.id == channel.id,
                            favourite = channel.id in favourites,
                            onClick = { onSelect(channel) },
                            onFavourite = { onToggleFavourite(channel) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelTile(
    channel: Channel,
    selected: Boolean,
    favourite: Boolean,
    onClick: () -> Unit,
    onFavourite: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().height(132.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        border = androidx.compose.foundation.BorderStroke(
            if (selected) 1.5.dp else 0.7.dp,
            if (selected) AppCyan else Color(0xFF273650)
        ),
        colors = CardDefaults.cardColors(containerColor = AppPanel)
    ) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().weight(1f).background(AppPanel2)) {
                if (channel.imageUrl.isNotBlank()) {
                    AsyncImage(
                        model = channel.imageUrl,
                        contentDescription = channel.title,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop
                    )
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(channel.title.take(2).uppercase(), color = AppCyan, fontSize = 26.sp, fontWeight = FontWeight.Black)
                    }
                }
                Surface(
                    Modifier.align(Alignment.TopStart).padding(7.dp),
                    color = Color(0xCC07101D),
                    shape = RoundedCornerShape(6.dp)
                ) { Text(channel.category.uppercase(), color = AppCyan, fontSize = 7.sp, modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) }
                IconButton(
                    onClick = onFavourite,
                    modifier = Modifier.align(Alignment.TopEnd).size(34.dp)
                ) {
                    Icon(
                        if (favourite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = "Favourite",
                        tint = if (favourite) Color(0xFFFF6D9A) else Color.White,
                        modifier = Modifier.size(17.dp)
                    )
                }
                if (selected) {
                    Surface(Modifier.align(Alignment.BottomEnd).padding(7.dp), color = AppCyan, shape = CircleShape) {
                        Text("PLAYING", color = AppBackground, fontSize = 7.sp, fontWeight = FontWeight.Black, modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp))
                    }
                }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 7.dp)) {
                Text(channel.title, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    channel.language.ifBlank { channel.category },
                    color = AppMuted,
                    fontSize = 9.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
