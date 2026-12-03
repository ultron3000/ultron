package store.cloudtv.android

import android.os.Bundle
import android.os.Build
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.provider.Settings
import android.webkit.*
import android.view.View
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
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import androidx.work.*
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.*
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val bg=Color(0xFF070B14)
private val panel=Color(0xFF121B2B)
private val cyan=Color(0xFF67E8F9)
private val purple=Color(0xFF9B8AFB)
private const val FEED="https://raw.githubusercontent.com/ultron3000/ultron/main/cloudtv-app-catalogue.json"
private const val CHANNELS2="https://raw.githubusercontent.com/ultron3000/ultron/main/channels2.json"
private const val CACHE="cloudtv-app-catalogue.json"

private fun fetchChannels2():JSONArray {
 val connection=URL(CHANNELS2+"?refresh="+System.currentTimeMillis()).openConnection() as HttpURLConnection
 connection.connectTimeout=15000;connection.readTimeout=45000
 connection.setRequestProperty("Cache-Control","no-cache")
 return try { JSONArray(connection.inputStream.bufferedReader().use{it.readText()}) } finally { connection.disconnect() }
}
private const val CLOUD_TV_LOGO="https://static.readdy.ai/image/0ece273271e400e488b9947cb1e99e9a/a79b6f32c71c4ee2094ead0eb9c84c9b.png"
private const val UPDATE_FEED="https://raw.githubusercontent.com/ultron3000/ultron/main/android-update.json"

data class Media(val id:String,val title:String,val type:String,val image:String,val description:String,val category:String,val badge:String,val year:String,val trailerId:String,val raw:JSONObject)

class CatalogueRefreshWorker(context:android.content.Context,params:WorkerParameters):CoroutineWorker(context,params){
 override suspend fun doWork():Result=withContext(Dispatchers.IO){
  try{
   val connection=URL(FEED+"?refresh="+System.currentTimeMillis()).openConnection() as HttpURLConnection
   connection.connectTimeout=12000;connection.readTimeout=30000
   connection.setRequestProperty("Cache-Control","no-cache")
   val body=connection.inputStream.bufferedReader().use{it.readText()}
   connection.disconnect()
   val catalogue=JSONObject(body)
   catalogue.put("channels",fetchChannels2())
   File(applicationContext.filesDir,CACHE).writeText(catalogue.toString())
   Result.success()
  }catch(e:Exception){Result.retry()}
 }
}

class MainActivity:ComponentActivity(){
 private val movies=mutableStateListOf<Media>()
 private val shows=mutableStateListOf<Media>()
 private val live=mutableStateListOf<Media>()
 private val curated=mutableStateListOf<Media>()
 private val sequels=mutableStateListOf<Media>()
 private val studioCollections=mutableStateListOf<Pair<String,List<String>>>()
 private val catalogueRevision=mutableIntStateOf(0)
 private val loading=mutableStateOf(true)
 private val status=mutableStateOf("Connecting to Cloud TV…")
 private val lastSynced=mutableStateOf("Not synced yet")
 private val repoGeneratedAt=mutableStateOf("")
 private val syncing=mutableStateOf(false)
 private val appUpdateStatus=mutableStateOf("Not checked yet")
 private val appUpdateAvailable=mutableStateOf(false)
 private val appUpdateVersion=mutableStateOf("")
 private val appUpdateUrl=mutableStateOf("")
 private var updateDownloadId=-1L
 private var pendingUpdateUri:Uri?=null
 private val updateReceiver=object:BroadcastReceiver(){override fun onReceive(context:Context?,intent:Intent?){if(intent?.action==DownloadManager.ACTION_DOWNLOAD_COMPLETE&&intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID,-1L)==updateDownloadId)finishUpdateDownload()}}
 private val selected=mutableStateOf<Media?>(null)
 private val episodes=mutableStateListOf<Media>()
 private val playing=mutableStateOf<Media?>(null)
 private val webUrl=mutableStateOf<String?>(null)
 private val webConfig=mutableStateOf<JSONObject?>(null)
 private val trailerPlaying=mutableStateOf<String?>(null)
 private var catalogue=JSONObject()
 private var lastRefreshElapsed=0L
 private var customPlayerView:View?=null
 private var customPlayerCallback:WebChromeClient.CustomViewCallback?=null
 private var previousSystemUiVisibility=0

 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState)
  window.statusBarColor=android.graphics.Color.rgb(7,11,20)
  window.navigationBarColor=android.graphics.Color.rgb(7,11,20)
  getSharedPreferences("cloudtv_sync",MODE_PRIVATE).let{prefs->lastSynced.value=prefs.getString("last_synced","Not synced yet")?: "Not synced yet";repoGeneratedAt.value=prefs.getString("catalogue_generated_at","")?: ""}
  scheduleCatalogueRefresh()
  setContent{AppScreen()}
  loadCacheThenRefresh()
  registerUpdateReceiver()
  checkForAppUpdate()
 }
 private fun scheduleCatalogueRefresh(){
  val request=PeriodicWorkRequestBuilder<CatalogueRefreshWorker>(15,TimeUnit.MINUTES).build()
  WorkManager.getInstance(this).enqueueUniquePeriodicWork("cloudtv-catalogue-refresh",ExistingPeriodicWorkPolicy.KEEP,request)
 }
 override fun onResume(){super.onResume();val now=android.os.SystemClock.elapsedRealtime();if(now-lastRefreshElapsed>300000L)refreshCatalogue(false);if(pendingUpdateUri!=null&&(Build.VERSION.SDK_INT<26||packageManager.canRequestPackageInstalls()))installPendingUpdate()}
 private fun loadCacheThenRefresh(){
  lifecycleScope.launch{
   withContext(Dispatchers.IO){runCatching{File(filesDir,CACHE).takeIf{it.exists()}?.readText()?.let{JSONObject(it)}}}.getOrNull()?.let{applyCatalogue(it)}
   refreshCatalogue(false)
  }
 }
 private fun refreshCatalogue(showLoading:Boolean=true){
  lastRefreshElapsed=android.os.SystemClock.elapsedRealtime()
  if(showLoading){loading.value=true;status.value="Syncing the latest Cloud TV repository data…"}
  syncing.value=true
  lifecycleScope.launch{
   val result=runCatching{withContext(Dispatchers.IO){
    val connection=URL(FEED+"?refresh="+System.currentTimeMillis()).openConnection() as HttpURLConnection
    connection.connectTimeout=12000;connection.readTimeout=30000
    connection.setRequestProperty("Cache-Control","no-cache")
    val body=connection.inputStream.bufferedReader().use{it.readText()}
    connection.disconnect()
    JSONObject(body).also{catalogue->catalogue.put("channels",fetchChannels2());File(filesDir,CACHE).writeText(catalogue.toString())}
   }}
   result.onSuccess{j->lastSynced.value=SimpleDateFormat("dd MMM yyyy, hh:mm a",Locale.getDefault()).format(Date());repoGeneratedAt.value=j.optString("generatedAt");getSharedPreferences("cloudtv_sync",MODE_PRIVATE).edit().putString("last_synced",lastSynced.value).putString("catalogue_generated_at",repoGeneratedAt.value).apply();applyCatalogue(j)}
    .onFailure{e->status.value=if(movies.isEmpty())"Offline — showing saved library" else "Sync failed — showing saved library";loading.value=false}
   syncing.value=false
  }
 }
 private fun applyCatalogue(j:JSONObject){
  catalogue=j
  fun fill(name:String,dest:MutableList<Media>,type:String){
   dest.clear();val arr=j.optJSONArray(name)?:JSONArray()
   for(i in 0 until arr.length())arr.optJSONObject(i)?.let{dest.add(toMedia(it,type,i))}
  }
  Snapshot.withMutableSnapshot {
   fill("movies",movies,"movie");fill("series",shows,"series");fill("channels",live,"live")
   curated.clear();val worldArr=j.optJSONArray("curatedWorlds")?:JSONArray()
   for(i in 0 until worldArr.length())worldArr.optJSONObject(i)?.let{curated.add(toMedia(it,"world",i))}
   sequels.clear();val sequelArr=j.optJSONArray("sequels")?:JSONArray()
   for(i in 0 until sequelArr.length())sequelArr.optJSONObject(i)?.let{sequels.add(toMedia(it,"sequel",i))}
   studioCollections.clear();val collections=j.optJSONArray("collections")?:JSONArray()
   for(i in 0 until collections.length())collections.optJSONObject(i)?.let{o->
    val names=o.optJSONArray("items")?:JSONArray()
    studioCollections.add(o.optString("title") to (0 until names.length()).map{names.optString(it)})
   }
   catalogueRevision.intValue++
   status.value=movies.size.toString()+" movies & animation  ·  "+shows.size+" series  ·  "+live.size+" live channels"
   loading.value=false
  }
 }
 private fun toMedia(o:JSONObject,type:String,i:Int):Media{
  val title=o.optString("title",o.optString("name","Untitled"))
  return Media(o.optString("id",type+"-"+i+"-"+title.hashCode()),title,type,
   o.optString("image",o.optString("img",o.optString("poster",o.optString("logo","")))),
   o.optString("description",o.optString("overview",o.optString("subtitle",o.optString("desc","")))),
   o.optString("category",o.optString("genre",o.optString("language",""))),
   o.optString("badge",o.optString("network","")),
   o.optString("year",o.optString("releaseYear","")),
   o.optString("trailerId",""),o)
 }
 private fun open(m:Media){
  selected.value=m;episodes.clear()
  if(m.type=="series"){
   val url=m.raw.optString("url",m.raw.optString("href"))
   val slug=url.substringBefore("?").substringAfterLast("/").substringBeforeLast(".html").substringBeforeLast(".htm")
   val detail=catalogue.optJSONObject("seriesDetails")?.optJSONObject(slug)
   val arr=detail?.optJSONArray("items")
   if(arr!=null)for(i in 0 until arr.length())arr.optJSONObject(i)?.let{episodes.add(toMedia(it,"episode",i))}
  }
 }
 private fun resolveSource(raw:JSONObject):String{
  fun from(value:Any?):String=when(value){
   is String->value.trim()
   is JSONObject->{
    val keys=listOf("mpd","dash","high","url","m3u8","hls","src","file","manifest","stream","playback")
    keys.firstNotNullOfOrNull{k->value.optString(k,"").trim().takeIf{it.isNotBlank()}}
     ?:value.keys().asSequence().mapNotNull{k->value.optString(k,"").trim().takeIf{it.startsWith("http://",true)||it.startsWith("https://",true)}}.firstOrNull().orEmpty()
   }
   else->""
  }
  for(key in listOf("video","stream","playback","source","streamUrl","playbackUrl","src","url","href","link")){
   val value=from(raw.opt(key))
   if(value.isNotBlank())return value
  }
  return ""
 }
 private fun play(m:Media){
  if(m.type=="series"){
   val first=episodes.sortedWith(compareBy<Media>{it.raw.optInt("season",1)}.thenBy{it.raw.optInt("episode",0)}).firstOrNull()
   if(first!=null){play(first);return}
   status.value="No episodes are listed for "+displayTitle(m.title);return
  }
  val src=resolveSource(m.raw)
  if(src.isBlank()){status.value="No playable source is listed for "+m.title;return}
  webUrl.value=src
  webConfig.value=m.raw
  playing.value=m
 }
 private fun switchLive(delta:Int){
  val current=playing.value?:return
  if(live.isEmpty())return
  val index=live.indexOfFirst{it.id==current.id}
  if(index<0)return
  play(live[(index+delta+live.size)%live.size])
 }
 private fun closePlayer(){playing.value=null;webUrl.value=null;webConfig.value=null}
 override fun onBackPressed(){
  if(customPlayerView!=null){(customPlayerView?.parent as? ViewGroup)?.removeView(customPlayerView);customPlayerView=null;customPlayerCallback?.onCustomViewHidden();customPlayerCallback=null;window.decorView.systemUiVisibility=previousSystemUiVisibility;return}
  super.onBackPressed()
 }
 @Suppress("DEPRECATION")
 private fun registerUpdateReceiver(){
  val filter=IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
  if(Build.VERSION.SDK_INT>=33)registerReceiver(updateReceiver,filter,Context.RECEIVER_EXPORTED) else registerReceiver(updateReceiver,filter)
 }
 override fun onDestroy(){runCatching{unregisterReceiver(updateReceiver)};super.onDestroy()}
 @Suppress("DEPRECATION")
 private fun checkForAppUpdate(){
  appUpdateStatus.value="Checking for a newer Cloud TV app build…"
  lifecycleScope.launch{
   val result=runCatching{withContext(Dispatchers.IO){
    val connection=URL(UPDATE_FEED+"?refresh="+System.currentTimeMillis()).openConnection() as HttpURLConnection
    connection.connectTimeout=10000;connection.readTimeout=15000;connection.setRequestProperty("Cache-Control","no-cache")
    val body=connection.inputStream.bufferedReader().use{it.readText()};connection.disconnect();JSONObject(body)
   }}
   result.onSuccess{j->
    val latest=j.optLong("versionCode",0L)
    val current=if(Build.VERSION.SDK_INT>=28)packageManager.getPackageInfo(packageName,0).longVersionCode else packageManager.getPackageInfo(packageName,0).versionCode.toLong()
    val url=j.optString("apkUrl","")
    if(latest<=0L||url.isBlank()){appUpdateAvailable.value=false;appUpdateStatus.value="The in-app update channel is waiting for the one-time stable signing setup."}
    else if(latest>current&&url.startsWith("https://")){appUpdateAvailable.value=true;appUpdateVersion.value=j.optString("versionName","New version");appUpdateUrl.value=url;appUpdateStatus.value="Cloud TV "+appUpdateVersion.value+" is ready to install."}
    else{appUpdateAvailable.value=false;appUpdateStatus.value="You’re using the latest installed app ("+packageManager.getPackageInfo(packageName,0).versionName+")."}
   }.onFailure{appUpdateStatus.value="Could not check app updates. Try again when online."}
  }
 }
 private fun downloadAppUpdate(){
  val url=appUpdateUrl.value
  if(!url.startsWith("https://")){appUpdateStatus.value="No verified update download is available.";return}
  runCatching{
   val manager=getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
   val request=DownloadManager.Request(Uri.parse(url)).setTitle("Cloud TV "+appUpdateVersion.value).setDescription("Downloading the official Cloud TV app update").setMimeType("application/vnd.android.package-archive").setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED).setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS,"CloudTV-update.apk")
   updateDownloadId=manager.enqueue(request);appUpdateStatus.value="Downloading Cloud TV "+appUpdateVersion.value+"…"
  }.onFailure{appUpdateStatus.value="Could not start the app update download."}
 }
 private fun finishUpdateDownload(){
  val manager=getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
  val query=DownloadManager.Query().setFilterById(updateDownloadId)
  manager.query(query)?.use{cursor->
   if(cursor.moveToFirst()){
    val statusIndex=cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
    if(statusIndex>=0&&cursor.getInt(statusIndex)==DownloadManager.STATUS_SUCCESSFUL){
     pendingUpdateUri=manager.getUriForDownloadedFile(updateDownloadId)
     if(pendingUpdateUri!=null)installPendingUpdate() else appUpdateStatus.value="Downloaded update could not be opened."
    }else appUpdateStatus.value="App update download failed. Please retry."
   }
  }
 }
 private fun installPendingUpdate(){
  val uri=pendingUpdateUri?:return
  if(Build.VERSION.SDK_INT>=26&&!packageManager.canRequestPackageInstalls()){
   appUpdateStatus.value="Allow Cloud TV to install updates, then return here."
   startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:$packageName")))
   return
  }
  val install=Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
  startActivity(install);pendingUpdateUri=null;appUpdateStatus.value="Android is ready to install the update. Confirm the system prompt."
 }

 @Composable private fun AppScreen(){
  var tab by remember{mutableStateOf("HOME")}
  var query by remember{mutableStateOf("")}
  var heroIndex by remember{mutableIntStateOf(0)}
  val drawerState= rememberDrawerState(DrawerValue.Closed)
  val drawerScope= rememberCoroutineScope()
  val heroPool=remember(catalogueRevision.intValue,movies.size,shows.size){
   val trending=(movies+shows).filter{it.image.isNotBlank()&&it.raw.has("_releaseSignal")}.shuffled()
   val series=shows.filter{it.image.isNotBlank()&&it.trailerId.isNotBlank()}.shuffled()
   val films=movies.filter{it.image.isNotBlank()&&!it.raw.has("_releaseSignal")}.shuffled()
   val seriesFallback=shows.filter{it.image.isNotBlank()&&it.trailerId.isBlank()}.shuffled()
   buildList { addAll(trending); for(i in 0 until maxOf(series.size,films.size,seriesFallback.size)){if(i<series.size)add(series[i]);if(i<films.size)add(films[i]);if(i<seriesFallback.size)add(seriesFallback[i])} }.distinctBy{it.id}
  }
  val hero=heroPool.getOrNull(if(heroPool.isEmpty())0 else heroIndex%heroPool.size)
  LaunchedEffect(heroPool.size,tab){
   while(tab=="HOME"&&heroPool.size>1){delay(20000);heroIndex=(heroIndex+1)%heroPool.size}
  }
  MaterialTheme(colorScheme=darkColorScheme(primary=cyan,background=bg,surface=panel)){
   ModalNavigationDrawer(drawerState=drawerState,drawerContent={
    ModalDrawerSheet(drawerContainerColor=Color(0xFF0D1727),drawerContentColor=Color.White){
     Column(Modifier.fillMaxWidth().padding(18.dp)){
      Row(verticalAlignment=Alignment.CenterVertically){AsyncImage(CLOUD_TV_LOGO,"Cloud TV logo",Modifier.size(54.dp));Spacer(Modifier.width(12.dp));Column{Text("CLOUD TV",fontSize=20.sp,fontWeight=FontWeight.Black,color=Color.White,letterSpacing=1.5.sp);Text("NEXUS / STREAMING MULTIVERSE",fontSize=8.sp,color=cyan)}}
      Spacer(Modifier.height(18.dp));HorizontalDivider(color=Color.White.copy(.1f))
      Text("REPOSITORY SYNC",Modifier.padding(top=18.dp),color=cyan,fontSize=10.sp,fontWeight=FontWeight.Bold,letterSpacing=1.2.sp)
      Text(if(syncing.value)"Checking GitHub for the newest catalogue…" else status.value,Modifier.padding(top=7.dp),color=Color.White,fontSize=12.sp)
      Text("Last successful sync: "+lastSynced.value,Modifier.padding(top=5.dp),color=Color.LightGray,fontSize=10.sp)
      if(repoGeneratedAt.value.isNotBlank())Text("Repository catalogue: "+repoGeneratedAt.value,Modifier.padding(top=4.dp),color=Color.Gray,fontSize=9.sp)
      Button(onClick={refreshCatalogue(true)},enabled=!syncing.value,modifier=Modifier.fillMaxWidth().padding(top=14.dp),colors=ButtonDefaults.buttonColors(containerColor=cyan,contentColor=bg)){
       if(syncing.value)CircularProgressIndicator(Modifier.size(16.dp),strokeWidth=2.dp,color=bg) else Icon(Icons.Default.Sync,null)
       Spacer(Modifier.width(8.dp));Text(if(syncing.value)"SYNCING…" else "SYNC LATEST REPOSITORY")
      }
      Text("Content updates are fetched directly from the Cloud TV repository.",Modifier.padding(top=10.dp),color=Color.Gray,fontSize=10.sp,lineHeight=14.sp)
      Spacer(Modifier.height(18.dp));HorizontalDivider(color=Color.White.copy(.1f))
      Text("APP UPDATES",Modifier.padding(top=16.dp),color=cyan,fontSize=10.sp,fontWeight=FontWeight.Bold,letterSpacing=1.2.sp)
      Text(appUpdateStatus.value,Modifier.padding(top=7.dp),color=Color.LightGray,fontSize=10.sp,lineHeight=14.sp)
      OutlinedButton(onClick={checkForAppUpdate()},modifier=Modifier.fillMaxWidth().padding(top=9.dp)){Icon(Icons.Default.SystemUpdate,null,tint=cyan);Spacer(Modifier.width(7.dp));Text("CHECK APP UPDATES",color=Color.White)}
      if(appUpdateAvailable.value)Button(onClick={downloadAppUpdate()},modifier=Modifier.fillMaxWidth().padding(top=7.dp),colors=ButtonDefaults.buttonColors(containerColor=cyan,contentColor=bg)){Icon(Icons.Default.Download,null);Spacer(Modifier.width(7.dp));Text("DOWNLOAD "+appUpdateVersion.value.uppercase())}
      Spacer(Modifier.height(20.dp));HorizontalDivider(color=Color.White.copy(.1f))
      Text("EXPLORE",Modifier.padding(top=16.dp,bottom=8.dp),color=cyan,fontSize=10.sp,fontWeight=FontWeight.Bold)
      listOf("HOME","MOVIES","SERIES","STUDIOS","LIVE").forEach{dest->NavigationDrawerItem(label={Text(dest.replaceFirstChar{it.titlecase()})},selected=tab==dest,onClick={tab=dest;selected.value=null;query="";drawerScope.launch{drawerState.close()}},icon={Icon(when(dest){"HOME"->Icons.Default.Home;"MOVIES"->Icons.Default.Movie;"SERIES"->Icons.Default.LiveTv;"STUDIOS"->Icons.Default.AutoAwesomeMosaic;else->Icons.Default.Tv},null,tint=cyan)},colors=NavigationDrawerItemDefaults.colors(unselectedContainerColor=Color.Transparent,selectedContainerColor=cyan.copy(.14f),selectedTextColor=cyan,unselectedTextColor=Color.White))}
     }
    }
   }){
   Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF172943),bg,Color(0xFF080D17))))){
    Column(Modifier.fillMaxSize().statusBarsPadding()){
     Row(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically){
      IconButton(onClick={drawerScope.launch{drawerState.open()}}){Icon(Icons.Default.Menu,"Open menu",tint=cyan)}
      AsyncImage(CLOUD_TV_LOGO,"Cloud TV logo",Modifier.size(width=43.dp,height=39.dp))
      Column(Modifier.weight(1f).padding(start=8.dp).clickable{tab="HOME"}){Text("CLOUD TV",fontSize=19.sp,fontWeight=FontWeight.Black,color=Color.White,letterSpacing=1.5.sp);Text("NEXUS  /  STREAMING MULTIVERSE",fontSize=7.sp,color=cyan,letterSpacing=1.sp)}
      IconButton(onClick={refreshCatalogue(true)},enabled=!syncing.value){if(syncing.value)CircularProgressIndicator(Modifier.size(19.dp),strokeWidth=2.dp,color=cyan) else Icon(Icons.Default.Sync,"Sync repository",tint=cyan)}
     }
     Row(Modifier.fillMaxWidth().padding(horizontal=15.dp,vertical=5.dp).clip(RoundedCornerShape(13.dp)).background(panel).padding(horizontal=11.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
      Icon(Icons.Default.Search,null,tint=cyan)
      Spacer(Modifier.width(8.dp))
      BasicTextField(query,{query=it; if(it.isNotBlank())tab="SEARCH"},Modifier.weight(1f),singleLine=true,textStyle=androidx.compose.ui.text.TextStyle(color=Color.White,fontSize=13.sp),decorationBox={inner->if(query.isEmpty())Text("Search movies, series, studios…",color=Color.Gray,fontSize=12.sp);inner()})
      if(query.isNotEmpty())IconButton(onClick={query="";tab="HOME"},modifier=Modifier.size(25.dp)){Icon(Icons.Default.Close,null,tint=Color.Gray)}
     }
     Box(Modifier.weight(1f).fillMaxWidth()){
      when{
       selected.value!=null->DetailView(selected.value!!,episodes,{selected.value=null},{play(it)},{trailerPlaying.value=it})
       tab=="HOME"->HomeView(hero,heroIndex,{heroIndex=shuffleHero(heroPool.size,heroIndex)},{open(it)},{play(it)},{trailerPlaying.value=it},query)
       tab=="MOVIES"->CatalogueView("MOVIES",movies,query,{open(it)},{play(it)})
       tab=="SERIES"->CatalogueView("SERIES",shows,query,{open(it)},{play(it)})
       tab=="STUDIOS"->StudioView({open(it)},{play(it)})
       tab=="LIVE"->CatalogueView("LIVE TV",live,query,{open(it)},{play(it)})
       else->CatalogueView("SEARCH",movies+shows+live,query,{open(it)},{play(it)})
      }
     }
     BottomNavigation(tab,{tab=it;selected.value=null;if(it!="SEARCH")query=""})
    }
    if(playing.value!=null)PlayerOverlay(playing.value!!,webUrl.value,webConfig.value,{closePlayer()})
    if(trailerPlaying.value!=null)TrailerOverlay(trailerPlaying.value!!,{trailerPlaying.value=null})
   }
   }
  }
 }
 private fun displayTitle(value:String):String=value.trim().split(Regex("\\s+")).joinToString(" "){word->val upper=word.uppercase();if(upper in setOf("BBC","HBO","DC","TV","TV+","MCU","USA","UK","IPL","WWE","UFC","NASA","FBI","IMAX","4K","3D")||word.any{it.isDigit()}||upper.matches(Regex("[IVXLCDM]+")))upper else word.lowercase().replaceFirstChar{it.titlecase()}}
 private fun shuffleHero(poolSize:Int,current:Int):Int{if(poolSize<2)return current;var n=current;while(n==current)n=(0 until poolSize).random();return n}
 @Composable private fun HomeView(hero:Media?,heroIndex:Int,onShuffle:()->Unit,onOpen:(Media)->Unit,onPlay:(Media)->Unit,onTrailer:(String)->Unit,query:String){
  val trendingMovies=remember(catalogueRevision.intValue){movies.sortedByDescending{it.year.toIntOrNull()?:0}.take(35)}
  val trendingSeries=remember(catalogueRevision.intValue){shows.sortedWith(compareByDescending<Media>{it.raw.has("_releaseSignal")}.thenByDescending{it.year.toIntOrNull()?:0}).take(35)}
  LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=18.dp)){
   if(hero!=null)item(key="hero"){HeroBanner(hero,onShuffle,onOpen,onPlay,onTrailer,heroIndex, (movies.size+shows.size))}
   item(key="status"){Text(if(loading.value)"Syncing library…" else status.value,Modifier.padding(start=17.dp,top=7.dp),color=Color.Gray,fontSize=9.sp)}
   item(key="new-movies"){Shelf("New & Trending Movies",trendingMovies,onOpen)}
   item(key="series"){Shelf("Series to Discover",trendingSeries,onOpen)}
   item(key="animation-studios"){WorldShelf("Animation Studios",curated.filter{it.category=="animation-studios"},onOpen)}
   item(key="curated-worlds"){WorldShelf("Curated Worlds",curated.filter{it.category!="animation-studios"},onOpen)}
   item(key="sequels"){Shelf("Sequel Universe",sequels,onOpen)}
   item(key="live-tv"){Shelf("Live TV · Channels",live.take(45),onPlay)}
   item(key="studios"){studioCollections.forEach{(name,names)->val entries=names.mapNotNull{title->shows.firstOrNull{it.title.equals(title,true)}};if(entries.isNotEmpty())Shelf(name,entries,onOpen)}}
  }
 }
 @Composable private fun HeroBanner(m:Media,onShuffle:()->Unit,onOpen:(Media)->Unit,onPlay:(Media)->Unit,onTrailer:(String)->Unit,index:Int,total:Int){
  Box(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=7.dp).heightIn(min=250.dp,max=350.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFF15243A))){
   AsyncImage(m.image,m.title,Modifier.fillMaxSize(),contentScale=androidx.compose.ui.layout.ContentScale.Crop)
   Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color(0xCC050914),Color(0x55050914),Color(0x11050914)))))
   Row(Modifier.fillMaxSize().padding(15.dp),verticalAlignment=Alignment.CenterVertically){
    AsyncImage(m.image,m.title,Modifier.width(104.dp).height(154.dp).clip(RoundedCornerShape(12.dp)).border(1.dp,Color.White.copy(.3f),RoundedCornerShape(12.dp)),contentScale=androidx.compose.ui.layout.ContentScale.Crop)
    Column(Modifier.weight(1f).padding(start=14.dp)){
     Text(if(m.raw.has("_releaseSignal"))"NEW RELEASE SIGNAL  ·  "+m.raw.optJSONObject("_releaseSignal")?.optString("brand","") else if(m.type=="series")"SERIES SPOTLIGHT" else "FEATURED MOVIE",color=cyan,fontSize=9.sp,fontWeight=FontWeight.Bold,letterSpacing=1.1.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
     Text(displayTitle(m.title),color=Color.White,fontSize=22.sp,lineHeight=25.sp,fontWeight=FontWeight.Black,maxLines=2,overflow=TextOverflow.Ellipsis)
     Text(listOf(m.year,displayTitle(m.category),displayTitle(m.badge)).filter{it.isNotBlank()}.joinToString("  ·  "),color=Color.LightGray,fontSize=9.sp,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.padding(top=5.dp))
     Text(m.description,Modifier.padding(top=6.dp),color=Color.White.copy(.85f),fontSize=10.sp,lineHeight=14.sp,maxLines=3,overflow=TextOverflow.Ellipsis)
     Row(Modifier.padding(top=10.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){
      Button(onClick={if(m.type=="movie")onPlay(m)else onOpen(m)},contentPadding=PaddingValues(horizontal=12.dp,vertical=4.dp),colors=ButtonDefaults.buttonColors(containerColor=cyan,contentColor=bg)){Icon(Icons.Default.PlayArrow,null,Modifier.size(15.dp));Text(if(m.type=="movie")"WATCH NOW" else "EXPLORE",fontSize=9.sp)}
      if(m.type=="series"&&m.trailerId.isNotBlank())OutlinedButton(onClick={onTrailer(m.trailerId)},contentPadding=PaddingValues(horizontal=10.dp,vertical=4.dp)){Text("WATCH TRAILER",fontSize=9.sp,color=Color.White)}
      TextButton(onClick=onShuffle,contentPadding=PaddingValues(horizontal=6.dp,vertical=4.dp)){Icon(Icons.Default.Shuffle,null,tint=cyan,modifier=Modifier.size(17.dp))}
     }
    }
   }
   Text((index+1).toString().padStart(2,'0')+" / "+total,Modifier.align(Alignment.BottomEnd).padding(12.dp),color=Color.White.copy(.7f),fontSize=9.sp)
  }
 }
 @Composable private fun BottomNavigation(tab:String,onSelect:(String)->Unit){
  Row(Modifier.fillMaxWidth().background(Color(0xF20B1220)).navigationBarsPadding().border(BorderStroke(.5.dp,Color.White.copy(.08f))).padding(horizontal=3.dp,vertical=5.dp),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically){
   val entries=listOf(Triple("HOME",Icons.Default.Home,"Home"),Triple("MOVIES",Icons.Default.Movie,"Movies"),Triple("SERIES",Icons.Default.LiveTv,"Series"),Triple("STUDIOS",Icons.Default.AutoAwesomeMosaic,"Studios"),Triple("LIVE",Icons.Default.Tv,"Live TV"))
   entries.forEach{(key,icon,label)->val active=tab==key;Column(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable{onSelect(key)}.padding(vertical=5.dp),horizontalAlignment=Alignment.CenterHorizontally){Icon(icon,null,tint=if(active)cyan else Color.Gray,modifier=Modifier.size(19.dp));Text(label,color=if(active)cyan else Color.Gray,fontSize=9.sp,fontWeight=if(active)FontWeight.Bold else FontWeight.Normal,maxLines=1)}}
  }
 }
 @Composable private fun CatalogueView(title:String,entries:List<Media>,query:String,onOpen:(Media)->Unit,onPlay:(Media)->Unit){
  var sort by remember(title){mutableStateOf("Recommended")}
  var category by remember(title){mutableStateOf("All")}
  var sortOpen by remember{mutableStateOf(false)}
  val filtered=remember(entries.size,query,sort,category){val list=entries.filter{(category=="All"||it.category.equals(category,true))&&(query.isBlank()||it.title.contains(query,true)||it.category.contains(query,true)||it.badge.contains(query,true))};when(sort){"A–Z"->list.sortedBy{it.title.lowercase()};"Newest"->list.sortedByDescending{it.year.toIntOrNull()?:0};"Z–A"->list.sortedByDescending{it.title.lowercase()};else->list}}
  Column(Modifier.fillMaxSize()){
   Row(Modifier.fillMaxWidth().padding(horizontal=15.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically){Text(title+"  ·  "+filtered.size,Modifier.weight(1f),color=cyan,fontWeight=FontWeight.Bold,fontSize=11.sp);Box{Text("SORT  ▾  "+sort,Modifier.clip(RoundedCornerShape(8.dp)).background(panel).clickable{sortOpen=true}.padding(9.dp),color=Color.White,fontSize=10.sp);DropdownMenu(sortOpen,{sortOpen=false}){listOf("Recommended","A–Z","Z–A","Newest").forEach{DropdownMenuItem(text={Text(it)},onClick={sort=it;sortOpen=false})}}}}
   val categories=listOf("All")+entries.map{it.category}.filter{it.isNotBlank()}.distinct().sorted()
   Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=10.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){categories.forEach{c->FilterChip(selected=category==c,onClick={category=c},label={Text(c,fontSize=9.sp)})}}
   LazyVerticalGrid(columns=GridCells.Adaptive(104.dp),modifier=Modifier.weight(1f),contentPadding=PaddingValues(10.dp),horizontalArrangement=Arrangement.spacedBy(9.dp),verticalArrangement=Arrangement.spacedBy(13.dp)){items(filtered,key={it.id}){MediaCard(it){if(it.type=="live")onPlay(it)else onOpen(it)}}}
  }
 }
 @Composable private fun StudioView(onOpen:(Media)->Unit,onPlay:(Media)->Unit){
  LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=18.dp)){
   item{Text("Studios & Sequels",Modifier.padding(16.dp),color=cyan,fontSize=17.sp,fontWeight=FontWeight.Black)}
   studioCollections.forEach{(name,names)->val entries=names.mapNotNull{title->shows.firstOrNull{it.title.equals(title,true)}};if(entries.isNotEmpty())item{Shelf(name,entries,onOpen)}}
   item{Shelf("SEQUEL UNIVERSE",sequels,onOpen)}
   item{WorldShelf("ANIMATION STUDIOS",curated.filter{it.category=="animation-studios"},onOpen)}
   item{WorldShelf("CURATED WORLDS",curated.filter{it.category!="animation-studios"},onOpen)}
  }
 }
 @Composable private fun DetailView(m:Media,eps:List<Media>,back:()->Unit,onPlay:(Media)->Unit,onTrailer:(String)->Unit){
  val seasons=remember(m.id,eps.size){eps.map{it.raw.optInt("season",1)}.distinct().sorted()}
  var selectedSeason by remember(m.id){mutableIntStateOf(seasons.firstOrNull()?:1)}
  var seasonMenu by remember(m.id){mutableStateOf(false)}
  val seasonEpisodes=remember(m.id,eps.size,selectedSeason){eps.filter{it.raw.optInt("season",1)==selectedSeason}.sortedBy{it.raw.optInt("episode",0)}}
  LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=18.dp)){
   item{Text("‹  BACK TO DISCOVERY",Modifier.clickable{back()}.padding(15.dp),color=cyan,fontSize=11.sp,fontWeight=FontWeight.Bold)}
   item{AsyncImage(m.image,m.title,Modifier.fillMaxWidth().height(235.dp).padding(horizontal=13.dp).clip(RoundedCornerShape(18.dp)),contentScale=androidx.compose.ui.layout.ContentScale.Crop)}
   item{Text(displayTitle(m.title),Modifier.padding(start=17.dp,top=12.dp),color=Color.White,fontSize=25.sp,fontWeight=FontWeight.Black)}
   item{Text(listOf(m.year,displayTitle(m.category),displayTitle(m.badge)).filter{it.isNotBlank()}.joinToString("  ·  "),Modifier.padding(horizontal=17.dp,vertical=5.dp),color=cyan,fontSize=10.sp)}
   item{Text(m.description,Modifier.padding(horizontal=17.dp,vertical=7.dp),color=Color.LightGray,fontSize=12.sp,lineHeight=18.sp)}
   item{Row(Modifier.padding(horizontal=13.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){Button(onClick={onPlay(m)},colors=ButtonDefaults.buttonColors(containerColor=cyan,contentColor=bg)){Icon(Icons.Default.PlayArrow,null);Text(if(m.type=="live")"WATCH LIVE" else "PLAY NOW")};if(m.trailerId.isNotBlank())OutlinedButton(onClick={onTrailer(m.trailerId)}){Text("WATCH TRAILER",color=Color.White)}}}
   if(eps.isNotEmpty()){
    item{
     Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=12.dp)){
      Text("Seasons & Episodes",color=Color.White,fontSize=17.sp,fontWeight=FontWeight.Bold)
      Spacer(Modifier.height(8.dp))
      Box{
       Row(Modifier.clip(RoundedCornerShape(10.dp)).background(panel).clickable{seasonMenu=true}.padding(horizontal=13.dp,vertical=9.dp),verticalAlignment=Alignment.CenterVertically){
        Text("Season $selectedSeason",color=cyan,fontSize=13.sp,fontWeight=FontWeight.SemiBold)
        Spacer(Modifier.width(12.dp));Icon(Icons.Default.ExpandMore,null,tint=cyan)
       }
       DropdownMenu(expanded=seasonMenu,onDismissRequest={seasonMenu=false}){
        seasons.forEach{season->DropdownMenuItem(text={Text("Season $season")},onClick={selectedSeason=season;seasonMenu=false})}
       }
      }
      Text("${seasonEpisodes.size} Episodes",Modifier.padding(top=7.dp),color=Color.Gray,fontSize=11.sp)
     }
    }
    items(seasonEpisodes,key={it.id}){e->
     Row(Modifier.fillMaxWidth().clickable{onPlay(e)}.padding(horizontal=15.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
      Box(Modifier.size(112.dp,67.dp).clip(RoundedCornerShape(9.dp)).background(panel)){
       AsyncImage(e.image,e.title,Modifier.fillMaxSize(),contentScale=androidx.compose.ui.layout.ContentScale.Crop)
       Icon(Icons.Default.PlayCircle,null,Modifier.align(Alignment.Center),tint=Color.White)
      }
      Column(Modifier.weight(1f).padding(start=10.dp)){
       Text(if(e.raw.optInt("episode",0)>0)"Episode ${e.raw.optInt("episode")} · ${displayTitle(e.title)}" else displayTitle(e.title),color=Color.White,fontSize=12.sp,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
       Text(e.description,color=Color.Gray,fontSize=10.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
      }
      Icon(Icons.Default.PlayCircle,null,tint=cyan)
     }
    }
   }
  }
 }
 @Composable private fun Shelf(title:String,entries:List<Media>,onOpen:(Media)->Unit){
  if(entries.isNotEmpty()){
   Column{Text(displayTitle(title),Modifier.padding(start=16.dp,top=15.dp,bottom=9.dp),color=cyan,fontSize=12.sp,fontWeight=FontWeight.Bold,letterSpacing=.3.sp);LazyRow(contentPadding=PaddingValues(horizontal=13.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)){items(entries,key={it.id}){m->MediaCard(m){onOpen(m)}}}}
  }
 }
 @Composable private fun WorldShelf(title:String,entries:List<Media>,onOpen:(Media)->Unit){
  if(entries.isNotEmpty()){Column{Text(displayTitle(title),Modifier.padding(start=16.dp,top=15.dp,bottom=9.dp),color=cyan,fontSize=12.sp,fontWeight=FontWeight.Bold);LazyRow(contentPadding=PaddingValues(horizontal=13.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)){items(entries,key={it.id}){m->Column(Modifier.width(150.dp).clickable{onOpen(m)}){AsyncImage(m.image,m.title,Modifier.fillMaxWidth().height(90.dp).clip(RoundedCornerShape(12.dp)),contentScale=androidx.compose.ui.layout.ContentScale.Crop);Text(displayTitle(m.title),Modifier.padding(top=6.dp),color=Color.White,fontSize=11.sp,fontWeight=FontWeight.Bold);Text(m.description,color=Color.Gray,fontSize=9.sp,maxLines=1)}}}}}
 }
 @Composable private fun MediaCard(m:Media,onClick:()->Unit){
  Column(Modifier.width(112.dp).clickable{onClick()}){
   Box(Modifier.fillMaxWidth().height(158.dp).clip(RoundedCornerShape(12.dp)).background(panel).border(1.dp,Color.White.copy(.08f),RoundedCornerShape(12.dp))){
    if(m.image.isNotBlank())AsyncImage(m.image,m.title,Modifier.fillMaxSize(),contentScale=androidx.compose.ui.layout.ContentScale.Crop)
    else Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){Text(m.title.take(2),color=cyan,fontSize=23.sp)}
    if(m.badge.isNotBlank())Text(m.badge.uppercase(),Modifier.align(Alignment.BottomStart).padding(5.dp).clip(RoundedCornerShape(5.dp)).background(Color(0xDD08111F)).padding(4.dp),color=cyan,fontSize=7.sp,maxLines=1)
   }
   Text(m.title,Modifier.padding(top=6.dp),color=Color.White,fontSize=10.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
   Text(listOf(m.year,displayTitle(m.category)).filter{it.isNotBlank()}.joinToString(" · "),color=Color.Gray,fontSize=8.sp,maxLines=1)
  }
 }
 @OptIn(androidx.media3.common.util.UnstableApi::class)
 @Composable private fun PlayerOverlay(m:Media,url:String?,cfg:JSONObject?,close:()->Unit){
  val raw=cfg?:m.raw
  val videoObject=raw.optJSONObject("video")?:raw.optJSONObject("stream")?:raw.optJSONObject("playback")
  val mpd=videoObject?.let{o->listOf("mpd","dash","manifest").firstNotNullOfOrNull{k->o.optString(k,"").takeIf{it.isNotBlank()}}}
  val source=resolveSource(raw).ifBlank{url.orEmpty()}
  val lower=source.lowercase(Locale.ROOT)
  val isYoutube=lower.contains("youtube.com")||lower.contains("youtu.be")||lower.contains("youtube-nocookie.com")
  val embedHosts=listOf("turboembed.com","mega.nz","lizer123.site","waptv.wapka.xyz","tv4wab.pages.dev","tv4wav1.pages.dev","trend8.st","trend48.st","24spn-webhost8.blogspot.com","livesportz.cfd","tvwap.pages.dev","sonucdn-v3.pages.dev","live4wab.pages.dev","joplay.lrl45.workers.dev","jiogo.pages.dev","tvgotk.wapka.site","dood","vidcdn","ok.ru","livecricketsl.cc.nf")
  val isDash=mpd!=null||lower.contains(".mpd")
  val directMedia=Regex("\\.(m3u8?|mpd|mp4|m4v|webm|mov|txt)(?:$|[?#])",RegexOption.IGNORE_CASE).containsMatchIn(source)||listOf("index_","index-","chunklist","manifest","/master/").any{lower.contains(it)}
  val isEmbed=isYoutube||embedHosts.any{lower.contains(it)}||lower.contains("/embed/")||isDash||!directMedia
  val context=androidx.compose.ui.platform.LocalContext.current
  val activity=context as? MainActivity
  var playerError by remember(m.id,source){mutableStateOf("")}
  var pageError by remember(m.id,source){mutableStateOf("")}
  var webLoading by remember(m.id,source){mutableStateOf(true)}
  var fullScreen by remember(m.id){mutableStateOf(false)}
  androidx.activity.compose.BackHandler(enabled=true){
   if(activity?.customPlayerView!=null){
    val host=activity
    (host.customPlayerView?.parent as? ViewGroup)?.removeView(host.customPlayerView)
    host.customPlayerView=null;host.customPlayerCallback?.onCustomViewHidden();host.customPlayerCallback=null
    host.window.decorView.systemUiVisibility=host.previousSystemUiVisibility
   }else if(fullScreen){
    fullScreen=false
    activity?.window?.decorView?.systemUiVisibility=View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
   }else close()
  }
  Column(Modifier.fillMaxSize().background(Color.Black)){
   if(!fullScreen)Row(Modifier.fillMaxWidth().background(Color(0xFF0B1220)).padding(start=12.dp,end=6.dp,top=8.dp,bottom=8.dp),verticalAlignment=Alignment.CenterVertically){
    Column(Modifier.weight(1f)){
     Text(displayTitle(m.title),color=Color.White,fontSize=15.sp,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
     Text(if(m.type=="live")"LIVE TV  ·  "+m.category.uppercase() else "CLOUD TV PLAYER",color=cyan,fontSize=9.sp,letterSpacing=1.sp)
    }
    IconButton(onClick={
     fullScreen=!fullScreen
     activity?.window?.decorView?.systemUiVisibility=if(fullScreen)
      (View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN)
     else (View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
    }){Icon(if(fullScreen)Icons.Default.FullscreenExit else Icons.Default.Fullscreen,null,tint=Color.White)}
    IconButton(onClick=close){Icon(Icons.Default.Close,null,tint=Color.White)}
   }
   if(source.isBlank()){
    Box(Modifier.fillMaxWidth().weight(1f),contentAlignment=Alignment.Center){Text("No playable video source is listed for this title.",color=Color.White)}
   }else if(isEmbed){
    Box(Modifier.fillMaxWidth().weight(1f).background(Color.Black)){
     key(m.id,source){AndroidView(factory={ctx:Context->
      WebView(ctx).apply{
       setBackgroundColor(android.graphics.Color.BLACK)
       setLayerType(View.LAYER_TYPE_HARDWARE,null)
       settings.javaScriptEnabled=true
       settings.domStorageEnabled=true
       settings.databaseEnabled=true
       settings.mediaPlaybackRequiresUserGesture=false
       settings.javaScriptCanOpenWindowsAutomatically=false
       settings.setSupportMultipleWindows(false)
       settings.loadsImagesAutomatically=true
       settings.blockNetworkLoads=false
       settings.mediaPlaybackRequiresUserGesture=false
       settings.allowContentAccess=true
       settings.mixedContentMode=WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
       settings.cacheMode=WebSettings.LOAD_DEFAULT
       settings.userAgentString="Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
       CookieManager.getInstance().setAcceptCookie(true)
       CookieManager.getInstance().setAcceptThirdPartyCookies(this,true)
       webViewClient=object:WebViewClient(){
        private val blockedAdHosts=setOf("doubleclick.net","googlesyndication.com","googleadservices.com","adservice.google.com","popads.net","popcash.net","propellerads.com","exoclick.com","trafficjunky.net","onclicka.com"," hilltopads.net")
        private fun isAdUrl(value:String?):Boolean {
         if(value.isNullOrBlank())return false
         val host=runCatching{Uri.parse(value).host?.lowercase(Locale.ROOT).orEmpty()}.getOrDefault("")
         return host.isNotBlank()&&(blockedAdHosts.any{host==it.trim()||host.endsWith("."+it.trim())}||host.startsWith("ad.")||host.startsWith("ads.")||host.startsWith("pop."))
        }
        override fun shouldOverrideUrlLoading(view:WebView?,request:WebResourceRequest?):Boolean {
         val target=request?.url?.toString().orEmpty()
         if(isAdUrl(target))return true
         val scheme=request?.url?.scheme?.lowercase(Locale.ROOT).orEmpty()
         return scheme.isNotBlank()&&scheme !in setOf("http","https","about","blob","data","javascript")
        }
        override fun onPageStarted(view:WebView?,pageUrl:String?,favicon:android.graphics.Bitmap?){webLoading=true;pageError=""}
        override fun onPageFinished(view:WebView?,pageUrl:String?){webLoading=false}
        override fun onReceivedError(view:WebView?,request:WebResourceRequest?,error:WebResourceError?){
         if(request?.isForMainFrame==true){webLoading=false;pageError="The video provider could not load this source. It may be offline or blocking this device."}
        }
        override fun onRenderProcessGone(view:WebView?,detail:RenderProcessGoneDetail?):Boolean {
         webLoading=false;pageError="The video provider stopped unexpectedly. Close the player and try again.";return true
        }
       }
       webChromeClient=object:WebChromeClient(){
        // Third-party ad popups commonly hijack the first Play tap. Keep provider playback in this WebView.
        override fun onCreateWindow(view:WebView?,isDialog:Boolean,isUserGesture:Boolean,resultMsg:android.os.Message?):Boolean = false
        override fun onShowCustomView(view:View?,callback:CustomViewCallback?){
         if(view==null)return
         val host=activity?:return
         if(host.customPlayerView!=null){callback?.onCustomViewHidden();return}
         host.customPlayerView=view;host.customPlayerCallback=callback;host.previousSystemUiVisibility=host.window.decorView.systemUiVisibility
         (host.window.decorView as? ViewGroup)?.addView(view,ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT))
         host.window.decorView.systemUiVisibility=(View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN)
        }
        override fun onHideCustomView(){
         val host=activity?:return
         (host.customPlayerView?.parent as? ViewGroup)?.removeView(host.customPlayerView);host.customPlayerView=null;host.customPlayerCallback?.onCustomViewHidden();host.customPlayerCallback=null;host.window.decorView.systemUiVisibility=host.previousSystemUiVisibility
        }
       }
       val target=if(lower.contains("mega.nz/")&&lower.contains("/file/")){
        val parsed=Uri.parse(source);val id=parsed.pathSegments.lastOrNull().orEmpty();val key=parsed.fragment.orEmpty()
        if(id.isNotBlank()&&key.isNotBlank())"https://mega.nz/embed/"+id+"#"+key else source
       }else if(isYoutube){
        when{
         lower.contains("youtube.com/watch")->{val id=runCatching{Uri.parse(source).getQueryParameter("v")}.getOrNull().orEmpty();if(id.isNotBlank())"https://www.youtube-nocookie.com/embed/"+id+"?autoplay=1&playsinline=1&rel=0" else source}
         lower.contains("youtu.be/")->{val id=Uri.parse(source).lastPathSegment.orEmpty();"https://www.youtube-nocookie.com/embed/"+id+"?autoplay=1&playsinline=1&rel=0"}
         else->source
        }
       }else source
       if(isDash){
        val playerConfig=JSONObject(raw.toString())
        if(videoObject==null)playerConfig.put("video",JSONObject().put("mpd",source)) else if(!videoObject.has("mpd"))playerConfig.put("video",JSONObject(videoObject.toString()).put("mpd",mpd?:source))
        val encoded=android.util.Base64.encodeToString(playerConfig.toString().toByteArray(Charsets.UTF_8),android.util.Base64.NO_WRAP)
        val html=ctx.assets.open("cloudtv-player.html").bufferedReader().use{it.readText()}.replace("%%CONFIG%%",encoded)
        loadDataWithBaseURL("https://cloudtv.store/",html,"text/html","UTF-8",null)
       }else{
        // Load provider URLs as top-level pages. Wrapping them in a Cloud TV iframe
       // causes multiple hosts to reject playback through frame-ancestors policies.
       loadUrl(target)
      }
     }
     },modifier=Modifier.fillMaxSize(),update={it.keepScreenOn=true},onRelease={it.keepScreenOn=false;it.stopLoading();it.loadUrl("about:blank");it.destroy()})}
     if(webLoading)CircularProgressIndicator(Modifier.align(Alignment.Center),color=cyan)
     if(pageError.isNotBlank())Text(pageError,Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xDD111827)).padding(12.dp),color=Color.White,fontSize=12.sp)
    }
   }else{
    val exo=remember(m.id,source){
     val http=androidx.media3.datasource.DefaultHttpDataSource.Factory()
      .setUserAgent("Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36 CloudTV")
      .setAllowCrossProtocolRedirects(true)
      .setConnectTimeoutMs(15000)
      .setReadTimeoutMs(25000)
     val dataSource=androidx.media3.datasource.DefaultDataSource.Factory(context,http)
     val mediaSource=androidx.media3.exoplayer.source.DefaultMediaSourceFactory(dataSource)
     val loadControl=androidx.media3.exoplayer.DefaultLoadControl.Builder().setBufferDurationsMs(12000,45000,1200,2500).build()
     androidx.media3.exoplayer.ExoPlayer.Builder(context).setMediaSourceFactory(mediaSource).setLoadControl(loadControl).build().apply{
      val item=androidx.media3.common.MediaItem.Builder().setUri(source).apply{
       when{
        source.contains(".m3u8",true)||source.contains("index_",true)||source.contains("index-",true)||source.endsWith(".txt",true)||source.contains("manifest",true)||source.contains("master",true)->setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8)
        source.contains(".mpd",true)->setMimeType(androidx.media3.common.MimeTypes.APPLICATION_MPD)
       }
      }.build()
      setMediaItem(item);playWhenReady=true
      addListener(object:androidx.media3.common.Player.Listener{
       override fun onPlayerError(error:androidx.media3.common.PlaybackException){playerError="Playback error: "+error.errorCodeName+". This source may be offline, geo-blocked, or rejecting the connection."}
       override fun onPlaybackStateChanged(playbackState:Int){if(playbackState==androidx.media3.common.Player.STATE_READY)playerError=""}
      })
      prepare()
     }
    }
    DisposableEffect(exo){onDispose{exo.release()}}
    Box(Modifier.fillMaxWidth().weight(1f).background(Color.Black)){
     AndroidView(factory={ctx->
      androidx.media3.ui.PlayerView(ctx).apply{
       player=exo;useController=true;controllerAutoShow=true;keepScreenOn=true
       resizeMode=androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
       setShowBuffering(androidx.media3.ui.PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
      }
     },modifier=Modifier.fillMaxSize(),update={it.player=exo},onRelease={it.player=null;it.keepScreenOn=false})
     if(playerError.isNotBlank())Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xEE111827)).padding(12.dp)){
      Text(playerError,color=Color.White,fontSize=11.sp)
      Text("RETRY",Modifier.clickable{playerError="";exo.seekTo(0);exo.prepare();exo.play()}.padding(top=8.dp),color=cyan,fontWeight=FontWeight.Bold,fontSize=11.sp)
     }
    }
   }
   if(!fullScreen)Row(Modifier.fillMaxWidth().background(Color(0xFF0B1220)).padding(horizontal=12.dp,vertical=7.dp),verticalAlignment=Alignment.CenterVertically){
    Text(if(isDash)"DASH / MPD" else if(isEmbed)"EMBED PROVIDER" else if(lower.contains(".m3u8")||lower.contains("index_"))"HLS STREAM" else "VIDEO STREAM",Modifier.weight(1f),color=Color.Gray,fontSize=9.sp,letterSpacing=1.sp)
    if(m.type=="live"){
     TextButton(onClick={activity?.switchLive(-1)}){Icon(Icons.Default.SkipPrevious,null,tint=cyan);Text("PREV",color=Color.White,fontSize=9.sp)}
     TextButton(onClick={activity?.switchLive(1)}){Text("NEXT",color=Color.White,fontSize=9.sp);Icon(Icons.Default.SkipNext,null,tint=cyan)}
    }
   }
  }
 }
 @Composable private fun TrailerOverlay(id:String,close:()->Unit){
  Column(Modifier.fillMaxSize().background(Color.Black).padding(top=24.dp)){
   Row(Modifier.fillMaxWidth().padding(8.dp),verticalAlignment=Alignment.CenterVertically){Text("OFFICIAL TRAILER",Modifier.weight(1f),color=cyan,fontWeight=FontWeight.Bold);IconButton(onClick=close){Icon(Icons.Default.Close,null,tint=Color.White)}}
   AndroidView(factory={ctx->WebView(ctx).apply{setBackgroundColor(android.graphics.Color.BLACK);settings.javaScriptEnabled=true;settings.domStorageEnabled=true;settings.mediaPlaybackRequiresUserGesture=false;webChromeClient=WebChromeClient();webViewClient=WebViewClient();loadUrl("https://www.youtube-nocookie.com/embed/"+id+"?autoplay=1&controls=1&playsinline=1&rel=0")}},modifier=Modifier.fillMaxWidth().weight(1f),onRelease={it.stopLoading();it.destroy()})
  }
 }
}
