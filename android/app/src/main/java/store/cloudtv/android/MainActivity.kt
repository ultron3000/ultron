package store.cloudtv.android

import android.content.Context
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.*
import java.net.HttpURLConnection
import java.net.URL

private val bg=Color(0xFF050914); private val panel=Color(0xFF111B2E)
private val cyan=Color(0xFF64E8F2); private val violet=Color(0xFF9D82FF)
private const val CATALOGUE="https://raw.githubusercontent.com/ultron3000/ultron/main/cloudtv-app-catalogue.json"

data class Media(val id:String,val title:String,val type:String,val image:String,val backdrop:String,val description:String,val category:String,val badge:String,val year:String,val raw:JSONObject)
class MainActivity:ComponentActivity(){
 private val movies=mutableStateListOf<Media>(); private val series=mutableStateListOf<Media>(); private val channels=mutableStateListOf<Media>()
 private val loading=mutableStateOf(true); private val message=mutableStateOf("Synchronising the Cloud TV universe…")
 private val selected=mutableStateOf<Media?>(null); private val episodes=mutableStateListOf<Media>()
 private val playing=mutableStateOf<Media?>(null); private val webFallback=mutableStateOf<String?>(null); private val query=mutableStateOf("")
 private lateinit var player:ExoPlayer; private var web:WebView?=null
 override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState)
  window.statusBarColor=android.graphics.Color.rgb(5,9,20);window.navigationBarColor=android.graphics.Color.rgb(5,9,20)
  player=ExoPlayer.Builder(this).build()
  setContent { CloudApp(movies,series,channels,loading.value,message.value,selected.value,episodes,playing.value,query.value,
   {query.value=it},{loadCatalogue()},{open(it)},{play(it)},{closePlayer()},{selected.value=null},webFallback.value) }
  loadCatalogue()
 }
 private fun loadCatalogue(){loading.value=true;lifecycleScope.launch{
  val result=runCatching{withContext(Dispatchers.IO){val c=URL(CATALOGUE).openConnection() as HttpURLConnection;c.connectTimeout=15000;c.readTimeout=30000;c.setRequestProperty("Cache-Control","no-cache");val j=JSONObject(c.inputStream.bufferedReader().use{it.readText()});c.disconnect();j}}
  result.onSuccess{j->cacheCatalogue=j.toString();movies.clear();series.clear();channels.clear()
   val ma=j.optJSONArray("movies")?:JSONArray();for(i in 0 until ma.length())ma.optJSONObject(i)?.let{movies.add(media(it,"movie",i))}
   val sa=j.optJSONArray("series")?:JSONArray();for(i in 0 until sa.length())sa.optJSONObject(i)?.let{series.add(media(it,"series",i))}
   val ca=j.optJSONArray("channels")?:JSONArray();for(i in 0 until ca.length())ca.optJSONObject(i)?.let{channels.add(media(it,"live",i))}
   message.value="NEXUS SYNC · ${movies.size} films · ${series.size} series · ${channels.size} live signals";loading.value=false
  }.onFailure{message.value="Catalogue connection failed · ${it.message}";loading.value=false}
 }}
 private fun media(o:JSONObject,type:String,i:Int):Media{
  val title=o.optString("title",o.optString("name","Untitled"));val video=o.opt("video")
  val image=o.optString("image",o.optString("img",o.optString("poster",o.optString("posterUrl",""))))
  return Media(o.optString("id","$type-$i-${title.hashCode()}"),title,type,image,o.optString("backdrop",image),
   o.optString("description",o.optString("overview",o.optString("subtitle",""))),
   o.optString("category",o.optString("genre","")),o.optString("badge",o.optString("network","")),
   o.optString("year",o.optString("releaseYear","")),o)
 }
 private fun open(m:Media){selected.value=m;episodes.clear()
  if(m.type=="series"){
   val slug=m.raw.optString("_source").ifBlank{m.raw.optString("url")}.substringAfterLast('/').substringBefore('?').substringBeforeLast(".html")
   val d=runCatching{JSONObject(cacheCatalogue).optJSONObject("seriesDetails")?.optJSONObject(slug)}.getOrNull()
   val arr=d?.optJSONArray("items")
   if(arr!=null)for(i in 0 until arr.length())arr.optJSONObject(i)?.let{episodes.add(media(it,"episode",i))}
  }
 }
 private var cacheCatalogue:String=""
 private fun play(m:Media){
  playing.value=m;web?.stopLoading();player.stop();player.clearMediaItems()
  val v=m.raw.opt("video");val stream=when(v){is String->v;is JSONObject->v.optString("url",v.optString("mpd",v.optString("m3u8",v.optString("high"))));else->m.raw.optString("url",m.raw.optString("link"))}
  if(stream.startsWith("http")&& !stream.contains("turboembed") && !stream.contains("embed",true)){
   player.setMediaItem(MediaItem.fromUri(stream));player.prepare();player.play()
  }
 }
 private fun closePlayer(){playing.value=null;webFallback.value=null;player.pause();player.clearMediaItems();web?.stopLoading()}
 override fun onDestroy(){web?.destroy();player.release();super.onDestroy()}
 @Composable fun CloudApp(movies:List<Media>,series:List<Media>,channels:List<Media>,loading:Boolean,message:String,selected:Media?,episodes:List<Media>,playing:Media?,query:String,onQuery:(String)->Unit,onRefresh:()->Unit,onOpen:(Media)->Unit,onPlay:(Media)->Unit,onClose:()->Unit,onBack:()->Unit,webFallback:String?){
  var tab by remember{mutableStateOf("FOR YOU")}
  val all=when(tab){"MOVIES"->movies;"SERIES"->series;"ANIMATION"->movies.filter{it.category.contains("animation",true)||it.raw.optString("_source").contains("animation",true)};"LIVE"->channels;else->movies+series}
  val filtered=all.filter{it.title.contains(query,true)||it.category.contains(query,true)||it.badge.contains(query,true)}
  MaterialTheme(colorScheme=darkColorScheme(primary=cyan,background=bg,surface=panel)){
   Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF111D39),bg,Color(0xFF090D18))))){
    Column(Modifier.fillMaxSize().statusBarsPadding()){
     Row(Modifier.fillMaxWidth().padding(horizontal=20.dp, vertical=13.dp),verticalAlignment=Alignment.CenterVertically){
      Column(Modifier.weight(1f)){Text("CLOUD TV",fontSize=23.sp,fontWeight=FontWeight.Black,color=Color.White,letterSpacing=3.sp);Text("NEXUS  ·  ENTERTAINMENT MULTIVERSE",fontSize=8.sp,color=cyan,letterSpacing=1.6.sp)}
      IconButton(onClick=onRefresh){Icon(Icons.Default.Refresh,null,tint=cyan)}
     }
     Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=14.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
      listOf("FOR YOU","MOVIES","SERIES","ANIMATION","LIVE").forEach{t->FilterChip(selected=tab==t,onClick={tab=t},label={Text(t,fontSize=10.sp,letterSpacing=1.sp)},colors=FilterChipDefaults.filterChipColors(selectedContainerColor=cyan.copy(.2f),selectedLabelColor=cyan))}
     }
     Row(Modifier.fillMaxWidth().padding(horizontal=18.dp, vertical=9.dp).clip(RoundedCornerShape(15.dp)).background(panel).padding(13.dp),verticalAlignment=Alignment.CenterVertically){
      Icon(Icons.Default.Search,null,tint=cyan);Spacer(Modifier.width(9.dp));BasicTextField(query,onQuery,Modifier.weight(1f),singleLine=true,textStyle=androidx.compose.ui.text.TextStyle(color=Color.White,fontSize=13.sp),decorationBox={inner->if(query.isEmpty())Text("Search 4,900+ titles, studios, worlds…",color=Color.Gray,fontSize=12.sp);inner()})
     }
     if(selected!=null){
      Row(Modifier.fillMaxWidth().padding(14.dp),verticalAlignment=Alignment.CenterVertically){Text("← BACK TO DISCOVERY",Modifier.clickable{onBack()}.weight(1f),color=cyan,fontSize=11.sp);Text(selected.badge,color=violet,fontSize=10.sp)}
      AsyncImage(selected.backdrop,selected.title,Modifier.fillMaxWidth().height(220.dp).padding(horizontal=14.dp).clip(RoundedCornerShape(22.dp)),contentScale=androidx.compose.ui.layout.ContentScale.Crop)
      Text(selected.title,Modifier.padding(start=18.dp,top=14.dp),fontSize=25.sp,fontWeight=FontWeight.Black,color=Color.White)
      Text(listOf(selected.year,selected.category,selected.badge).filter{it.isNotBlank()}.joinToString("  ·  "),Modifier.padding(horizontal=18.dp, vertical=5.dp),color=cyan,fontSize=10.sp)
      Text(selected.description,Modifier.padding(horizontal=18.dp, vertical=7.dp),color=Color.LightGray,fontSize=12.sp,lineHeight=18.sp)
      Button(onClick={onPlay(selected)},Modifier.padding(horizontal=18.dp),colors=ButtonDefaults.buttonColors(containerColor=cyan,contentColor=bg)){Icon(Icons.Default.PlayArrow,null);Text(" PLAY NOW")}
      if(episodes.isNotEmpty()){Text("SEASONS & EPISODES",Modifier.padding(18.dp),color=cyan,fontWeight=FontWeight.Bold);LazyRow(contentPadding=PaddingValues(horizontal=14.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)){items(episodes){CardTile(it){onPlay(it)}}}}
     }else{
      if(tab=="FOR YOU"&&query.isBlank()){
       Box(Modifier.fillMaxWidth().padding(14.dp).height(230.dp).clip(RoundedCornerShape(25.dp)).background(Brush.linearGradient(listOf(Color(0xFF203B65),Color(0xFF311D57),Color(0xFF091421))))){
        Column(Modifier.align(Alignment.BottomStart).padding(20.dp)){
         Text("THE NEXT UNIVERSE OF ENTERTAINMENT",color=cyan,fontSize=9.sp,letterSpacing=1.8.sp)
         Text("One signal.\nInfinite stories.",color=Color.White,fontSize=32.sp,lineHeight=34.sp,fontWeight=FontWeight.Black)
         Text(message,color=Color.LightGray,fontSize=9.sp,maxLines=1)
        }
       }
       Shelf("TRENDING MOVIES · FRESH FROM YOUR LIBRARY",movies.take(20)){onOpen(it)}
       Shelf("SERIES UNIVERSE · NEW SEASONS & EPISODES",series.take(20)){onOpen(it)}
       Shelf("ANIMATION WORLDS · PIXAR TO DREAMWORKS",movies.filter{it.category.contains("animation",true)||it.raw.optString("_source").contains("animation",true)}.take(24)){onOpen(it)}
       Shelf("LIVE SIGNALS",channels.take(18)){onOpen(it)}
      }else{
       Text(if(loading)"SYNCING CATALOGUE…" else "${filtered.size} TITLES · ${tab}",Modifier.padding(16.dp),color=cyan,fontSize=10.sp)
       androidx.compose.foundation.lazy.grid.LazyVerticalGrid(columns=androidx.compose.foundation.lazy.grid.GridCells.Fixed(3),contentPadding=PaddingValues(10.dp),horizontalArrangement=Arrangement.spacedBy(9.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
        items(count=filtered.size,key={index->filtered[index].id}){index->val entry=filtered[index];CardTile(entry){onOpen(entry)}}
       }
      }
     }
    }
    if(playing!=null){
     Surface(Modifier.fillMaxWidth().align(Alignment.BottomCenter),color=Color(0xFF080E1B),shadowElevation=24.dp){
      Column(Modifier.padding(12.dp)){
       Row(verticalAlignment=Alignment.CenterVertically){Text("NOW PLAYING · ${playing.title}",Modifier.weight(1f),color=cyan,fontSize=11.sp,fontWeight=FontWeight.Bold);IconButton(onClick=onClose){Icon(Icons.Default.Close,null,tint=Color.White)}}
       if(webFallback!=null) AndroidView(factory={ctx->WebView(ctx).apply{settings.javaScriptEnabled=true;settings.domStorageEnabled=true;settings.mediaPlaybackRequiresUserGesture=false;webChromeClient=WebChromeClient();webViewClient=WebViewClient();loadUrl(webFallback)}},modifier=Modifier.fillMaxWidth().height(210.dp),update={view->if(view.url!=webFallback)view.loadUrl(webFallback)}) else AndroidView(factory={ctx->PlayerView(ctx).apply{layoutParams=ViewGroup.LayoutParams(-1,-1);player=this@MainActivity.player;useController=true}},modifier=Modifier.fillMaxWidth().height(210.dp),update={view->view.player=this@MainActivity.player})
      }
     }
    }
   }
  }
 }
 @Composable fun Shelf(title:String,entries:List<Media>,onOpen:(Media)->Unit){if(entries.isNotEmpty()){Text(title,Modifier.padding(start=18.dp,top=17.dp,bottom=9.dp),color=cyan,fontSize=10.sp,fontWeight=FontWeight.Bold,letterSpacing=1.3.sp);LazyRow(contentPadding=PaddingValues(horizontal=14.dp),horizontalArrangement=Arrangement.spacedBy(11.dp)){items(entries){entry->CardTile(entry){onOpen(entry)}}}}}
 @Composable fun CardTile(m:Media,onClick:()->Unit){Column(Modifier.width(118.dp).clickable{onClick()}.graphicsLayer{rotationY=-2f;cameraDistance=18f}){Box(Modifier.fillMaxWidth().height(166.dp).clip(RoundedCornerShape(13.dp)).background(panel).border(1.dp,Color.White.copy(.09f),RoundedCornerShape(13.dp))){if(m.image.isNotBlank())AsyncImage(m.image,m.title,Modifier.fillMaxSize(),contentScale=androidx.compose.ui.layout.ContentScale.Crop) else Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){Text(m.title.take(2),color=cyan,fontSize=25.sp)};if(m.badge.isNotBlank())Text(m.badge.uppercase(),Modifier.align(Alignment.BottomStart).padding(5.dp).clip(RoundedCornerShape(5.dp)).background(Color(0xDD091525)).padding(4.dp),color=cyan,fontSize=7.sp)};Text(m.title,Modifier.padding(top=6.dp),color=Color.White,fontSize=11.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis);Text(listOf(m.year,m.category).filter{it.isNotBlank()}.joinToString(" · "),color=Color.Gray,fontSize=8.sp,maxLines=1)}}
}
