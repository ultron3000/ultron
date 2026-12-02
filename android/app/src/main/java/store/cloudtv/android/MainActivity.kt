package store.cloudtv.android

import android.os.Bundle
import android.webkit.*
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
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

private val bg=Color(0xFF070B14); private val panel=Color(0xFF121B2B); private val cyan=Color(0xFF67E8F9); private val purple=Color(0xFF9B8AFB)
private const val FEED="https://raw.githubusercontent.com/ultron3000/ultron/main/cloudtv-app-catalogue.json"
data class Media(val id:String,val title:String,val type:String,val image:String,val description:String,val category:String,val badge:String,val year:String,val raw:JSONObject)
class MainActivity:ComponentActivity(){
 private val movies=mutableStateListOf<Media>();private val shows=mutableStateListOf<Media>();private val live=mutableStateListOf<Media>()
 private val loading=mutableStateOf(true);private val status=mutableStateOf("Connecting to Cloud TV library…")
 private val selected=mutableStateOf<Media?>(null);private val episodes=mutableStateListOf<Media>()
 private val playing=mutableStateOf<Media?>(null);private val webUrl=mutableStateOf<String?>(null);private val webConfig=mutableStateOf<JSONObject?>(null)
 private val search=mutableStateOf("");private var catalogue=JSONObject()
 private lateinit var exo:ExoPlayer
 override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);window.statusBarColor=android.graphics.Color.rgb(7,11,20);window.navigationBarColor=android.graphics.Color.rgb(7,11,20);exo=ExoPlayer.Builder(this).build()
  setContent{AppScreen()};refresh()
 }
 private fun refresh(){loading.value=true;lifecycleScope.launch{val result=runCatching{withContext(Dispatchers.IO){val c=URL(FEED).openConnection() as HttpURLConnection;c.connectTimeout=12000;c.readTimeout=25000;c.setRequestProperty("Cache-Control","no-cache");val body=c.inputStream.bufferedReader().use{it.readText()};c.disconnect();JSONObject(body)}}
  result.onSuccess{j->catalogue=j;movies.clear();shows.clear();live.clear();fun add(arr:JSONArray?,dest:MutableList<Media>,type:String){if(arr!=null)for(i in 0 until arr.length())arr.optJSONObject(i)?.let{dest.add(toMedia(it,type,i))}}
   add(j.optJSONArray("movies"),movies,"movie");add(j.optJSONArray("series"),shows,"series");add(j.optJSONArray("channels"),live,"live")
   status.value="${movies.size} movies & animation · ${shows.size} series · ${live.size} live channels";loading.value=false
  }.onFailure{status.value="Offline — ${it.localizedMessage}";loading.value=false}
 }}
 private fun toMedia(o:JSONObject,type:String,i:Int):Media{val title=o.optString("title",o.optString("name","Untitled"));return Media(o.optString("id","$type-$i-${title.hashCode()}"),title,type,o.optString("image",o.optString("img",o.optString("poster",o.optString("logo","")))),o.optString("description",o.optString("overview",o.optString("subtitle",""))),o.optString("category",o.optString("genre",o.optString("language",""))),o.optString("badge",o.optString("network","")),o.optString("year",o.optString("releaseYear","")),o)}
 private fun open(m:Media){selected.value=m;episodes.clear();if(m.type=="series"){val url=m.raw.optString("url",m.raw.optString("href"));val slug=url.substringBefore("?").substringAfterLast("/").substringBeforeLast(".html").substringBeforeLast(".htm");val detail=catalogue.optJSONObject("seriesDetails")?.optJSONObject(slug);val arr=detail?.optJSONArray("items");if(arr!=null)for(i in 0 until arr.length())arr.optJSONObject(i)?.let{episodes.add(toMedia(it,"episode",i))}}}
 private fun play(m:Media){val v=m.raw.opt("video");val cfg=if(v is JSONObject)v else JSONObject();val src=when(v){is String->v;is JSONObject->v.optString("mpd",v.optString("high",v.optString("url",v.optString("m3u8"))));else->m.raw.optString("url",m.raw.optString("link"))}
  if(src.isBlank()){status.value="No playable source is listed for this title";return}
  exo.stop();exo.clearMediaItems();webConfig.value=cfg;playing.value=m
  val lower=src.lowercase()
  val direct=lower.contains(".m3u8")||lower.contains(".mpd")||lower.contains(".mp4")||lower.contains(".m4v")||lower.contains(".webm")
  if(direct&&cfg.optString("key").isBlank()){webUrl.value=src;exo.setMediaItem(MediaItem.fromUri(src));exo.prepare();exo.play()}
  else webUrl.value=src
 }
 private fun closePlayer(){playing.value=null;webUrl.value=null;webConfig.value=null;exo.pause();exo.clearMediaItems()}
 override fun onDestroy(){exo.release();super.onDestroy()}
 @Composable private fun AppScreen(){
  var tab by remember{mutableStateOf("HOME")};var sort by remember{mutableStateOf("Recommended")};var category by remember{mutableStateOf("All")};var sortOpen by remember{mutableStateOf(false)}
  val all=when(tab){"MOVIES"->movies;"SERIES"->shows;"ANIMATION"->movies.filter{it.category.contains("animation",true)||it.raw.optString("_source").contains("animation",true)};"LIVE TV"->live;else->movies+shows}
  val categories=remember(tab,all){listOf("All")+all.map{it.category}.filter{it.isNotBlank()}.distinct().sorted()}
  val visible=remember(tab,search.value,sort,category,movies.size,shows.size,live.size){all.filter{(category=="All"||it.category.equals(category,true))&&(search.value.isBlank()||it.title.contains(search.value,true)||it.category.contains(search.value,true)||it.badge.contains(search.value,true))}.let{list->when(sort){"A–Z"->list.sortedBy{it.title.lowercase()};"Newest"->list.sortedByDescending{it.year.toIntOrNull()?:0};"Z–A"->list.sortedByDescending{it.title.lowercase()};else->list}}}
  MaterialTheme(colorScheme=darkColorScheme(primary=cyan,background=bg,surface=panel)){
   Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF182743),bg,Color(0xFF080D17))))){
    Column(Modifier.fillMaxSize().statusBarsPadding()){
     Row(Modifier.fillMaxWidth().padding(horizontal=18.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text("CLOUD TV",fontSize=23.sp,fontWeight=FontWeight.Black,color=Color.White,letterSpacing=2.5.sp);Text("NEXUS  /  STREAMING MULTIVERSE",fontSize=8.sp,color=cyan,letterSpacing=1.4.sp)};IconButton(onClick={refresh()}){Icon(Icons.Default.Refresh,null,tint=cyan)}}
     Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=12.dp),horizontalArrangement=Arrangement.spacedBy(7.dp)){listOf("HOME","MOVIES","SERIES","ANIMATION","LIVE TV").forEach{t->FilterChip(selected=tab==t,onClick={tab=t;category="All"},label={Text(t,fontSize=10.sp)},colors=FilterChipDefaults.filterChipColors(selectedContainerColor=cyan.copy(.2f),selectedLabelColor=cyan))}}
     Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp).clip(RoundedCornerShape(14.dp)).background(panel).padding(horizontal=12.dp,vertical=11.dp),verticalAlignment=Alignment.CenterVertically){Icon(Icons.Default.Search,null,tint=cyan);Spacer(Modifier.width(8.dp));BasicTextField(search.value,{search.value=it},Modifier.weight(1f),singleLine=true,textStyle=androidx.compose.ui.text.TextStyle(color=Color.White,fontSize=13.sp),decorationBox={inner->if(search.value.isEmpty())Text("Search titles, studios, genres…",color=Color.Gray,fontSize=12.sp);inner()});if(search.value.isNotEmpty())IconButton(onClick={search.value=""},modifier=Modifier.size(25.dp)){Icon(Icons.Default.Close,null,tint=Color.Gray)}}
     if(selected.value!=null) DetailView(selected.value!!,episodes,{selected.value=null},{play(it)})
     else if(tab=="HOME"&&search.value.isBlank()) HomeView(movies,shows,live,status.value,{open(it)},{play(it)})
     else {
      Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically){Text("${visible.size} TITLES",Modifier.weight(1f),color=cyan,fontSize=10.sp,fontWeight=FontWeight.Bold)
       Box{Text("SORT  ·  $sort  ▾",Modifier.clickable{sortOpen=true}.clip(RoundedCornerShape(9.dp)).background(panel).padding(9.dp),color=Color.White,fontSize=10.sp);DropdownMenu(expanded=sortOpen,onDismissRequest={sortOpen=false}){listOf("Recommended","A–Z","Z–A","Newest").forEach{DropdownMenuItem(text={Text(it)},onClick={sort=it;sortOpen=false})}}}
      }
      Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=12.dp,vertical=5.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){categories.forEach{c->FilterChip(selected=category==c,onClick={category=c},label={Text(c,fontSize=9.sp)},colors=FilterChipDefaults.filterChipColors(selectedContainerColor=purple.copy(.22f),selectedLabelColor=Color.White))}}
      LazyVerticalGrid(columns=GridCells.Adaptive(108.dp),modifier=Modifier.weight(1f),contentPadding=PaddingValues(10.dp),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){items(visible,key={it.id}){MediaCard(it){open(it)}}}
     }
    }
    if(playing.value!=null) PlayerOverlay(playing.value!!,webUrl.value,webConfig.value,{closePlayer()})
   }
  }
 }
 @Composable private fun HomeView(m:List<Media>,s:List<Media>,c:List<Media>,status:String,onOpen:(Media)->Unit,onPlay:(Media)->Unit){
  LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=28.dp)){
   item{Box(Modifier.fillMaxWidth().padding(13.dp).height(235.dp).clip(RoundedCornerShape(24.dp)).background(Brush.linearGradient(listOf(Color(0xFF214C76),Color(0xFF4A286B),Color(0xFF0B1424))))){Column(Modifier.align(Alignment.BottomStart).padding(20.dp)){Text("YOUR ENTERTAINMENT UNIVERSE",color=cyan,fontSize=9.sp,letterSpacing=2.sp);Text("Stories without\nboundaries.",color=Color.White,fontSize=32.sp,lineHeight=35.sp,fontWeight=FontWeight.Black);Text(status,color=Color.LightGray,fontSize=9.sp)}}}
   item{Shelf("TRENDING MOVIES",m.take(30),onOpen)}
   item{Shelf("SERIES TO DISCOVER",s.take(30),onOpen)}
   item{Shelf("ANIMATION WORLDS",m.filter{it.category.contains("animation",true)||it.raw.optString("_source").contains("animation",true)}.take(30),onOpen)}
   item{Shelf("LIVE TV",c.take(30),onOpen)}
   item{Shelf("LATEST ARRIVALS",m.sortedByDescending{it.year.toIntOrNull()?:0}.take(30),onOpen)}
  }
 }
 @Composable private fun DetailView(m:Media,eps:List<Media>,back:()->Unit,onPlay:(Media)->Unit){
  LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=25.dp)){
   item{Text("‹  BACK TO DISCOVERY",Modifier.clickable{back()}.padding(16.dp),color=cyan,fontSize=11.sp,fontWeight=FontWeight.Bold)}
   item{AsyncImage(m.image,m.title,Modifier.fillMaxWidth().height(270.dp).padding(horizontal=14.dp).clip(RoundedCornerShape(20.dp)),contentScale=androidx.compose.ui.layout.ContentScale.Crop)}
   item{Text(m.title,Modifier.padding(start=18.dp,top=14.dp),color=Color.White,fontSize=26.sp,fontWeight=FontWeight.Black)}
   item{Text(listOf(m.year,m.category,m.badge).filter{it.isNotBlank()}.joinToString("  ·  "),Modifier.padding(horizontal=18.dp,vertical=6.dp),color=cyan,fontSize=10.sp)}
   item{Text(m.description,Modifier.padding(horizontal=18.dp,vertical=8.dp),color=Color.LightGray,fontSize=13.sp,lineHeight=19.sp)}
   item{Button(onClick={onPlay(m)},Modifier.padding(horizontal=18.dp),colors=ButtonDefaults.buttonColors(containerColor=cyan,contentColor=bg)){Icon(Icons.Default.PlayArrow,null);Text(" PLAY NOW")}}
   if(eps.isNotEmpty()){item{Text("SEASONS & EPISODES",Modifier.padding(18.dp),color=cyan,fontWeight=FontWeight.Bold)};items(eps){e->Row(Modifier.fillMaxWidth().clickable{onPlay(e)}.padding(horizontal=16.dp,vertical=9.dp),verticalAlignment=Alignment.CenterVertically){AsyncImage(e.image,e.title,Modifier.size(112.dp,68.dp).clip(RoundedCornerShape(9.dp)),contentScale=androidx.compose.ui.layout.ContentScale.Crop);Column(Modifier.weight(1f).padding(start=10.dp)){Text(e.title,color=Color.White,fontSize=12.sp,fontWeight=FontWeight.Bold);Text(e.description,color=Color.Gray,fontSize=10.sp,maxLines=2,overflow=TextOverflow.Ellipsis)};Icon(Icons.Default.PlayCircle,null,tint=cyan)}}}
  }
 }
 @Composable private fun Shelf(title:String,entries:List<Media>,onOpen:(Media)->Unit){if(entries.isNotEmpty()){itemHeader(title);LazyRow(contentPadding=PaddingValues(horizontal=14.dp),horizontalArrangement=Arrangement.spacedBy(11.dp)){items(entries,key={it.id}){MediaCard(it){onOpen(it)}}}}}
 @Composable private fun itemHeader(title:String){Text(title,Modifier.padding(start=17.dp,top=17.dp,bottom=9.dp),color=cyan,fontSize=10.sp,fontWeight=FontWeight.Bold,letterSpacing=1.2.sp)}
 @Composable private fun MediaCard(m:Media,onClick:()->Unit){Column(Modifier.width(116.dp).clickable{onClick()}){Box(Modifier.fillMaxWidth().height(164.dp).clip(RoundedCornerShape(12.dp)).background(panel).border(1.dp,Color.White.copy(.08f),RoundedCornerShape(12.dp))){if(m.image.isNotBlank())AsyncImage(m.image,m.title,Modifier.fillMaxSize(),contentScale=androidx.compose.ui.layout.ContentScale.Crop)else Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){Text(m.title.take(2),color=cyan,fontSize=24.sp)};if(m.badge.isNotBlank())Text(m.badge.uppercase(),Modifier.align(Alignment.BottomStart).padding(5.dp).clip(RoundedCornerShape(5.dp)).background(Color(0xDD08111F)).padding(4.dp),color=cyan,fontSize=7.sp)};Text(m.title,Modifier.padding(top=6.dp),color=Color.White,fontSize=11.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis);Text(listOf(m.year,m.category).filter{it.isNotBlank()}.joinToString(" · "),color=Color.Gray,fontSize=8.sp,maxLines=1)}}
 @Composable private fun PlayerOverlay(m:Media,url:String?,cfg:JSONObject?,close:()->Unit){Column(Modifier.fillMaxSize().background(Color.Black).padding(top=24.dp)){Row(Modifier.fillMaxWidth().padding(8.dp),verticalAlignment=Alignment.CenterVertically){Text(m.title,Modifier.weight(1f),color=Color.White,fontWeight=FontWeight.Bold);IconButton(onClick=close){Icon(Icons.Default.Close,null,tint=Color.White)}}
  if(url!=null&&cfg?.optString("key")?.isNotBlank()==true){AndroidView(factory={ctx->WebView(ctx).apply{settings.javaScriptEnabled=true;settings.domStorageEnabled=true;settings.mediaPlaybackRequiresUserGesture=false;settings.allowContentAccess=true;webChromeClient=WebChromeClient();webViewClient=WebViewClient();val html="""<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"><script src="https://cdnjs.cloudflare.com/ajax/libs/shaka-player/4.7.11/shaka-player.compiled.js"></script></head><body style="margin:0;background:#000"><video id="v" controls autoplay playsinline style="width:100vw;height:55vh"></video><script>async function go(){const p=new shaka.Player(document.getElementById('v'));p.configure({drm:{clearKeys:{'${cfg.optString("key").substringBefore(":")}':'${cfg.optString("key").substringAfter(":")}'}}});await p.load('${url}');}go().catch(console.error);</script></body></html>""";loadDataWithBaseURL("https://cloudtv.store/",html,"text/html","UTF-8",null)}},modifier=Modifier.fillMaxWidth().weight(1f))}
  else if(url!=null&&(url.contains("turboembed")||!(url.contains(".m3u8")||url.contains(".mpd")||url.contains(".mp4")||url.contains(".webm")))){AndroidView(factory={ctx->WebView(ctx).apply{settings.javaScriptEnabled=true;settings.domStorageEnabled=true;settings.mediaPlaybackRequiresUserGesture=false;settings.allowContentAccess=true;webChromeClient=WebChromeClient();webViewClient=WebViewClient();loadUrl(url)}},modifier=Modifier.fillMaxWidth().weight(1f))}
  else AndroidView(factory={ctx->PlayerView(ctx).apply{layoutParams=ViewGroup.LayoutParams(-1,-1);player=this@MainActivity.exo;useController=true}},modifier=Modifier.fillMaxWidth().weight(1f),update={it.player=this@MainActivity.exo})
 }}
}
