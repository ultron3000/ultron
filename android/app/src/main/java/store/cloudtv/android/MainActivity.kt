package store.cloudtv.android

import android.os.Bundle
import android.graphics.drawable.BitmapDrawable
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
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.animation.core.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import coil.request.ImageRequest
import coil.imageLoader
import kotlin.math.sin
import kotlin.math.cos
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import androidx.work.*
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.google.firebase.analytics.FirebaseAnalytics
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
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
import java.util.UUID

private val bg=Color(0xFF070B14)
private val panel=Color(0xFF121B2B)
private val cyan=Color(0xFF67E8F9)
private val purple=Color(0xFF9B8AFB)
private const val FEED="https://raw.githubusercontent.com/ultron3000/ultron/main/cloudtv-app-catalogue.json"
private const val CHANNELS2="https://raw.githubusercontent.com/ultron3000/ultron/main/channels2.json"
private const val CACHE="cloudtv-app-catalogue.json"
private const val STATS_HEARTBEAT_URL="https://cloudtv-stats.jarfri3000.workers.dev/api/heartbeat"

private fun fetchChannels2(forceRefresh:Boolean=true):JSONArray {
 val url=CHANNELS2+"?cloudtv_sync="+System.currentTimeMillis()
 val connection=URL(url).openConnection() as HttpURLConnection
 connection.connectTimeout=15000;connection.readTimeout=45000
 connection.useCaches=false
 connection.setRequestProperty("Cache-Control","no-cache, no-store, max-age=0")
 connection.setRequestProperty("Pragma","no-cache")
 return try { JSONArray(connection.inputStream.bufferedReader().use{it.readText()}) } finally { connection.disconnect() }
}
private const val CLOUD_TV_LOGO="https://static.readdy.ai/image/0ece273271e400e488b9947cb1e99e9a/a79b6f32c71c4ee2094ead0eb9c84c9b.png"
private const val UPDATE_FEED="https://raw.githubusercontent.com/ultron3000/ultron/main/android-update.json"

data class Media(val id:String,val title:String,val type:String,val image:String,val description:String,val category:String,val badge:String,val year:String,val trailerId:String,val raw:JSONObject)

private data class ExploreNode(val media:Media,var x:Float,var y:Float,var vx:Float,var vy:Float)
private fun exploreCellPolygon(index:Int,nodes:List<ExploreNode>,width:Float,height:Float):List<Offset>{
 var polygon=listOf(Offset(0f,0f),Offset(width,0f),Offset(width,height),Offset(0f,height))
 val a=nodes[index]
 for(j in nodes.indices){
  if(j==index||polygon.isEmpty())continue
  val b=nodes[j]
  val aa=2f*(b.x-a.x);val bb=2f*(b.y-a.y)
  val cc=b.x*b.x+b.y*b.y-a.x*a.x-a.y*a.y
  val clipped=mutableListOf<Offset>()
  for(k in polygon.indices){
   val p=polygon[k];val q=polygon[(k+1)%polygon.size]
   val fp=aa*p.x+bb*p.y-cc;val fq=aa*q.x+bb*q.y-cc
   val pin=fp<=0f;val qin=fq<=0f
   if(pin)clipped.add(p)
   if(pin!=qin){val t=fp/(fp-fq);clipped.add(Offset(p.x+(q.x-p.x)*t,p.y+(q.y-p.y)*t))}
  }
  polygon=clipped
 }
 return polygon
}
private class VoronoiCellShape(private val points:List<Offset>):Shape{
 override fun createOutline(size:Size,layoutDirection:LayoutDirection,density:androidx.compose.ui.unit.Density):Outline{
  val path=Path()
  if(points.isNotEmpty()){
   path.moveTo(points[0].x*size.width,points[0].y*size.height)
   for(i in 1 until points.size)path.lineTo(points[i].x*size.width,points[i].y*size.height)
   path.close()
  }
  return Outline.Generic(path)
 }
}
private fun voronoiCell(index:Int,seeds:List<Offset>):List<Offset>{
 var polygon=listOf(Offset(0f,0f),Offset(1f,0f),Offset(1f,1f),Offset(0f,1f))
 val a=seeds[index]
 for(j in seeds.indices){
  if(j==index||polygon.isEmpty())continue
  val b=seeds[j]
  val aa=2f*(b.x-a.x);val bb=2f*(b.y-a.y);val cc=b.x*b.x+b.y*b.y-a.x*a.x-a.y*a.y
  val clipped=mutableListOf<Offset>()
  for(k in polygon.indices){
   val p=polygon[k];val q=polygon[(k+1)%polygon.size]
   val fp=aa*p.x+bb*p.y-cc;val fq=aa*q.x+bb*q.y-cc
   val pin=fp<=0f;val qin=fq<=0f
   if(pin)clipped.add(p)
   if(pin!=qin){
    val t=fp/(fp-fq)
    clipped.add(Offset(p.x+(q.x-p.x)*t,p.y+(q.y-p.y)*t))
   }
  }
  polygon=clipped
 }
 return polygon
}
private fun pointInsidePolygon(x:Float,y:Float,polygon:List<Offset>):Boolean{
 if(polygon.size<3)return false
 var inside=false
 var j=polygon.lastIndex
 for(i in polygon.indices){
  val a=polygon[i];val b=polygon[j]
  if((a.y>y)!=(b.y>y)&&x<(b.x-a.x)*(y-a.y)/(b.y-a.y)+a.x)inside=!inside
  j=i
 }
 return inside
}

class CatalogueRefreshWorker(context:android.content.Context,params:WorkerParameters):CoroutineWorker(context,params){
 override suspend fun doWork():Result=withContext(Dispatchers.IO){
  try{
   val connection=URL(FEED+"?cloudtv_sync="+System.currentTimeMillis()).openConnection() as HttpURLConnection
   connection.connectTimeout=12000;connection.readTimeout=30000
   connection.useCaches=false
   connection.setRequestProperty("Cache-Control","no-cache, no-store, max-age=0")
   connection.setRequestProperty("Pragma","no-cache")
   val body=connection.inputStream.bufferedReader().use{it.readText()}
   connection.disconnect()
   val catalogue=JSONObject(body)
   catalogue.put("channels",fetchChannels2(forceRefresh=false))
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
 private val studioFranchises=mutableStateListOf<Media>()
 private val collectionDetails=mutableStateMapOf<String,List<Media>>()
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
 private val updateRequiresReinstall=mutableStateOf(false)
 private var updateDownloadId=-1L
 private var appUpdateCheckInFlight=false
 private var lastAppUpdateCheckElapsed=0L
 private var pendingUpdateUri:Uri?=null
 private val updateReceiver=object:BroadcastReceiver(){override fun onReceive(context:Context?,intent:Intent?){if(intent?.action==DownloadManager.ACTION_DOWNLOAD_COMPLETE&&intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID,-1L)==updateDownloadId)finishUpdateDownload()}}
 private val selected=mutableStateOf<Media?>(null)
 private val selectedCollection=mutableStateOf<Media?>(null)
 private val episodes=mutableStateListOf<Media>()
 private val playing=mutableStateOf<Media?>(null)
 private val webUrl=mutableStateOf<String?>(null)
 private val webConfig=mutableStateOf<JSONObject?>(null)
 private val trailerPlaying=mutableStateOf<String?>(null)
 private var catalogue=JSONObject()
 private var lastRefreshElapsed=0L
 private var statsHeartbeatJob:kotlinx.coroutines.Job?=null
 private var appLaunchStartedAt=0L
 private var customPlayerView:View?=null
 private var customPlayerCallback:WebChromeClient.CustomViewCallback?=null
 @Volatile private var pendingPictureInPictureFromVideo=false
 private var activePlayerWebView:WebView?=null
 private var previousSystemUiVisibility=0
 private var previousRequestedOrientation=android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
 private var pendingNotificationContentId:String?=null

 override fun onCreate(savedInstanceState:Bundle?){
  appLaunchStartedAt=android.os.SystemClock.elapsedRealtime()
  super.onCreate(savedInstanceState)
  queueNotificationIntent(intent)
  requestCloudTvNotificationPermission()
  window.statusBarColor=android.graphics.Color.rgb(7,11,20)
  window.navigationBarColor=android.graphics.Color.rgb(7,11,20)
  getSharedPreferences("cloudtv_sync",MODE_PRIVATE).let{prefs->lastSynced.value=prefs.getString("last_synced","Not synced yet")?: "Not synced yet";repoGeneratedAt.value=prefs.getString("catalogue_generated_at","")?: ""}
  scheduleCatalogueRefresh()
  setContent{AppScreen()}
  loadCacheThenRefresh()
  if (!BuildConfig.PLAY_STORE) {
   registerUpdateReceiver()
   checkForAppUpdate()
   lifecycleScope.launch{while(true){delay(60_000);if(lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)&&!isFinishing)checkForAppUpdate()}}
  }
 }

 private fun enterNativePictureInPicture(sourceView:View?) {
  if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || isFinishing || isDestroyed) return
  val sourceRect=android.graphics.Rect()
  val visibleSourceView=sourceView?.takeIf{it.isAttachedToWindow}
  val hasSourceRect=visibleSourceView?.getGlobalVisibleRect(sourceRect)==true&&sourceRect.width()>0&&sourceRect.height()>0
  val builder=android.app.PictureInPictureParams.Builder().setAspectRatio(android.util.Rational(16,9))
  if(hasSourceRect)builder.setSourceRectHint(sourceRect)
  if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.S)builder.setSeamlessResizeEnabled(true)
  runCatching{enterPictureInPictureMode(builder.build())}
   .onFailure{android.util.Log.w("CloudTVPlayer","Native PiP request failed",it)}
 }

 private fun requestNativePictureInPicture() {
  if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || isFinishing || isDestroyed) return
  val player = activePlayerWebView?.takeIf { it.isAttachedToWindow } ?: return
  // Fallback for providers that cannot expose an Android fullscreen video surface.
  val prepareScript = """(function(){
   document.documentElement.classList.add('cloudtv-native-pip');
   document.body.classList.add('cloudtv-native-pip');
   var style=document.getElementById('cloudtv-native-pip-app-style');
   if(!style){style=document.createElement('style');style.id='cloudtv-native-pip-app-style';document.head.appendChild(style);}
   style.textContent='html,body{width:100%!important;height:100%!important;margin:0!important;padding:0!important;overflow:hidden!important;background:#000!important}#playbackModal{position:fixed!important;inset:0!important;width:100vw!important;height:100vh!important;padding:0!important;margin:0!important;display:flex!important;align-items:stretch!important;justify-content:stretch!important;background:#000!important}#playbackModal .modal-card{position:fixed!important;inset:0!important;width:100vw!important;height:100vh!important;max-width:none!important;max-height:none!important;margin:0!important;padding:0!important;border:0!important;border-radius:0!important;overflow:hidden!important;background:#000!important}.player-topbar,.player-meta,#cloudtv-playback-ad,#topCloseBtn{display:none!important;visibility:hidden!important}#playerWrapper{position:fixed!important;inset:0!important;width:100vw!important;height:100vh!important;min-height:0!important;max-width:none!important;max-height:none!important;margin:0!important;padding:0!important;aspect-ratio:auto!important;overflow:hidden!important;background:#000!important}#playerWrapper video,#playerWrapper iframe,#playerWrapper .shaka-video-container{position:absolute!important;inset:0!important;width:100%!important;height:100%!important;max-width:none!important;max-height:none!important;object-fit:contain!important;background:#000!important}';
   return true;
  })()"""
  player.post {
   player.evaluateJavascript(prepareScript) {
    if (isFinishing || isDestroyed || !player.isAttachedToWindow) return@evaluateJavascript
    enterNativePictureInPicture(player)
   }
  }
 }

 override fun onPictureInPictureModeChanged(isInPictureInPictureMode:Boolean,newConfig:android.content.res.Configuration) {
  super.onPictureInPictureModeChanged(isInPictureInPictureMode,newConfig)
  if(!isInPictureInPictureMode){
   activePlayerWebView?.post {
    activePlayerWebView?.evaluateJavascript(
     "document.documentElement.classList.remove('cloudtv-native-pip');document.body.classList.remove('cloudtv-native-pip');document.getElementById('cloudtv-native-pip-app-style')?.remove();",
     null
    )
   }
  }
 }

 override fun onNewIntent(intent:Intent){
  super.onNewIntent(intent)
  setIntent(intent)
  queueNotificationIntent(intent)
  openPendingNotificationContent()
 }

 private fun queueNotificationIntent(source:Intent?){
  val contentId=source?.getStringExtra(CloudTvNotificationClickReceiver.EXTRA_CONTENT_ID)?.trim().orEmpty()
  if(contentId.isNotBlank())pendingNotificationContentId=contentId
  val campaignId=source?.getStringExtra(CloudTvNotificationClickReceiver.EXTRA_CAMPAIGN_ID)?.trim().orEmpty()
  if(campaignId.isNotBlank()){
   runCatching{
    com.google.firebase.analytics.FirebaseAnalytics.getInstance(this).logEvent("cloudtv_notification_open",android.os.Bundle().apply{
     putString("campaign_id",campaignId)
     putString("content_id",contentId)
    })
   }
  }
 }

 private fun openPendingNotificationContent(){
  val contentId=pendingNotificationContentId?.takeIf{it.isNotBlank()}?:return
  if(movies.isEmpty()&&shows.isEmpty()&&curated.isEmpty()&&sequels.isEmpty()&&studioFranchises.isEmpty())return
  fun normalise(value:String):String=value.trim().lowercase(Locale.ROOT)
   .substringBefore("?").substringBefore("#").substringAfterLast("/")
   .removeSuffix(".html").removeSuffix(".htm")
   .filter{it.isLetterOrDigit()}
  val key=normalise(contentId)
  val all=(movies+shows+curated+sequels+studioFranchises+collectionDetails.values.flatten()).distinctBy{it.id}
  val match=all.firstOrNull{item->
   val candidates=listOf(
    item.id,item.title,
    item.raw.optString("url"),item.raw.optString("href"),
    item.raw.optString("slug"),item.raw.optString("page"),
    item.raw.optString("filename"),item.raw.optString("path")
   )
   candidates.any{candidate->candidate.isNotBlank()&&normalise(candidate)==key}
  }
  if(match!=null){
   pendingNotificationContentId=null
   open(match)
  }
 }

 private fun requestCloudTvNotificationPermission(){
  // Do not ask for notification permission until the dedicated Firebase project is configured.
  if(Build.VERSION.SDK_INT>=33 && com.google.firebase.FirebaseApp.getApps(this).isNotEmpty()){
   val prefs=getSharedPreferences("cloudtv_notifications",MODE_PRIVATE)
   if(!prefs.getBoolean("permission_prompted",false)){
    prefs.edit().putBoolean("permission_prompted",true).apply()
    if(checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
     requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),7101)
    }
   }
  }
 }
 private fun scheduleCatalogueRefresh(){
  val constraints=androidx.work.Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
  val request=PeriodicWorkRequestBuilder<CatalogueRefreshWorker>(6,TimeUnit.HOURS)
   .setConstraints(constraints)
   .setBackoffCriteria(BackoffPolicy.EXPONENTIAL,30,TimeUnit.MINUTES)
   .build()
  WorkManager.getInstance(this).enqueueUniquePeriodicWork("cloudtv-catalogue-refresh",ExistingPeriodicWorkPolicy.UPDATE,request)
 }
 private fun statsInstallId():String{
  val prefs=getSharedPreferences("cloudtv_stats",MODE_PRIVATE)
  return prefs.getString("install_id",null)?:UUID.randomUUID().toString().replace("-","").also{prefs.edit().putString("install_id",it).apply()}
 }
 private fun statsAppVersion():Pair<String,Long>{
  val info=packageManager.getPackageInfo(packageName,0)
  return (info.versionName?: "unknown") to if(Build.VERSION.SDK_INT>=28)info.longVersionCode else info.versionCode.toLong()
 }
 private fun postStatsPayload(endpoint:String,payload:JSONObject,signal:String){
  val connection=URL(endpoint).openConnection() as HttpURLConnection
  try{
   connection.requestMethod="POST";connection.doOutput=true
   connection.connectTimeout=8000;connection.readTimeout=8000
   connection.setRequestProperty("Content-Type","application/json")
   connection.setRequestProperty("Accept","application/json")
   connection.outputStream.use{it.write(payload.toString().toByteArray(Charsets.UTF_8))}
   val code=connection.responseCode
   if(code !in 200..299){
    val detail=runCatching{connection.errorStream?.bufferedReader()?.use{it.readText()}}.getOrNull().orEmpty()
    throw IllegalStateException("$signal HTTP $code "+detail.take(180))
   }
  }finally{connection.disconnect()}
 }
 private fun sendStatsEvent(eventType:String,durationMs:Long?=null){
  lifecycleScope.launch(Dispatchers.IO){
   runCatching{
    val (version,code)=statsAppVersion()
    val payload=JSONObject().put("installId",statsInstallId()).put("eventType",eventType)
     .put("appVersion",version).put("appVersionCode",code)
     .put("distribution",if(BuildConfig.PLAY_STORE) "play" else "apk")
    if(durationMs!=null)payload.put("durationMs",durationMs.coerceIn(0L,600000L))
    postStatsPayload("https://cloudtv-stats.jarfri3000.workers.dev/api/event",payload,eventType)
   }.onFailure{error->if(error !is kotlinx.coroutines.CancellationException)android.util.Log.w("CloudTVStats","Event delivery failed: $eventType",error)}
  }
 }
 private fun startStatsHeartbeat(){
  if(statsHeartbeatJob?.isActive==true)return
  val installId=statsInstallId()
  statsHeartbeatJob=lifecycleScope.launch{
   var retryDelay=15_000L
   while(true){
    try{
     withContext(Dispatchers.IO){
      val (version,code)=statsAppVersion()
      val payload=JSONObject().put("installId",installId).put("appVersion",version)
       .put("appVersionCode",code).put("androidSdk",Build.VERSION.SDK_INT)
       .put("distribution",if(BuildConfig.PLAY_STORE) "play" else "apk")
      postStatsPayload(STATS_HEARTBEAT_URL,payload,"heartbeat")
     }
     retryDelay=60_000L
     delay(60_000L)
    }catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
     catch(error:Exception){
      android.util.Log.w("CloudTVStats","Heartbeat delivery failed; retrying",error)
      delay(retryDelay)
      retryDelay=(retryDelay*2).coerceAtMost(120_000L)
     }
   }
  }
 }
 private fun stopStatsHeartbeat(){statsHeartbeatJob?.cancel();statsHeartbeatJob=null}
 override fun onResume(){super.onResume();val launchDuration=appLaunchStartedAt.takeIf{it>0L}?.let{android.os.SystemClock.elapsedRealtime()-it};appLaunchStartedAt=0L;sendStatsEvent("app_foreground",launchDuration);startStatsHeartbeat();val now=android.os.SystemClock.elapsedRealtime();if(now-lastRefreshElapsed>900000L&&!isPlaybackActive()&&!syncing.value)refreshCatalogue(false);if(!BuildConfig.PLAY_STORE){checkForAppUpdate();if(pendingUpdateUri!=null&&(Build.VERSION.SDK_INT<26||packageManager.canRequestPackageInstalls()))installPendingUpdate()}}
 override fun onPause(){stopStatsHeartbeat();super.onPause()}
 private fun isPlaybackActive():Boolean=playing.value!=null||trailerPlaying.value!=null
 private fun loadCacheThenRefresh(){
  lifecycleScope.launch{
   withContext(Dispatchers.IO){runCatching{File(filesDir,CACHE).takeIf{it.exists()}?.readText()?.let{JSONObject(it)}}}.getOrNull()?.let{applyCatalogue(it)}
   refreshCatalogue(false)
  }
 }
 private fun refreshCatalogue(showLoading:Boolean=true){
  val refreshStartedAt=android.os.SystemClock.elapsedRealtime()
  // Keep catalogue refreshes away from active playback and avoid duplicate requests.
  if(syncing.value||isPlaybackActive())return
  lastRefreshElapsed=android.os.SystemClock.elapsedRealtime()
  if(showLoading){loading.value=true;status.value="Syncing the latest Cloud TV repository data…"}
  syncing.value=true
  lifecycleScope.launch{
   val result=runCatching{withContext(Dispatchers.IO){
    val feedUrl=FEED+"?cloudtv_sync="+System.currentTimeMillis()
    val connection=URL(feedUrl).openConnection() as HttpURLConnection
    connection.connectTimeout=12000;connection.readTimeout=30000
    connection.useCaches=false
    connection.setRequestProperty("Cache-Control","no-cache, no-store, max-age=0")
    connection.setRequestProperty("Pragma","no-cache")
    val body=connection.inputStream.bufferedReader().use{it.readText()}
    connection.disconnect()
    JSONObject(body).also{catalogue->catalogue.put("channels",fetchChannels2(forceRefresh=showLoading));File(filesDir,CACHE).writeText(catalogue.toString())}
   }}
   result.onSuccess{j->sendStatsEvent("catalogue_refresh",android.os.SystemClock.elapsedRealtime()-refreshStartedAt);lastSynced.value=SimpleDateFormat("dd MMM yyyy, hh:mm a",Locale.getDefault()).format(Date());repoGeneratedAt.value=j.optString("generatedAt");getSharedPreferences("cloudtv_sync",MODE_PRIVATE).edit().putString("last_synced",lastSynced.value).putString("catalogue_generated_at",repoGeneratedAt.value).apply();applyCatalogue(j)}
    .onFailure{e->
     sendStatsEvent("catalogue_error",android.os.SystemClock.elapsedRealtime()-refreshStartedAt)
     runCatching{
      FirebaseCrashlytics.getInstance().apply{
       setCustomKey("diagnostic_operation","catalogue_refresh")
       setCustomKey("catalogue_movies",movies.size)
       setCustomKey("catalogue_series",shows.size)
       setCustomKey("catalogue_channels",live.size)
       recordException(e)
      }
     }
     status.value=if(movies.isEmpty())"Offline — showing saved library" else "Sync failed — showing saved library"
     loading.value=false
    }
   syncing.value=false
  }
 }
 private suspend fun applyCatalogue(j:JSONObject){
  data class ParsedCatalogue(
   val movies:List<Media>,val shows:List<Media>,val live:List<Media>,val curated:List<Media>,
   val sequels:List<Media>,val franchises:List<Media>,val details:Map<String,List<Media>>,
   val studioCollections:List<Pair<String,List<String>>>
  )
  val parsed=withContext(Dispatchers.Default){
   fun parseList(name:String,type:String):List<Media>{
    val arr=j.optJSONArray(name)?:JSONArray()
    return buildList{for(i in 0 until arr.length())arr.optJSONObject(i)?.let{add(toMedia(it,type,i))}}
   }
   val parsedMovies=parseList("movies","movie")
   val parsedShows=parseList("series","series")
   val parsedLive=parseList("channels","live")
   val parsedCurated=parseList("curatedWorlds","world")
   val parsedSequels=parseList("sequels","sequel")
   val parsedFranchises=parseList("studioFranchises","franchise")
   val parsedDetails=linkedMapOf<String,List<Media>>()
   val detailRoot=j.optJSONObject("collectionDetails")
   if(detailRoot!=null){
    val keys=detailRoot.keys()
    while(keys.hasNext()){
     val key=keys.next()
     val detail=detailRoot.optJSONObject(key)?:continue
     val arr=detail.optJSONArray("items")?:JSONArray()
     val entries=buildList{
      for(i in 0 until arr.length()){
       val item=arr.optJSONObject(i)?:continue
       val itemType=item.optString("_appType","movie")
       add(toMedia(item,itemType,i).copy(id=key+"-"+i+"-"+item.optString("title").hashCode()))
      }
     }
     parsedDetails[key]=entries
    }
   }
   // Preserve the existing Veer Savarkar collection mapping.
   val savarkarItems=mutableListOf<Media>()
   parsedMovies.firstOrNull{it.title.contains("Swatantrya Veer Savarkar",true)}?.let{film->
    savarkarItems.add(film.copy(id="savarkar-film",description="2024 biographical film about Vinayak Damodar Savarkar, covering his life and role in the freedom movement."))
   }
   val savarkarVideos=listOf(
    Triple("सावरकरांवरील व्याख्यान – पु. ल. देशपांडे","3OhwGqpBSUw","A Savarkar-related video presentation listed under P. L. Deshpande on the Savarkar page."),
    Triple("सावरकरांवरील व्याख्यान – शरद पोंक्षे (1)","sEnDbIkJyQY","A Savarkar-related video presentation listed under Sharad Ponkshe."),
    Triple("सावरकरांवरील व्याख्यान – शरद पोंक्षे (2)","39yFJLJgmIY","A Savarkar-related video presentation listed under Sharad Ponkshe."),
    Triple("सावरकरांवरील व्याख्यान – शरद पोंक्षे (3)","F82c7IECTIc","A Savarkar-related video presentation listed under Sharad Ponkshe."),
    Triple("सावरकरांवरील व्याख्यान – चारुदत्त आफळे (1)","GguEIpps3fc","A Savarkar-related video presentation listed under Charudatta Afale."),
    Triple("सावरकरांवरील व्याख्यान – चारुदत्त आफळे (2)","6VOxG7itlT8","A Savarkar-related video presentation listed under Charudatta Afale.")
   )
   savarkarVideos.forEachIndexed{index,video->
    val raw=JSONObject().put("title",video.first).put("video","https://www.youtube.com/embed/"+video.second)
     .put("image","https://i.ytimg.com/vi/"+video.second+"/hqdefault.jpg").put("description",video.third)
     .put("category","Marathi").put("_appType","movie")
    savarkarItems.add(toMedia(raw,"movie",index).copy(id="savarkar-video-"+index))
   }
   if(savarkarItems.isNotEmpty())parsedDetails["savarkar"]=savarkarItems
   val parsedStudioCollections=buildList{
    val collections=j.optJSONArray("collections")?:JSONArray()
    for(i in 0 until collections.length()){
     val item=collections.optJSONObject(i)?:continue
     val names=item.optJSONArray("items")?:JSONArray()
     add(item.optString("title") to (0 until names.length()).map{names.optString(it)})
    }
   }
   ParsedCatalogue(parsedMovies,parsedShows,parsedLive,parsedCurated,parsedSequels,parsedFranchises,parsedDetails,parsedStudioCollections)
  }
  catalogue=j
  Snapshot.withMutableSnapshot {
   movies.clear();movies.addAll(parsed.movies)
   shows.clear();shows.addAll(parsed.shows)
   live.clear();live.addAll(parsed.live)
   curated.clear();curated.addAll(parsed.curated)
   sequels.clear();sequels.addAll(parsed.sequels)
   studioFranchises.clear();studioFranchises.addAll(parsed.franchises)
   collectionDetails.clear();collectionDetails.putAll(parsed.details)
   studioCollections.clear();studioCollections.addAll(parsed.studioCollections)
   catalogueRevision.intValue++
   status.value=movies.size.toString()+" movies & animation  ·  "+shows.size+" series  ·  "+live.size+" live channels"
   loading.value=false
  }
  openPendingNotificationContent()
 }
 private fun toMedia(o:JSONObject,type:String,i:Int):Media{
  val title=o.optString("title",o.optString("name","Untitled"))
  return Media(o.optString("id",type+"-"+i+"-"+title.hashCode()),title,type,
   o.optString("image",o.optString("img",o.optString("poster",o.optString("logo","")))),
   o.optString("description",o.optString("overview",o.optString("subtitle",o.optString("desc","")))),
   o.optString("category").ifBlank { o.optString("genre").ifBlank { o.optString("language").ifBlank { "" } } },
   o.optString("badge",o.optString("network","")),
   o.optString("year",o.optString("releaseYear","")),
   o.optString("trailerId",""),o)
 }
 private fun open(m:Media){
  if(m.type=="world"||m.type=="sequel"||m.type=="franchise"){selectedCollection.value=m;selected.value=null;episodes.clear();return}
  selected.value=m;episodes.clear()
  if(m.type=="series"){
   val url=m.raw.optString("url",m.raw.optString("href"))
   val slug=url.substringBefore("?").substringAfterLast("/").substringBeforeLast(".html").substringBeforeLast(".htm")
   val detail=catalogue.optJSONObject("seriesDetails")?.optJSONObject(slug)
   val arr=detail?.optJSONArray("items")
   if(arr!=null)for(i in 0 until arr.length())arr.optJSONObject(i)?.let{item->
    // All series use the same source resolver as movies; accept common provider/embed URL fields.
    episodes.add(toMedia(item,"episode",i))
   }
  }
 }
 private fun resolveSource(raw:JSONObject):String{
  // Prefer explicitly playable fields over generic URLs, which may be artwork or metadata.
  // This resolver is shared by movies, series episodes, collections and future catalogue additions.
  val preferredKeys=listOf("video","provider","videoUrl","video_url","playUrl","play_url","playbackUrl","playback_url","streamUrl","stream_url","mpd","dash","manifest","high","medium","low","m3u8","hls","url","src","file","stream","playback","embedUrl","embed_url","embed","iframeUrl","iframe_url","iframe","link","contentUrl","content_url")
  val containerKeys=listOf("video","provider","videoUrl","video_url","playUrl","play_url","playbackUrl","playback_url","streamUrl","stream_url","sourceUrl","source_url","contentUrl","content_url","stream","playback","source","src","url","href","link","embedUrl","embed_url","embed","iframeUrl","iframe_url","iframe","file","fileUrl","file_url","mpd","dash","manifest","m3u8","hls")
  fun valid(value:String):String=value.trim().takeIf{it.startsWith("http://",true)||it.startsWith("https://",true)}.orEmpty()
  fun find(value:Any?,depth:Int=0):String{
   if(depth>6)return ""
   return when(value){
    is String->valid(value)
    is JSONObject->{
     for(key in preferredKeys){val found=find(value.opt(key),depth+1);if(found.isNotBlank())return found}
     for(key in value.keys().asSequence().toList()){val found=find(value.opt(key),depth+1);if(found.isNotBlank())return found}
     ""
    }
    is JSONArray->{for(i in 0 until value.length()){val found=find(value.opt(i),depth+1);if(found.isNotBlank())return found};""}
    else->""
   }
  }
  for(key in containerKeys){val found=find(raw.opt(key));if(found.isNotBlank()&&found!="00")return found}
  return ""
 }
 private fun play(m:Media){
  if(m.type=="series"){
   val first=episodes.sortedWith(compareBy<Media>{it.raw.optInt("season",1)}.thenBy{it.raw.optInt("episode",0)}).firstOrNull{val candidate=resolveSource(it.raw);candidate.isNotBlank()&&candidate!="00"}
   if(first!=null){play(first);return}
   status.value="No episodes are listed for "+displayTitle(m.title);return
  }
  val src=resolveSource(m.raw)
  if(src.isBlank()||src=="00"){sendStatsEvent("playback_error");status.value="No released playable source is listed for "+m.title;return}
  webUrl.value=src
  webConfig.value=m.raw
  sendStatsEvent("playback_start")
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
 override fun onDestroy(){stopStatsHeartbeat();if(!BuildConfig.PLAY_STORE)runCatching{unregisterReceiver(updateReceiver)};super.onDestroy()}
 @Suppress("DEPRECATION")
 private fun checkForAppUpdate(force:Boolean=false){
  val now=android.os.SystemClock.elapsedRealtime()
  if(appUpdateCheckInFlight||(!force&&now-lastAppUpdateCheckElapsed<60_000L))return
  lastAppUpdateCheckElapsed=now
  appUpdateCheckInFlight=true
  appUpdateStatus.value="Checking for a newer Cloud TV app build…"
  lifecycleScope.launch{
   val result=runCatching{withContext(Dispatchers.IO){
    val connection=URL(UPDATE_FEED+"?refresh="+System.currentTimeMillis()).openConnection() as HttpURLConnection
    connection.connectTimeout=10000;connection.readTimeout=15000;connection.setRequestProperty("Cache-Control","no-cache, no-store, max-age=0")
    connection.setRequestProperty("Pragma","no-cache")
    val body=connection.inputStream.bufferedReader().use{it.readText()};connection.disconnect();JSONObject(body)
   }}
   result.onSuccess{j->
    val latest=j.optLong("versionCode",0L)
    val current=if(Build.VERSION.SDK_INT>=28)packageManager.getPackageInfo(packageName,0).longVersionCode else packageManager.getPackageInfo(packageName,0).versionCode.toLong()
    val url=j.optString("apkUrl","")
    if(latest<=0L||url.isBlank()){appUpdateAvailable.value=false;appUpdateStatus.value="No app update has been published yet. Check again shortly."}
    else if(latest>current&&url.startsWith("https://")){
     appUpdateAvailable.value=true
     appUpdateVersion.value=j.optString("versionName","New version")
     appUpdateUrl.value=url
     updateRequiresReinstall.value=j.optString("installMode","reinstall")!="in_place"
     appUpdateStatus.value=if(updateRequiresReinstall.value)"Cloud TV "+appUpdateVersion.value+" is ready. This build requires reinstall because the current app does not share a persistent signing key. In-place updates need the stable signing key configured." else "Cloud TV "+appUpdateVersion.value+" is ready to install."
    }
    else{appUpdateAvailable.value=false;appUpdateStatus.value="You’re using the latest installed app ("+packageManager.getPackageInfo(packageName,0).versionName+")."}
   }.onFailure{appUpdateStatus.value="Could not check app updates. Try again when online."}
   appUpdateCheckInFlight=false
  }
 }
 private fun shareCloudTvApp(){
  val message="Discover movies, series and live TV on Cloud TV. Explore the universe and watch what you love.\n\nGet Cloud TV: https://cloudtv.store/app.html"
  val send=Intent(Intent.ACTION_SEND).apply{
   type="text/plain"
   putExtra(Intent.EXTRA_SUBJECT,"Discover Cloud TV")
   putExtra(Intent.EXTRA_TEXT,message)
  }
  startActivity(Intent.createChooser(send,"Share Cloud TV"))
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
     if(pendingUpdateUri!=null){
      if(updateRequiresReinstall.value){
       pendingUpdateUri=null
       appUpdateStatus.value="Update downloaded to Downloads/CloudTV-update.apk. Uninstall the current Cloud TV app, then open that APK to install this version. Future in-place updates need the stable signing key."
      }else installPendingUpdate()
     }else appUpdateStatus.value="Downloaded update could not be opened."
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
  var showExitDialog by remember{mutableStateOf(false)}
  val drawerState= rememberDrawerState(DrawerValue.Closed)
  val drawerScope= rememberCoroutineScope()

  BackHandler(enabled=true){
   when{
    trailerPlaying.value!=null->trailerPlaying.value=null
    playing.value!=null->closePlayer()
    drawerState.isOpen->drawerScope.launch{drawerState.close()}
    selected.value!=null->selected.value=null
    selectedCollection.value!=null->selectedCollection.value=null
    tab!="HOME"||query.isNotBlank()->{tab="HOME";query=""}
    else->showExitDialog=true
   }
  }
  val heroPool=remember(catalogueRevision.intValue,movies.size,shows.size){
   val trending=(movies+shows).filter{it.image.isNotBlank()&&it.raw.has("_releaseSignal")}.shuffled()
   val series=shows.filter{it.image.isNotBlank()&&it.trailerId.isNotBlank()}.shuffled()
   val films=movies.filter{it.image.isNotBlank()&&!it.raw.has("_releaseSignal")}.shuffled()
   val seriesFallback=shows.filter{it.image.isNotBlank()&&it.trailerId.isBlank()}.shuffled()
   buildList { addAll(trending); for(i in 0 until maxOf(series.size,films.size,seriesFallback.size)){if(i<series.size)add(series[i]);if(i<films.size)add(films[i]);if(i<seriesFallback.size)add(seriesFallback[i])} }.distinctBy{it.id}
  }
  val hero=heroPool.getOrNull(if(heroPool.isEmpty())0 else heroIndex%heroPool.size)
  val installedAppVersion=remember{runCatching{packageManager.getPackageInfo(packageName,0).versionName?: "Unknown"}.getOrDefault("Unknown")}
  val explorePool=remember(catalogueRevision.intValue){(movies+shows+live+curated+sequels+studioFranchises+collectionDetails.values.flatten()).filter{it.image.isNotBlank()}.distinctBy{it.id}}
  LaunchedEffect(heroPool.size,tab){
   while(tab=="HOME"&&heroPool.size>1){delay(20000);heroIndex=(heroIndex+1)%heroPool.size}
  }
  MaterialTheme(colorScheme=darkColorScheme(primary=cyan,background=bg,surface=panel)){
   ModalNavigationDrawer(drawerState=drawerState,drawerContent={
    ModalDrawerSheet(modifier=Modifier.requiredWidth(280.dp).fillMaxHeight(),drawerContainerColor=Color(0xFF0D1727),drawerContentColor=Color.White){
     Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=12.dp,vertical=9.dp)){
      Box(Modifier.fillMaxWidth().height(520.dp)){
       ExploreVoronoiView(
        pool=explorePool,
        revision=catalogueRevision.intValue,
        active=drawerState.isOpen,
        drawerMode=true,
        onSelect={item->if(item.type=="live")play(item)else open(item);drawerScope.launch{drawerState.close()}}
       )
      }
      Spacer(Modifier.height(10.dp))
      Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
       DrawerAction("EXPLORE","Browse everything",Icons.Default.Explore,Modifier.weight(1f)){tab="EXPLORE";selected.value=null;selectedCollection.value=null;query="";drawerScope.launch{drawerState.close()}}
       DrawerAction("WEBSITE","Open cloudtv.store",Icons.Default.Language,Modifier.weight(1f)){startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://cloudtv.store")))}
      }
      Spacer(Modifier.height(8.dp))
      Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
       DrawerAction(if(syncing.value)"SYNCING…" else "SYNC NOW","Refresh library",Icons.Default.Sync,Modifier.weight(1f),enabled=!syncing.value){refreshCatalogue(true)}
       DrawerAction("SHARE APP","Invite friends",Icons.Default.Share,Modifier.weight(1f)){shareCloudTvApp();drawerScope.launch{drawerState.close()}}
      }
      if (!BuildConfig.PLAY_STORE) {
      val updateSummary=when{
       appUpdateAvailable.value->if(updateRequiresReinstall.value)"v${appUpdateVersion.value} ready · reinstall" else "v${appUpdateVersion.value} ready"
       appUpdateStatus.value.startsWith("Checking")->"Checking for updates…"
       appUpdateStatus.value.startsWith("Could not check")->"Check failed · retry"
       appUpdateStatus.value.startsWith("Downloading")->"Downloading update…"
       appUpdateStatus.value.startsWith("Update downloaded")->"Downloaded · open Downloads"
       appUpdateStatus.value.startsWith("Allow Cloud TV")->"Allow installs in Android settings"
       appUpdateStatus.value.startsWith("Android is ready")->"Confirm Android install prompt"
       appUpdateStatus.value.startsWith("You’re using")->"App is up to date"
       appUpdateStatus.value.startsWith("No app update")->"No update published yet"
       else->"Tap to check update status"
      }
      Spacer(Modifier.height(6.dp))
      Column(
       Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp))
        .background(Brush.linearGradient(listOf(Color(0xFF173B58),Color(0xFF101D32),Color(0xFF14263C))))
        .border(1.dp,Brush.linearGradient(listOf(cyan.copy(.7f),Color(0xFF5274A5).copy(.35f))),RoundedCornerShape(11.dp))
        .padding(horizontal=8.dp,vertical=5.dp),
       verticalArrangement=Arrangement.spacedBy(3.dp)
      ){
       Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
        Icon(Icons.Default.SystemUpdate,null,tint=cyan,modifier=Modifier.size(16.dp))
        Text("APP UPDATES",Modifier.weight(1f),color=Color.White,fontSize=10.sp,fontWeight=FontWeight.ExtraBold,letterSpacing=.55.sp)
        Text(if(appUpdateAvailable.value)"READY" else "ACTIVE",color=if(appUpdateAvailable.value)Color(0xFF8EF0C1) else Color(0xFFB6DDF0),fontSize=7.sp,fontWeight=FontWeight.ExtraBold)
       }
       Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)){
        Text("v$installedAppVersion",color=Color.White,fontSize=9.sp,fontWeight=FontWeight.Bold)
        Text("·",color=cyan,fontSize=9.sp)
        Text(updateSummary,color=Color(0xFFD1DFEA),fontSize=8.sp,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f))
       }
       if(appUpdateAvailable.value){
        Button(onClick={downloadAppUpdate()},modifier=Modifier.fillMaxWidth().height(27.dp),contentPadding=PaddingValues(horizontal=7.dp,vertical=0.dp),shape=RoundedCornerShape(8.dp),colors=ButtonDefaults.buttonColors(containerColor=cyan,contentColor=Color(0xFF071321))){
         Icon(Icons.Default.Download,null,Modifier.size(13.dp));Spacer(Modifier.width(4.dp));Text("DOWNLOAD UPDATE",fontSize=8.sp,fontWeight=FontWeight.ExtraBold,letterSpacing=.3.sp)
        }
       }else{
        OutlinedButton(onClick={checkForAppUpdate(true)},modifier=Modifier.fillMaxWidth().height(27.dp),contentPadding=PaddingValues(horizontal=7.dp,vertical=0.dp),shape=RoundedCornerShape(8.dp),border=BorderStroke(1.dp,cyan.copy(.55f)),colors=ButtonDefaults.outlinedButtonColors(contentColor=Color.White)){
         Icon(Icons.Default.Refresh,null,tint=cyan,modifier=Modifier.size(13.dp));Spacer(Modifier.width(4.dp));Text("CHECK UPDATES",fontSize=8.sp,fontWeight=FontWeight.Bold,letterSpacing=.3.sp)
        }
       }
      }
      }
     }
    }
   }){

   Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF172943),bg,Color(0xFF080D17))))){
    Column(Modifier.fillMaxSize().statusBarsPadding()){
     Row(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically){
      IconButton(onClick={drawerScope.launch{drawerState.open()}}){Icon(Icons.Default.Menu,"Open menu",tint=cyan)}
      AsyncImage(CLOUD_TV_LOGO,"Cloud TV logo",Modifier.size(42.dp).clip(androidx.compose.foundation.shape.CircleShape),contentScale=androidx.compose.ui.layout.ContentScale.Crop)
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
       selectedCollection.value!=null->CollectionView(selectedCollection.value!!,collectionDetails[collectionKey(selectedCollection.value!!)]?:emptyList(),{selectedCollection.value=null},{open(it)})
       tab=="HOME"->HomeView(hero,heroIndex,{heroIndex=shuffleHero(heroPool.size,heroIndex)},{open(it)},{play(it)},{trailerPlaying.value=it},curated,sequels,studioFranchises,query)
       tab=="MOVIES"->CatalogueView("MOVIES",movies,query,{open(it)},{play(it)})
       tab=="SERIES"->CatalogueView("SERIES",shows,query,{open(it)},{play(it)})
       tab=="STUDIOS"->StudioView(studioFranchises,{open(it)},{play(it)})
       tab=="LIVE"->CatalogueView("LIVE TV",live,query,{open(it)},{play(it)})
       tab=="EXPLORE"->ExploreVoronoiView(pool=explorePool,revision=catalogueRevision.intValue,active=!drawerState.isOpen){item->if(item.type=="live")play(item)else open(item)}
       else->CatalogueView("SEARCH",movies+shows+live+curated+sequels+studioFranchises,query,{open(it)},{play(it)})
      }
     }
     BottomNavigation(tab,{tab=it;selected.value=null;selectedCollection.value=null;if(it!="SEARCH")query=""})
    }
    if(playing.value!=null)PlayerOverlay(playing.value!!,webUrl.value,webConfig.value,{closePlayer()})
    if(trailerPlaying.value!=null)TrailerOverlay(trailerPlaying.value!!,{trailerPlaying.value=null})
   }
   }
   if(showExitDialog){
    AlertDialog(
     onDismissRequest={showExitDialog=false},
     containerColor=Color(0xFF111C2D),
     titleContentColor=Color.White,
     textContentColor=Color(0xFFB8C5D8),
     shape=RoundedCornerShape(24.dp),
     icon={Box(Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)).background(cyan.copy(alpha=.12f)),contentAlignment=Alignment.Center){Icon(Icons.Default.ExitToApp,null,tint=cyan,modifier=Modifier.size(25.dp))}},
     title={Text("Exit Cloud TV?",fontWeight=FontWeight.Bold,fontSize=20.sp)},
     text={Text("Are you sure you want to close the app? Your place in Cloud TV will be here when you return.",fontSize=13.sp,lineHeight=19.sp)},
     confirmButton={Button(onClick={showExitDialog=false;finish()},shape=RoundedCornerShape(12.dp),colors=ButtonDefaults.buttonColors(containerColor=cyan,contentColor=bg)){Text("EXIT APP",fontWeight=FontWeight.Bold,fontSize=11.sp)}},
     dismissButton={TextButton(onClick={showExitDialog=false}){Text("CANCEL",color=Color.White,fontWeight=FontWeight.SemiBold,fontSize=11.sp)}}
    )
   }
  }
 }
 private fun collectionKey(m:Media):String=m.raw.optString("collectionKey",m.raw.optString("id",m.title.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"),"-").trim('-')))
 private fun displayTitle(value:String):String=value.trim().split(Regex("\\s+")).joinToString(" "){word->val upper=word.uppercase();if(upper in setOf("BBC","HBO","DC","TV","TV+","MCU","USA","UK","IPL","WWE","UFC","NASA","FBI","IMAX","4K","3D")||word.any{it.isDigit()}||upper.matches(Regex("[IVXLCDM]+")))upper else word.lowercase().replaceFirstChar{it.titlecase()}}
 private fun shuffleHero(poolSize:Int,current:Int):Int{if(poolSize<2)return current;var n=current;while(n==current)n=(0 until poolSize).random();return n}
 @Composable private fun HomeView(hero:Media?,heroIndex:Int,onShuffle:()->Unit,onOpen:(Media)->Unit,onPlay:(Media)->Unit,onTrailer:(String)->Unit,curatedEntries:List<Media>,sequelEntries:List<Media>,franchiseEntries:List<Media>,query:String){
  val trendingMovies=remember(catalogueRevision.intValue){movies.sortedByDescending{it.year.toIntOrNull()?:0}.take(35)}
  val trendingSeries=remember(catalogueRevision.intValue){shows.sortedWith(compareByDescending<Media>{it.raw.has("_releaseSignal")}.thenByDescending{it.year.toIntOrNull()?:0}).take(35)}
  LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=18.dp)){
   if(hero!=null)item(key="hero"){HeroBanner(hero,onShuffle,onOpen,onPlay,onTrailer,heroIndex, (movies.size+shows.size))}
   item(key="status"){Text(if(loading.value)"Syncing library…" else status.value,Modifier.padding(start=17.dp,top=7.dp),color=Color.Gray,fontSize=9.sp)}
   item(key="new-movies"){Shelf("New & Trending Movies",trendingMovies,onOpen)}
   item(key="series"){Shelf("Series to Discover",trendingSeries,onOpen)}
   item(key="studios-franchises"){WorldShelf("Studios & Franchises",franchiseEntries,onOpen)}
   item(key="animation-studios"){WorldShelf("Animation Studios",curatedEntries.filter{it.category=="animation-studios"},onOpen)}
   item(key="curated-worlds"){WorldShelf("Curated Worlds",curatedEntries.filter{it.category!="animation-studios"},onOpen)}
   item(key="sequels"){WorldShelf("Sequel Universe",sequelEntries,onOpen)}
   item(key="live-tv"){Shelf("Live TV · Channels",live.take(45),onPlay)}
   item(key="studios"){studioCollections.forEach{(name,names)->val entries=names.mapNotNull{title->shows.firstOrNull{it.title.equals(title,true)}};if(entries.isNotEmpty())Shelf(name,entries,onOpen)}}
  }
 }
 @Composable private fun HeroBanner(m:Media,onShuffle:()->Unit,onOpen:(Media)->Unit,onPlay:(Media)->Unit,onTrailer:(String)->Unit,index:Int,total:Int){
  Box(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=5.dp).heightIn(min=205.dp,max=238.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xFF15243A))){
   AsyncImage(m.image,m.title,Modifier.fillMaxSize(),contentScale=androidx.compose.ui.layout.ContentScale.Crop)
   Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color(0xE6050914),Color(0x99050914),Color(0x22050914)))))
   Row(Modifier.fillMaxSize().padding(horizontal=12.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically){
    AsyncImage(m.image,m.title,Modifier.width(91.dp).height(136.dp).clip(RoundedCornerShape(11.dp)).border(1.dp,Color.White.copy(.3f),RoundedCornerShape(11.dp)),contentScale=androidx.compose.ui.layout.ContentScale.Crop)
    Column(Modifier.weight(1f).padding(start=12.dp)){
     Text(if(m.raw.has("_releaseSignal"))"NEW RELEASE  ·  "+m.raw.optJSONObject("_releaseSignal")?.optString("brand","") else if(m.type=="series")"SERIES SPOTLIGHT" else "FEATURED MOVIE",color=cyan,fontSize=8.sp,fontWeight=FontWeight.Bold,letterSpacing=.9.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
     Text(displayTitle(m.title),color=Color.White,fontSize=19.sp,lineHeight=22.sp,fontWeight=FontWeight.Black,maxLines=2,overflow=TextOverflow.Ellipsis,modifier=Modifier.padding(top=3.dp))
     Text(listOf(m.year,displayTitle(m.category),displayTitle(m.badge)).filter{it.isNotBlank()}.joinToString("  ·  "),color=Color.LightGray,fontSize=8.sp,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.padding(top=4.dp))
     Text(m.description,Modifier.padding(top=5.dp),color=Color.White.copy(.84f),fontSize=9.sp,lineHeight=12.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
     Row(Modifier.padding(top=8.dp),horizontalArrangement=Arrangement.spacedBy(5.dp),verticalAlignment=Alignment.CenterVertically){
      Button(onClick={if(m.type=="movie")onPlay(m)else onOpen(m)},contentPadding=PaddingValues(horizontal=10.dp,vertical=2.dp),shape=RoundedCornerShape(9.dp),colors=ButtonDefaults.buttonColors(containerColor=cyan,contentColor=bg),modifier=Modifier.height(34.dp)){Icon(Icons.Default.PlayArrow,null,Modifier.size(14.dp));Text(if(m.type=="movie")"WATCH NOW" else "EXPLORE",fontSize=8.sp,fontWeight=FontWeight.Bold)}
      if(m.trailerId.isNotBlank())OutlinedButton(onClick={onTrailer(m.trailerId)},contentPadding=PaddingValues(horizontal=9.dp,vertical=2.dp),shape=RoundedCornerShape(9.dp),border=BorderStroke(1.dp,Color.White.copy(.55f)),modifier=Modifier.height(34.dp)){Text("TRAILER",fontSize=8.sp,color=Color.White)}
      TextButton(onClick=onShuffle,contentPadding=PaddingValues(horizontal=5.dp,vertical=2.dp),modifier=Modifier.height(34.dp)){Icon(Icons.Default.Shuffle,"Shuffle spotlight",tint=cyan,modifier=Modifier.size(17.dp))}
     }
    }
   }
   Text((index+1).toString().padStart(2,'0')+" / "+total,Modifier.align(Alignment.BottomEnd).padding(end=10.dp,bottom=5.dp),color=Color.White.copy(.7f),fontSize=8.sp)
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
   // Search combines multiple content types whose source IDs are not globally unique.
   // Deduplicate exact records and qualify card keys to avoid LazyGrid duplicate-key crashes.
   val uniqueEntries=entries.distinctBy{"${it.type}|${it.id}|${it.title}"}
   val filtered=remember(uniqueEntries,query,sort,category){val list=uniqueEntries.filter{(category=="All"||it.category.equals(category,true))&&(query.isBlank()||it.title.contains(query,true)||it.category.contains(query,true)||it.badge.contains(query,true))};when(sort){"A–Z"->list.sortedBy{it.title.lowercase()};"Newest"->list.sortedByDescending{it.year.toIntOrNull()?:0};"Z–A"->list.sortedByDescending{it.title.lowercase()};else->list}}
  val diagnosticContext=LocalContext.current
  LaunchedEffect(query,title,filtered.size){
   if(query.isNotBlank()){
    delay(650)
    runCatching{
     val crash=FirebaseCrashlytics.getInstance()
     crash.setCustomKey("last_screen",title)
     crash.setCustomKey("last_search_length",query.length)
     crash.setCustomKey("last_search_results",filtered.size)
     crash.setCustomKey("last_search_catalogue_size",uniqueEntries.size)
     FirebaseAnalytics.getInstance(diagnosticContext).logEvent("search_performed",Bundle().apply{
      putString("screen",title.take(32))
      putInt("query_length",query.length.coerceAtMost(100))
      putInt("result_count",filtered.size.coerceAtMost(10000))
      putInt("catalogue_size",uniqueEntries.size.coerceAtMost(10000))
     })
     crash.log("Search completed on "+title+"; query length "+query.length+"; "+filtered.size+" results")
    }
   }
  }
  Column(Modifier.fillMaxSize()){
   Row(Modifier.fillMaxWidth().padding(horizontal=15.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically){Text(title+"  ·  "+filtered.size,Modifier.weight(1f),color=cyan,fontWeight=FontWeight.Bold,fontSize=11.sp);Box{Text("SORT  ▾  "+sort,Modifier.clip(RoundedCornerShape(8.dp)).background(panel).clickable{sortOpen=true}.padding(9.dp),color=Color.White,fontSize=10.sp);DropdownMenu(sortOpen,{sortOpen=false}){listOf("Recommended","A–Z","Z–A","Newest").forEach{DropdownMenuItem(text={Text(it)},onClick={sort=it;sortOpen=false})}}}}
    val discovered=uniqueEntries.map{it.category}.filter{it.isNotBlank()}.distinct()
   val categories=if(title=="MOVIES"){
    val priority=listOf("All","English","Hindi","Marathi","Animation")
    priority.filter{it=="All"||discovered.any{value->value.equals(it,true)}}+discovered.filterNot{value->priority.any{it.equals(value,true)}}.sorted()
   }else listOf("All")+discovered.sorted()
   Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=10.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){categories.forEach{c->FilterChip(selected=category==c,onClick={category=c},label={Text(c,fontSize=9.sp)})}}
   LazyVerticalGrid(columns=GridCells.Adaptive(104.dp),modifier=Modifier.weight(1f),contentPadding=PaddingValues(10.dp),horizontalArrangement=Arrangement.spacedBy(9.dp),verticalArrangement=Arrangement.spacedBy(13.dp)){items(filtered,key={"cloudtv-search-v2|${it.type}|${it.id}|${it.title}"}){MediaCard(it,grid=true){if(it.type=="live")onPlay(it)else onOpen(it)}}}
  }
 }
 @Composable private fun UniverseGame(pool:List<Media>,revision:Int,active:Boolean,onOpen:(Media)->Unit){
  var seed by remember{mutableIntStateOf(0)}
  val picks=remember(seed,revision,pool.size){pool.filter{it.type=="movie"||it.type=="series"}.shuffled().take(10)}
  val phaseAnim=remember{Animatable(0f)}
  LaunchedEffect(active){if(active)while(true){phaseAnim.animateTo((Math.PI*2).toFloat(),animationSpec=tween(14500,easing=LinearEasing));phaseAnim.snapTo(0f)}else phaseAnim.snapTo(0f)}
  val phase=phaseAnim.value
  val anchors=listOf(.15f to .14f,.50f to .10f,.84f to .16f,.16f to .43f,.50f to .40f,.84f to .46f,.15f to .73f,.50f to .70f,.84f to .76f,.50f to .79f)
  Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Brush.radialGradient(listOf(Color(0xFF193C59),Color(0xFF101B35),Color(0xFF050C18)))).border(1.dp,Color(0x5578DDF5),RoundedCornerShape(22.dp)).padding(10.dp)){
   Row(verticalAlignment=Alignment.CenterVertically){
    Column(Modifier.weight(1f)){
     Text("DISCOVER",color=cyan,fontSize=8.sp,fontWeight=FontWeight.Black,letterSpacing=1.2.sp)
     Text("Pick your next watch",Modifier.padding(top=3.dp),color=Color.White,fontSize=15.sp,fontWeight=FontWeight.Black)
    }
    Column(horizontalAlignment=Alignment.End){
     Text("${pool.size}",color=Color.White,fontSize=19.sp,fontWeight=FontWeight.Black)
     Text("TITLES",color=Color(0xFF9CEFFF),fontSize=7.sp,fontWeight=FontWeight.Bold,letterSpacing=1.sp)
    }
   }
   BoxWithConstraints(Modifier.fillMaxWidth().height(398.dp).clip(RoundedCornerShape(17.dp)).background(Color(0xFF040A15))){
    val posterWidth=(maxWidth*.255f).coerceAtMost(76.dp)
    Canvas(Modifier.fillMaxSize()){
     val pts=anchors.map{(x,y)->Offset(size.width*x,size.height*y)}
     for(i in pts.indices)for(j in i+1 until pts.size){
      val dx=pts[i].x-pts[j].x;val dy=pts[i].y-pts[j].y
      if(dx*dx+dy*dy<size.width*size.width*.20f)drawLine(Color(0x3376DFF8),pts[i],pts[j],strokeWidth=1.dp.toPx())
     }
     for(i in 0 until 58){
      val x=((i*83)%991)/991f*size.width
      val y=((i*149)%997)/997f*size.height
      val pulse=(.25f+.55f*sin(phase*1.15f+i*.73f)).coerceIn(.08f,.85f)
      drawCircle(Color(0xFF8BEAFF).copy(alpha=pulse),radius=if(i%7==0)2.dp.toPx() else 1.dp.toPx(),center=Offset(x,y))
     }
     val center=Offset(size.width*.5f,size.height*.5f)
     drawCircle(Color(0x2255E9FF),radius=(72+sin(phase)*7).dp.toPx(),center=center,style=Stroke(width=1.dp.toPx()))
     drawCircle(Color(0x1855E9FF),radius=112.dp.toPx(),center=center,style=Stroke(width=1.dp.toPx()))
    }
    picks.forEachIndexed{index,item->
     val anchor=anchors[index]
     val driftX=(sin(phase+index*1.43f)*7f).dp
     val driftY=(cos(phase*1.13f+index*1.17f)*8f).dp
     val tilt=sin(phase*.8f+index)*2.2f
     Column(Modifier.offset(x=maxWidth*anchor.first-posterWidth/2+driftX,y=398.dp*anchor.second-49.dp+driftY).width(posterWidth).graphicsLayer{rotationZ=tilt}.clickable{onOpen(item)}){
      Box(Modifier.fillMaxWidth().aspectRatio(.69f).clip(RoundedCornerShape(9.dp)).background(Color(0xFF142B42)).border(1.dp,Color(0xAA8BEAFF),RoundedCornerShape(9.dp))){
       AsyncImage(item.image,item.title,Modifier.fillMaxSize(),contentScale=androidx.compose.ui.layout.ContentScale.Crop)
       Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent,Color(0x99030A16)))))
       Box(Modifier.align(Alignment.BottomEnd).padding(4.dp).size(19.dp).clip(RoundedCornerShape(50)).background(Color(0xD9081424)),contentAlignment=Alignment.Center){Icon(Icons.Default.PlayArrow,null,tint=cyan,modifier=Modifier.size(13.dp))}
      }
      Text(displayTitle(item.title),Modifier.fillMaxWidth().padding(top=4.dp,start=1.dp,end=1.dp),color=Color.White,fontSize=7.sp,fontWeight=FontWeight.Bold,maxLines=2,minLines=2,overflow=TextOverflow.Ellipsis,lineHeight=8.sp)
     }
    }
    if(picks.isEmpty())Box(Modifier.align(Alignment.Center).padding(20.dp),contentAlignment=Alignment.Center){Text("The universe is loading. Sync your library and return.",color=Color.LightGray,fontSize=11.sp)}
    Box(Modifier.align(Alignment.BottomCenter).padding(bottom=7.dp).clip(RoundedCornerShape(50)).background(Color(0xDD071725)).border(1.dp,Color(0x6677DFF7),RoundedCornerShape(50)).padding(horizontal=10.dp,vertical=5.dp)){
     Row(verticalAlignment=Alignment.CenterVertically){Box(Modifier.size(6.dp).clip(RoundedCornerShape(50)).background(Color(0xFF65F2C1)));Spacer(Modifier.width(6.dp));Text("TAP A POSTER TO EXPLORE",color=Color(0xFFB8F5FF),fontSize=7.sp,fontWeight=FontWeight.Bold,letterSpacing=.6.sp)}
    }
   }
   Row(Modifier.fillMaxWidth().padding(top=9.dp),verticalAlignment=Alignment.CenterVertically){
    Column(Modifier.weight(1f)){
     Text("FRESH PICKS",color=cyan,fontSize=8.sp,fontWeight=FontWeight.Black,letterSpacing=.8.sp)
    }
    OutlinedButton(onClick={seed++},modifier=Modifier.height(34.dp),contentPadding=PaddingValues(horizontal=11.dp,vertical=0.dp),shape=RoundedCornerShape(11.dp),border=BorderStroke(1.dp,cyan.copy(.7f))){
     Icon(Icons.Default.Refresh,null,tint=cyan,modifier=Modifier.size(14.dp));Spacer(Modifier.width(5.dp));Text("RESHUFFLE",color=Color.White,fontSize=8.sp,fontWeight=FontWeight.Bold)
    }
   }
  }
 }

 @Composable private fun ExploreVoronoiView(pool:List<Media>,revision:Int,active:Boolean=true,drawerMode:Boolean=false,onSelect:(Media)->Unit){
  var shuffle by remember{mutableIntStateOf(0)}
  val context=LocalContext.current
  val density=LocalDensity.current
  val imageLoader=remember(context){context.imageLoader}
  BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal=10.dp,vertical=7.dp)){
   val compact=drawerMode||maxWidth<600.dp
   val canvasWidth=with(density){maxWidth.toPx()}
   val canvasHeight=with(density){(maxHeight-70.dp).coerceAtLeast(220.dp).toPx()}
   val picks=remember(shuffle,revision,pool.size,compact){pool.filter{it.image.isNotBlank()}.shuffled().take(if(drawerMode)16 else if(compact)10 else 16)}
   val anchors=listOf(
    .14f to .16f,.50f to .12f,.85f to .18f,
    .12f to .47f,.38f to .40f,.68f to .43f,.91f to .48f,
    .16f to .77f,.48f to .73f,.82f to .78f,
    .32f to .95f,.69f to .94f,.03f to .88f,.97f to .88f,
    .28f to .25f,.73f to .26f
   )
   val nodes=remember(picks,canvasWidth,canvasHeight){picks.mapIndexed{i,item->
    val a=anchors[i%anchors.size]
    val jitterX=(kotlin.random.Random.nextFloat()-.5f)*canvasWidth*.045f
    val jitterY=(kotlin.random.Random.nextFloat()-.5f)*canvasHeight*.055f
    ExploreNode(item,(a.first*canvasWidth+jitterX).coerceIn(8f,canvasWidth-8f),(a.second*canvasHeight+jitterY).coerceIn(8f,canvasHeight-8f),(kotlin.random.Random.nextFloat()-.5f)*.42f,(kotlin.random.Random.nextFloat()-.5f)*.42f)
   }}
   var cellPolygons by remember(nodes,canvasWidth,canvasHeight){mutableStateOf(nodes.indices.map{exploreCellPolygon(it,nodes,canvasWidth,canvasHeight)})}
   val images=remember(picks){mutableStateMapOf<String,androidx.compose.ui.graphics.ImageBitmap>()}
   val currentOnSelect by rememberUpdatedState(onSelect)
   var frame by remember(picks){mutableIntStateOf(0)}
   LaunchedEffect(picks,active,drawerMode){
     if(active){
      val semaphore=Semaphore(if(drawerMode)4 else 4)
      coroutineScope{
       picks.map{item->async{
        semaphore.withPermit{
         if(!images.containsKey(item.image)){
          runCatching{
           val requestSize=if(drawerMode)240 else 360
           val request=ImageRequest.Builder(context).data(item.image).size(requestSize,requestSize*3/2).allowHardware(false).crossfade(false).build()
           val result=imageLoader.execute(request)
           (result.drawable as? BitmapDrawable)?.bitmap?.asImageBitmap()
          }.getOrNull()?.let{images[item.image]=it}
         }
        }
       }}.awaitAll()
      }
     }
    }
   LaunchedEffect(picks,canvasWidth,canvasHeight,active,drawerMode){
     if(active){
      var polygonRefresh=0
      while(true){
      delay(if(drawerMode)50 else 33)
      for(i in nodes.indices){
       val a=nodes[i]
       var fx=(canvasWidth*.5f-a.x)*.00065f
       var fy=(canvasHeight*.5f-a.y)*.00065f
       for(j in nodes.indices){
        if(i==j)continue
        val b=nodes[j];val dx=a.x-b.x;val dy=a.y-b.y
        val d2=dx*dx+dy*dy+25f
        if(d2<15000f){val force=15000f/d2*.009f;fx+=dx*force;fy+=dy*force}
       }
       a.vx=(a.vx+fx)*.987f;a.vy=(a.vy+fy)*.987f
       a.x+=a.vx;a.y+=a.vy
       if(a.x<0f||a.x>canvasWidth)a.vx*=-.7f
       if(a.y<0f||a.y>canvasHeight)a.vy*=-.7f
       a.x=a.x.coerceIn(0f,canvasWidth);a.y=a.y.coerceIn(0f,canvasHeight)
      }
      if(polygonRefresh++%2==0)cellPolygons=nodes.indices.map{exploreCellPolygon(it,nodes,canvasWidth,canvasHeight)}
      frame++
      }
     }
    }
   Column(Modifier.fillMaxSize()){
    Row(Modifier.fillMaxWidth().padding(start=3.dp,end=3.dp,bottom=8.dp),verticalAlignment=Alignment.CenterVertically){
     Column(Modifier.weight(1f)){
      Text("THE CLOUD TV UNIVERSE",color=cyan,fontSize=9.sp,fontWeight=FontWeight.Black,letterSpacing=1.5.sp)
      Text("Find your next watch",color=Color.White,fontSize=17.sp,fontWeight=FontWeight.ExtraBold)
     }
     Column(horizontalAlignment=Alignment.End){
      Text(pool.size.toString(),color=Color.White,fontSize=18.sp,fontWeight=FontWeight.Black)
      Text("POSTERS",color=Color(0xFF9CEFFF),fontSize=7.sp,fontWeight=FontWeight.Bold,letterSpacing=1.sp)
     }
    }
    Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(19.dp)).background(Brush.radialGradient(listOf(Color(0xFF183B58),Color(0xFF09182A),Color(0xFF030914))))){
     Canvas(Modifier.fillMaxSize().pointerInput(picks){
      detectTapGestures{tap->
       val hit=nodes.indices.minByOrNull{i->val dx=nodes[i].x-tap.x;val dy=nodes[i].y-tap.y;dx*dx+dy*dy}
       if(hit!=null)currentOnSelect(picks[hit])
      }
     }){
      val tick=frame
      drawRect(Brush.radialGradient(listOf(Color(0xFF163B55),Color(0xFF071425),Color(0xFF030914)),center=Offset(size.width*.5f,size.height*.5f),radius=maxOf(size.width,size.height)))
      nodes.forEachIndexed{index,node->
       val polygon=cellPolygons.getOrNull(index)?:emptyList()
       if(polygon.size>=3){
        val path=Path().apply{moveTo(polygon[0].x,polygon[0].y);for(i in 1 until polygon.size)lineTo(polygon[i].x,polygon[i].y);close()}
        clipPath(path){
         drawRect(Color(0xFF10243A))
         val bitmap=images[node.media.image]
         if(bitmap!=null){
          val scale=maxOf(size.width*.54f/bitmap.width,size.height*.84f/bitmap.height)
          val dw=(bitmap.width*scale).toInt().coerceAtLeast(1)
          val dh=(bitmap.height*scale).toInt().coerceAtLeast(1)
          drawImage(bitmap,dstOffset=androidx.compose.ui.unit.IntOffset((node.x-dw*.5f).toInt(),(node.y-dh*.5f).toInt()),dstSize=androidx.compose.ui.unit.IntSize(dw,dh))
         }
         drawRect(Brush.verticalGradient(listOf(Color(0x08030A16),Color(0xAA030A16))))
        }
        drawPath(path,Color(0x887BEAFF),style=Stroke(width=1.dp.toPx()))
       }
      }
     }
     if(picks.isEmpty())Box(Modifier.align(Alignment.Center).padding(20.dp),contentAlignment=Alignment.Center){Text("Your Cloud TV universe is syncing. Try again shortly.",color=Color.LightGray,fontSize=11.sp)}
    }
    Row(Modifier.fillMaxWidth().padding(top=4.dp),verticalAlignment=Alignment.CenterVertically){
     Text("TAP TO EXPLORE",Modifier.weight(1f),color=Color(0xFF9AB2CC),fontSize=7.sp,fontWeight=FontWeight.Bold,letterSpacing=.2.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
     OutlinedButton(onClick={shuffle++},modifier=Modifier.height(30.dp),contentPadding=PaddingValues(horizontal=9.dp,vertical=0.dp),shape=RoundedCornerShape(10.dp),border=BorderStroke(1.dp,cyan.copy(.7f))){
      Icon(Icons.Default.Refresh,null,tint=cyan,modifier=Modifier.size(13.dp));Spacer(Modifier.width(4.dp));Text("DISCOVER MORE",color=Color.White,fontSize=8.sp,fontWeight=FontWeight.Bold)
     }
    }
   }
  }
 }

 @Composable private fun DrawerAction(title:String,subtitle:String,icon:ImageVector,modifier:Modifier=Modifier,enabled:Boolean=true,onClick:()->Unit){
  Surface(onClick=onClick,enabled=enabled,modifier=modifier.height(62.dp),shape=RoundedCornerShape(13.dp),color=Color(0xFF14263B),border=BorderStroke(1.dp,Color(0x3378DDF5))){
   Row(Modifier.fillMaxSize().padding(horizontal=9.dp),verticalAlignment=Alignment.CenterVertically){
    Box(Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(Color(0xFF203D57)),contentAlignment=Alignment.Center){Icon(icon,null,tint=cyan,modifier=Modifier.size(17.dp))}
    Spacer(Modifier.width(7.dp))
    Column(Modifier.weight(1f)){
     Text(title,color=Color.White,fontSize=8.sp,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
     Text(subtitle,color=Color(0xFF9CB2C8),fontSize=7.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
    }
   }
  }
 }
 @Composable private fun StudioView(franchiseEntries:List<Media>,onOpen:(Media)->Unit,onPlay:(Media)->Unit){
  LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=18.dp)){
   item{Text("Studios & Collections",Modifier.padding(16.dp),color=cyan,fontSize=17.sp,fontWeight=FontWeight.Black)}
   item{WorldShelf("STUDIOS & FRANCHISES",franchiseEntries,onOpen)}
   studioCollections.forEach{(name,names)->val entries=names.mapNotNull{title->shows.firstOrNull{it.title.equals(title,true)}};if(entries.isNotEmpty())item{Shelf(name,entries,onOpen)}}
   item{WorldShelf("ANIMATION STUDIOS",curated.filter{it.category=="animation-studios"},onOpen)}
   item{WorldShelf("CURATED WORLDS",curated.filter{it.category!="animation-studios"},onOpen)}
   item{WorldShelf("SEQUEL UNIVERSE",sequels,onOpen)}
  }
 }
 @Composable private fun CollectionView(collection:Media,entries:List<Media>,back:()->Unit,onOpen:(Media)->Unit){
  var query by remember(collection.id){mutableStateOf("")}
  val filtered=remember(collection.id,entries,query){entries.distinctBy{"${it.type}|${it.id}|${it.title}"}.filter{query.isBlank()||it.title.contains(query,true)||it.description.contains(query,true)||it.category.contains(query,true)}}
  val collectionLabel=when(collection.type){"franchise"->"STUDIO & FRANCHISE COLLECTION";"sequel"->"SEQUEL COLLECTION";else->if(collection.category=="animation-studios")"ANIMATION STUDIO COLLECTION" else "CURATED WORLD"}
  LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=26.dp)){
   item{Row(Modifier.fillMaxWidth().padding(horizontal=15.dp,vertical=9.dp),verticalAlignment=Alignment.CenterVertically){Text("‹",color=cyan,fontSize=27.sp);Text("BACK TO DISCOVERY",Modifier.clickable{back()}.padding(start=7.dp,top=8.dp,bottom=8.dp),color=cyan,fontSize=10.sp,fontWeight=FontWeight.Bold,letterSpacing=1.sp)}}
   item{
    Box(Modifier.fillMaxWidth().padding(horizontal=12.dp).height(190.dp).clip(RoundedCornerShape(23.dp)).background(Brush.linearGradient(listOf(Color(0xFF173B55),Color(0xFF33245B),Color(0xFF111827))))){
     if(collection.image.isNotBlank())AsyncImage(collection.image,collection.title,Modifier.fillMaxSize(),contentScale=androidx.compose.ui.layout.ContentScale.Crop)
     Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x22050A13),Color(0xEE050A13)))))
     Column(Modifier.align(Alignment.BottomStart).padding(18.dp)){
      Text(collectionLabel,color=cyan,fontSize=9.sp,fontWeight=FontWeight.Bold,letterSpacing=1.5.sp)
      Text(displayTitle(collection.title),color=Color.White,fontSize=25.sp,lineHeight=29.sp,fontWeight=FontWeight.Black,maxLines=2,overflow=TextOverflow.Ellipsis)
      Text("${entries.size} titles  ·  Official collection list",color=Color.White.copy(.85f),fontSize=11.sp,modifier=Modifier.padding(top=5.dp))
     }
    }
   }
   item{
    Row(Modifier.fillMaxWidth().padding(start=16.dp,end=16.dp,top=17.dp,bottom=9.dp),verticalAlignment=Alignment.CenterVertically){
     Column(Modifier.weight(1f)){Text("EXPLORE COLLECTION",color=cyan,fontSize=10.sp,fontWeight=FontWeight.Bold,letterSpacing=1.sp);Text("${filtered.size} titles",color=Color.Gray,fontSize=10.sp,modifier=Modifier.padding(top=3.dp))}
     Text("GRID VIEW",color=Color.Gray,fontSize=8.sp,letterSpacing=1.sp)
    }
   }
   item{
    Row(Modifier.fillMaxWidth().padding(horizontal=13.dp).clip(RoundedCornerShape(13.dp)).background(panel).padding(horizontal=12.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
     Icon(Icons.Default.Search,null,tint=cyan,modifier=Modifier.size(18.dp))
     BasicTextField(query,{query=it},Modifier.weight(1f).padding(start=9.dp).padding(vertical=9.dp),singleLine=true,textStyle=androidx.compose.ui.text.TextStyle(color=Color.White,fontSize=12.sp),decorationBox={inner->if(query.isBlank())Text("Search this collection",color=Color.Gray,fontSize=12.sp);inner()})
     if(query.isNotBlank())IconButton(onClick={query=""},modifier=Modifier.size(28.dp)){Icon(Icons.Default.Close,null,tint=Color.Gray)}
    }
   }
   if(entries.isEmpty())item{Text("This collection has no indexed titles yet.",Modifier.padding(18.dp),color=Color.LightGray,fontSize=12.sp)}
   else if(filtered.isEmpty())item{Text("No titles match your search.",Modifier.padding(18.dp),color=Color.Gray,fontSize=12.sp)}
   items(filtered.chunked(3),key={row->"collection-v2|${collection.type}|${collection.id}|"+row.joinToString("|"){ "${it.type}:${it.id}:${it.title}" }}){row->
    Row(Modifier.fillMaxWidth().padding(horizontal=10.dp,vertical=6.dp),horizontalArrangement=Arrangement.spacedBy(9.dp)){
     row.forEach{entry->
      val playable=resolveSource(entry.raw).isNotBlank()&&!entry.raw.optBoolean("upcoming",false)
      Column(Modifier.weight(1f).clip(RoundedCornerShape(13.dp)).background(Color(0xFF101A2A)).clickable{onOpen(entry)}.padding(6.dp)){
       Box(Modifier.fillMaxWidth().aspectRatio(.70f).clip(RoundedCornerShape(9.dp)).background(panel)){
        if(entry.image.isNotBlank())AsyncImage(entry.image,entry.title,Modifier.fillMaxSize(),contentScale=androidx.compose.ui.layout.ContentScale.Crop)
        else Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){Text(entry.title.take(2),color=cyan,fontSize=20.sp,fontWeight=FontWeight.Bold)}
        Box(Modifier.align(Alignment.BottomEnd).padding(5.dp).size(27.dp).clip(RoundedCornerShape(50)).background(Color(0xD90A1322)),contentAlignment=Alignment.Center){Icon(if(playable)Icons.Default.PlayArrow else Icons.Default.Info,null,tint=cyan,modifier=Modifier.size(17.dp))}
       }
       Text(displayTitle(entry.title),Modifier.padding(top=7.dp,start=2.dp,end=2.dp),color=Color.White,fontSize=10.sp,fontWeight=FontWeight.Bold,maxLines=2,minLines=2,overflow=TextOverflow.Ellipsis,lineHeight=12.sp)
       Text(listOf(entry.year,if(entry.type=="series"||entry.raw.optString("_collectionArray")=="tvShows")"Series" else "Movie").filter{it.isNotBlank()}.joinToString(" · "),Modifier.padding(start=2.dp,top=3.dp,bottom=3.dp),color=cyan,fontSize=8.sp,maxLines=1)
      }
     }
     repeat(3-row.size){Spacer(Modifier.weight(1f))}
    }
   }
  }
 }
@Composable private fun DetailView(m:Media,eps:List<Media>,back:()->Unit,onPlay:(Media)->Unit,onTrailer:(String)->Unit){
  val seasons=remember(m.id,eps.size){eps.map{it.raw.optInt("season",1)}.distinct().sorted()}
  var selectedSeason by remember(m.id){mutableIntStateOf(seasons.firstOrNull()?:1)}
  var seasonMenu by remember(m.id){mutableStateOf(false)}
  val seasonEpisodes=remember(m.id,eps.size,selectedSeason){eps.filter{it.raw.optInt("season",1)==selectedSeason}.distinctBy{"${it.type}|${it.id}|${it.title}|${it.raw.optInt("season",1)}|${it.raw.optInt("episode",0)}"}.sortedBy{it.raw.optInt("episode",0)}}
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
    items(seasonEpisodes,key={"episode-v2|${it.type}|${it.id}|${it.title}|${it.raw.optInt("season",1)}|${it.raw.optInt("episode",0)}"}){e->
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
   Column{Text(displayTitle(title),Modifier.padding(start=16.dp,top=15.dp,bottom=9.dp),color=cyan,fontSize=12.sp,fontWeight=FontWeight.Bold,letterSpacing=.3.sp);LazyRow(contentPadding=PaddingValues(horizontal=13.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)){items(entries.distinctBy{"${it.type}|${it.id}|${it.title}"},key={"shelf-v3|${it.type}|${it.id}|${it.title}"}){m->MediaCard(m){onOpen(m)}}}}
  }
 }
 @Composable private fun WorldShelf(title:String,entries:List<Media>,onOpen:(Media)->Unit){
  if(entries.isNotEmpty()){Column{Text(displayTitle(title),Modifier.padding(start=16.dp,top=15.dp,bottom=9.dp),color=cyan,fontSize=12.sp,fontWeight=FontWeight.Bold);LazyRow(contentPadding=PaddingValues(horizontal=13.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)){items(entries.distinctBy{"${it.type}|${it.id}|${it.title}"},key={"shelf-v3|${it.type}|${it.id}|${it.title}"}){m->Column(Modifier.width(150.dp).clickable{onOpen(m)}){AsyncImage(m.image,m.title,Modifier.fillMaxWidth().height(90.dp).clip(RoundedCornerShape(12.dp)),contentScale=androidx.compose.ui.layout.ContentScale.Crop);Text(displayTitle(m.title),Modifier.padding(top=6.dp),color=Color.White,fontSize=11.sp,fontWeight=FontWeight.Bold);Text(m.description,color=Color.Gray,fontSize=9.sp,maxLines=1)}}}}}
 }
 @Composable private fun MediaCard(m:Media,grid:Boolean=false,onClick:()->Unit){
  Column(Modifier.then(if(grid)Modifier.fillMaxWidth() else Modifier.width(112.dp)).clickable{onClick()}){
   Box(Modifier.fillMaxWidth().height(158.dp).clip(RoundedCornerShape(12.dp)).background(panel).border(1.dp,Color.White.copy(.08f),RoundedCornerShape(12.dp))){
    if(m.image.isNotBlank())AsyncImage(m.image,m.title,Modifier.fillMaxSize(),contentScale=androidx.compose.ui.layout.ContentScale.Crop)
    else Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){Text(m.title.take(2),color=cyan,fontSize=23.sp)}
    if(m.badge.isNotBlank())Text(m.badge.uppercase(),Modifier.align(Alignment.BottomStart).padding(5.dp).clip(RoundedCornerShape(5.dp)).background(Color(0xDD08111F)).padding(4.dp),color=cyan,fontSize=7.sp,maxLines=1)
   }
   Text(m.title,Modifier.padding(top=6.dp),color=Color.White,fontSize=10.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
   Text(listOf(m.year,displayTitle(m.category)).filter{it.isNotBlank()}.joinToString(" · "),color=Color.Gray,fontSize=8.sp,maxLines=1)
  }
 }

 @Composable private fun PlayerOverlay(m:Media,url:String?,cfg:JSONObject?,close:()->Unit){
  androidx.activity.compose.BackHandler(enabled=true){
   if(customPlayerView!=null){(customPlayerView?.parent as? ViewGroup)?.removeView(customPlayerView);customPlayerView=null;customPlayerCallback?.onCustomViewHidden();customPlayerCallback=null;window.decorView.systemUiVisibility=previousSystemUiVisibility}else close()
  }
  val liveMode=m.type=="live"
  val liveIndex=live.indexOfFirst{it.id==m.id}.coerceAtLeast(0)
  val payload=remember(m.id,catalogueRevision.intValue,liveMode,url){
   if(liveMode){
    JSONObject().put("mode","live").put("index",liveIndex)
     .put("list",JSONArray().apply{live.forEach{val channel=JSONObject(it.raw.toString()).put("title",it.title);val resolved=resolveSource(channel);channel.put("_appResolvedUrl",resolved);if(!channel.has("video")||channel.opt("video")==JSONObject.NULL)channel.put("video",resolved);put(channel)}})
     .toString()
   }else{
    val raw=JSONObject((cfg?:m.raw).toString())
    // Carry the exact source resolved by the native catalogue parser into the modal.
    // Some entries store the playable URL beside a non-empty video object; the web player
    // would otherwise select that object and resolve to a blank stream.
    raw.put("_appResolvedUrl",url?:resolveSource(raw))
    raw.put("title",m.title)
    JSONObject().put("mode","movie").put("item",raw).put("index",0).put("list",JSONArray().put(raw)).toString()
   }
  }
  // Keep live channels on their dedicated, low-latency player. Movies and episodes use player.html.
  // Both surfaces remain inside the Android app; live playback does not load tv.html.
  AppPlayerSurface(payload,Modifier.fillMaxSize(),close,if(liveMode)"live-player.html" else "player.html")
 }
 private fun prepareEmbeddedPlayerHtml(ctx:Context,assetName:String):String{
  // The app player does not need website analytics. Its deferred network request
  // otherwise delays WebView page completion and the native playback handoff.
  val html=ctx.assets.open(assetName).bufferedReader().use{it.readText()}
   .replace("""<script src="/assets/js/ga4-domain-tracking.js" defer></script>""","")
  // Resolve CDN DNS/TLS while the player shell is starting, before HLS/DASH is requested.
  return html.replace("</head>","""<link rel="preconnect" href="https://cdn.jsdelivr.net" crossorigin>
<link rel="preconnect" href="https://cdnjs.cloudflare.com" crossorigin>
</head>""")
 }
 private fun providerEmbedHtml(value:String):String{
  val safe=value.replace("&","&amp;").replace("\"","&quot;").replace("<","&lt;").replace(">","&gt;")
  // This is deliberately the same minimal iframe structure used by spiderman.html:
  // one responsive 16:9 player, no injected controls or popup layer.
  return """<!doctype html>
<html><head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,viewport-fit=cover">
<meta name="referrer" content="strict-origin-when-cross-origin">
<style>
*{box-sizing:border-box}
html,body{margin:0;padding:0;width:100%;height:100%;overflow:hidden;background:#000}
body{display:flex;align-items:center;justify-content:center}
.player-wrapper{position:relative;width:100%;max-width:960px;aspect-ratio:16/9;background:#000}
.player-wrapper iframe{position:absolute;inset:0;width:100%;height:100%;border:0}
</style></head><body>
<div class="player-wrapper">
<iframe src="$safe" width="100%" height="100%" frameborder="0" allowfullscreen allow="autoplay; encrypted-media; picture-in-picture"></iframe>
</div>
</body></html>"""
 }
 private fun isExternalPlayerSource(value:String):Boolean{
  val host=runCatching{Uri.parse(value).host?.lowercase(Locale.ROOT).orEmpty()}.getOrDefault("")
  return host=="mega.nz"||host.endsWith(".mega.nz")||host=="mega.co.nz"||host.endsWith(".mega.co.nz")||
   host=="turboembed.com"||host.endsWith(".turboembed.com")||
   host=="youtube.com"||host.endsWith(".youtube.com")||host=="youtu.be"||
   host=="youtube-nocookie.com"||host.endsWith(".youtube-nocookie.com")
 }
 private fun normalizeProviderPlaybackUrl(value:String):String{
  val uri=runCatching{Uri.parse(value)}.getOrNull()?:return value
  val host=uri.host?.lowercase(Locale.ROOT).orEmpty()
  val mega=host=="mega.nz"||host.endsWith(".mega.nz")||host=="mega.co.nz"||host.endsWith(".mega.co.nz")
  if(mega){
   val segments=uri.pathSegments
   // MEGA's /embed/ route is its native embeddable file player; /file/ renders
   // the full file page, which can expose audio without a properly sized video surface.
   if(segments.firstOrNull()=="file"&&segments.size>=2){
    val id=segments[1]
    val key=uri.encodedFragment?.takeIf{it.isNotBlank()}
    return "https://mega.nz/embed/"+Uri.encode(id)+(if(key!=null)"#"+key else "")
   }
   // Legacy MEGA share links: /#!FILE_ID!KEY -> /embed/FILE_ID#KEY
   val legacy=uri.encodedFragment.orEmpty().removePrefix("!")
   val parts=legacy.split("!")
   if(segments.isEmpty()&&parts.size>=2&&parts[0].isNotBlank()&&parts[1].isNotBlank())
    return "https://mega.nz/embed/"+Uri.encode(parts[0])+"#"+parts[1]
   return value
  }
  val youtube=host=="youtube.com"||host.endsWith(".youtube.com")||host=="youtu.be"||
   host=="youtube-nocookie.com"||host.endsWith(".youtube-nocookie.com")
  if(!youtube)return value
  val segments=uri.pathSegments
  val videoId=when{
   host=="youtu.be"->segments.firstOrNull()
   segments.firstOrNull() in setOf("embed","shorts","live","v")->segments.getOrNull(1)
   else->uri.getQueryParameter("v")
  }?.takeIf{it.isNotBlank()}?:return value
  // Error 153 is returned when YouTube cannot identify the embedding client.
  // Provide a stable web origin and explicit widget referrer in the iframe URL.
  return "https://www.youtube.com/embed/"+Uri.encode(videoId)+
   "?autoplay=0&playsinline=1&rel=0&enablejsapi=1&origin=https%3A%2F%2Fcloudtv.store&widget_referrer=https%3A%2F%2Fcloudtv.store%2F"
 }

 @Composable private fun AppTvSurface(channelTitle:String,modifier:Modifier,close:()->Unit){
  val encodedTitle=remember(channelTitle){java.net.URLEncoder.encode(channelTitle,"UTF-8")}
  AndroidView(modifier=modifier,factory={ctx->
   // WebView may call onPageFinished again for provider iframe navigations.
   // Replaying the payload there destroys/reloads the iframe before it renders.
   WebView(ctx).apply{
    setBackgroundColor(android.graphics.Color.BLACK)
    setLayerType(View.LAYER_TYPE_HARDWARE,null)
    settings.javaScriptEnabled=true
    settings.domStorageEnabled=true
    settings.mediaPlaybackRequiresUserGesture=false
    // Keep provider playback in the visible player iframe. A second WebView
    // can cover the player surface and leave the native overlay showing no video.
    settings.javaScriptCanOpenWindowsAutomatically=false
    settings.setSupportMultipleWindows(false)
    settings.loadsImagesAutomatically=true
    settings.mixedContentMode=WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
    settings.cacheMode=WebSettings.LOAD_DEFAULT
    // Present as normal Chrome rather than Android's embedded WebView.
    settings.userAgentString=settings.userAgentString.replace("; wv","").replace("Version/4.0 ","")
    CookieManager.getInstance().setAcceptCookie(true)
    CookieManager.getInstance().setAcceptThirdPartyCookies(this,true)
    addJavascriptInterface(object {
     @JavascriptInterface fun enterPictureInPicture() {
      runOnUiThread { requestNativePictureInPicture() }
     }
    }, "CloudTvNative")
    webViewClient=object:WebViewClient(){
     override fun shouldOverrideUrlLoading(view:WebView?,request:WebResourceRequest?):Boolean{
      val scheme=request?.url?.scheme?.lowercase(Locale.ROOT).orEmpty()
      return scheme.isNotBlank()&&scheme !in setOf("http","https","about","blob","data","javascript")
     }
     override fun onRenderProcessGone(view:WebView?,detail:RenderProcessGoneDetail?):Boolean{return true}
    }
    webChromeClient=object:WebChromeClient(){
     override fun onShowCustomView(view:View?,callback:CustomViewCallback?){
      if(view==null)return
      if(customPlayerView!=null){callback?.onCustomViewHidden();return}
      customPlayerView=view;customPlayerCallback=callback;previousSystemUiVisibility=window.decorView.systemUiVisibility
      // Force landscape for fullscreen playback, even when the device auto-rotate setting is off.
      previousRequestedOrientation=requestedOrientation
      requestedOrientation=android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
      (window.decorView as? ViewGroup)?.addView(view,ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT))
      window.decorView.systemUiVisibility=View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
     }
     override fun onHideCustomView(){
      (customPlayerView?.parent as? ViewGroup)?.removeView(customPlayerView)
      customPlayerView=null;customPlayerCallback?.onCustomViewHidden();customPlayerCallback=null
      window.decorView.systemUiVisibility=previousSystemUiVisibility
      // Restore the orientation policy that was active before entering fullscreen.
      requestedOrientation=previousRequestedOrientation
     }
    }
    val tvHtml=ctx.assets.open("tv.html").bufferedReader().use{it.readText()}
    // The base URL is the site root so the untouched tv.html resolves channels2.json correctly.
    loadDataWithBaseURL("https://cloudtv.store/tv.html?channel=$encodedTitle",tvHtml,"text/html","UTF-8",null)
   }
  },onRelease={it.stopLoading();it.loadUrl("about:blank");it.destroy()})
 }

 @Composable private fun AppPlayerSurface(payload:String,modifier:Modifier,close:()->Unit,assetName:String="player.html",directUrl:String?=null){
  val encoded=remember(payload){android.util.Base64.encodeToString(payload.toByteArray(Charsets.UTF_8),android.util.Base64.NO_WRAP)}
  AndroidView(modifier=modifier,factory={ctx->
   // Deliver only after the page's player API is actually ready. Do not mark
   // the handoff complete until JavaScript confirms that CloudPlayer.open ran.
   // This prevents a transient WebView timing failure from leaving a blank player.
   var playerPayloadDelivered=false
   var playerPayloadInFlight=false
   var playerPayloadAttempts=0
   fun deliverPlayerPayload(target:WebView?){
    if(playerPayloadDelivered||playerPayloadInFlight||directUrl!=null||target==null)return
    playerPayloadInFlight=true
    val script="(function(){try{if(!window.CloudPlayer||typeof window.CloudPlayer.open!=='function')return false;var bin=atob('$encoded');var pct='';for(var i=0;i<bin.length;i++){pct+='%'+('0'+bin.charCodeAt(i).toString(16)).slice(-2)}var payload=JSON.parse(decodeURIComponent(pct));window.CloudPlayer.open(payload);return true;}catch(e){if(window.__CLOUD_TV_SHOW_ERROR)window.__CLOUD_TV_SHOW_ERROR('Native player handoff failed: '+String(e));return false;}})()"
    target.evaluateJavascript(script){result->
     playerPayloadInFlight=false
     if(result=="true"){
      playerPayloadDelivered=true
      android.util.Log.i("CloudTVPlayer","Native payload delivered to CloudPlayer successfully")
     }else{
      playerPayloadAttempts++
      if(playerPayloadAttempts<80){
       target.postDelayed({deliverPlayerPayload(target)},100)
      }else{
       android.util.Log.e("CloudTVPlayer","CloudPlayer API did not become ready; attempts="+playerPayloadAttempts)
       target.evaluateJavascript("if(window.__CLOUD_TV_SHOW_ERROR)window.__CLOUD_TV_SHOW_ERROR('Cloud TV could not initialise its player after waiting for the page scripts.');",null)
      }
     }
    }
   }
   WebView(ctx).apply{
    activePlayerWebView=this
    setBackgroundColor(android.graphics.Color.BLACK)
    setLayerType(View.LAYER_TYPE_HARDWARE,null)
    settings.javaScriptEnabled=true
    settings.domStorageEnabled=true
    settings.mediaPlaybackRequiresUserGesture=false
    // The existing player.html embeds MEGA/TurboEmbed/YouTube providers.
    // Those providers may open their actual player in a user-initiated window.
    // onCreateWindow below rejects non-user-initiated popups for this surface.
    val playbackAdSurface=assetName=="player.html"||assetName=="live-player.html"
    val providerSurface=directUrl!=null
    settings.javaScriptCanOpenWindowsAutomatically=true
    settings.setSupportMultipleWindows(true)
    settings.loadsImagesAutomatically=true
    settings.mixedContentMode=WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
    settings.cacheMode=WebSettings.LOAD_DEFAULT
    settings.userAgentString=settings.userAgentString.replace("; wv","").replace("Version/4.0 ","")
    CookieManager.getInstance().setAcceptCookie(true)
    CookieManager.getInstance().setAcceptThirdPartyCookies(this,true)
    addJavascriptInterface(object{
     @JavascriptInterface fun closePlayer(){runOnUiThread{close()}}
     @JavascriptInterface fun enterPictureInPicture(){runOnUiThread{requestNativePictureInPicture()}}
     @JavascriptInterface fun preparePictureInPicture(){
      pendingPictureInPictureFromVideo=true
      runOnUiThread{
       window.decorView.postDelayed({
        if(pendingPictureInPictureFromVideo&&customPlayerView==null){
         pendingPictureInPictureFromVideo=false
         requestNativePictureInPicture()
        }
       },1200)
      }
     }
     @JavascriptInterface fun cancelPictureInPicturePreparation(){
      pendingPictureInPictureFromVideo=false
      runOnUiThread{requestNativePictureInPicture()}
     }
    },"CloudTvNative")
    val providerMainWebView=this
    webViewClient=object:WebViewClient(){
     override fun onPageCommitVisible(view:WebView?,pageUrl:String?){deliverPlayerPayload(view)}
     override fun onPageFinished(view:WebView?,pageUrl:String?){deliverPlayerPayload(view)}
     override fun shouldOverrideUrlLoading(view:WebView?,request:WebResourceRequest?):Boolean{
      val target=request?.url
      val scheme=target?.scheme?.lowercase(Locale.ROOT).orEmpty()
      val blockedScheme=scheme.isNotBlank()&&scheme !in setOf("http","https","about","blob","data","javascript")
      if(blockedScheme){
       android.util.Log.w("CloudTVPlayer","Blocked unsupported player scheme: "+scheme)
       return true
      }
      // A click inside a cross-origin ad iframe cannot bubble to player.html.
      // When an iframe initiates a real user-gesture navigation during playback,
      // hand that destination to Android's external browser instead of trapping
      // it inside the embedded frame. Ordinary iframe resources and script
      // redirects have no user gesture and remain untouched.
      if(playbackAdSurface&&Build.VERSION.SDK_INT>=24&&request?.isForMainFrame==false&&request.hasGesture()&&target!=null&&scheme in setOf("http","https")){
       val host=target.host?.lowercase(Locale.ROOT).orEmpty()
       if(host.isNotBlank()&&host!="cloudtv.store"&&!host.endsWith(".cloudtv.store")){
        android.util.Log.i("CloudTVPlayer","Opening user-clicked playback iframe destination externally: "+host)
        view?.evaluateJavascript("window.__cloudTvSuppressPlaybackAds&&window.__cloudTvSuppressPlaybackAds()",null)
        runOnUiThread{
         runCatching{
          startActivity(Intent(Intent.ACTION_VIEW,target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
          android.widget.Toast.makeText(this@MainActivity,"Ad opened in your browser. Return to Cloud TV to continue watching.",android.widget.Toast.LENGTH_LONG).show()
         }.onFailure{
          android.widget.Toast.makeText(this@MainActivity,"Could not open this link. Your player remains open.",android.widget.Toast.LENGTH_LONG).show()
         }
        }
        return true
       }
      }
      // Provider playback remains inside iframes. A top-level navigation away
      // from the Cloud TV player shell is an ad/pop-up redirect, not the stream.
      // Send it to the device browser while preserving the active player WebView.
      if(request?.isForMainFrame==true&&target!=null&&scheme in setOf("http","https")){
       val host=target.host?.lowercase(Locale.ROOT).orEmpty()
       if(host!="cloudtv.store"&&!host.endsWith(".cloudtv.store")){
        android.util.Log.i("CloudTVPlayer","Redirecting top-level pop-up to device browser: "+host)
        runOnUiThread{
         runCatching{
          startActivity(Intent(Intent.ACTION_VIEW,target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
          android.widget.Toast.makeText(this@MainActivity,"This link opened in your browser. Press Back to return to Cloud TV and continue watching.",android.widget.Toast.LENGTH_LONG).show()
         }.onFailure{
          android.widget.Toast.makeText(this@MainActivity,"Could not open this pop-up. Your Cloud TV player remains open.",android.widget.Toast.LENGTH_LONG).show()
         }
        }
        return true
       }
      }
      return false
     }
     override fun onReceivedError(view:WebView?,request:WebResourceRequest?,error:WebResourceError?){
      if(request?.isForMainFrame==true)android.util.Log.e("CloudTVPlayer","Main-frame load failed: "+request.url+" code="+error?.errorCode+" description="+error?.description)
     }
     override fun onReceivedHttpError(view:WebView?,request:WebResourceRequest?,response:WebResourceResponse?){
      if(request?.isForMainFrame==true||(response?.statusCode ?: 0) in 400..599)android.util.Log.e("CloudTVPlayer","HTTP "+response?.statusCode+" "+request?.url)
     }
     override fun onReceivedSslError(view:WebView?,handler:android.webkit.SslErrorHandler?,error:android.net.http.SslError?){
      android.util.Log.e("CloudTVPlayer","SSL error: "+error)
      handler?.cancel()
     }
     override fun onRenderProcessGone(view:WebView?,detail:RenderProcessGoneDetail?):Boolean{
      android.util.Log.e("CloudTVPlayer","WebView renderer terminated; didCrash="+detail?.didCrash())
      return true
     }
    }
    val mainPlayerWebView=this
    var providerPopup:WebView?=null
    webChromeClient=object:WebChromeClient(){
     override fun onConsoleMessage(message:ConsoleMessage?):Boolean{
      android.util.Log.e("CloudTVPlayer","JS ${message?.messageLevel()}: ${message?.message()} @ ${message?.sourceId()}:${message?.lineNumber()}")
      return true
     }
     // Some movie providers launch the actual stream with window.open/target=_blank.
     // WebView does not display that window automatically. Attach it over the player
     // surface instead of silently discarding it or creating an unattached popup.
     override fun onCreateWindow(view:WebView?,isDialog:Boolean,isUserGesture:Boolean,resultMsg:android.os.Message?):Boolean{
      // Never place provider/ad popups over the video WebView. Keep the original
      // player alive and hand popup destinations to the device's browser instead.
      val popup=WebView(ctx)
      var sentToBrowser=false
      fun openPopupInBrowser(rawUrl:String?):Boolean{
       val value=rawUrl?.takeIf{it.isNotBlank()}?:return false
       val uri=runCatching{Uri.parse(value)}.getOrNull()?:return false
       val scheme=uri.scheme?.lowercase(Locale.ROOT).orEmpty()
       if(scheme!="http"&&scheme!="https")return false
       if(sentToBrowser)return true
       sentToBrowser=true
       mainPlayerWebView.evaluateJavascript("window.__cloudTvSuppressPlaybackAds&&window.__cloudTvSuppressPlaybackAds()",null)
       runOnUiThread{
        runCatching{
         startActivity(Intent(Intent.ACTION_VIEW,uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
         android.widget.Toast.makeText(this@MainActivity,"A pop-up opened in your browser. Return to Cloud TV to continue watching.",android.widget.Toast.LENGTH_LONG).show()
        }.onFailure{
         android.widget.Toast.makeText(this@MainActivity,"Could not open the pop-up. Your Cloud TV player is still open.",android.widget.Toast.LENGTH_LONG).show()
        }
       }
       popup.post{runCatching{popup.stopLoading();popup.destroy()}}
       return true
      }
      popup.setBackgroundColor(android.graphics.Color.BLACK)
      popup.settings.javaScriptEnabled=true
      popup.settings.domStorageEnabled=true
      popup.settings.javaScriptCanOpenWindowsAutomatically=true
      popup.settings.setSupportMultipleWindows(true)
      popup.settings.mediaPlaybackRequiresUserGesture=false
      popup.settings.mixedContentMode=WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
      popup.settings.userAgentString=mainPlayerWebView.settings.userAgentString
      CookieManager.getInstance().setAcceptCookie(true)
      CookieManager.getInstance().setAcceptThirdPartyCookies(popup,true)
      popup.webViewClient=object:WebViewClient(){
       override fun shouldOverrideUrlLoading(window:WebView?,request:WebResourceRequest?):Boolean{
        return openPopupInBrowser(request?.url?.toString())
       }
       override fun onPageStarted(window:WebView?,url:String?,favicon:android.graphics.Bitmap?){
        if(openPopupInBrowser(url))window?.stopLoading()
       }
      }
      popup.webChromeClient=object:WebChromeClient(){
       override fun onCloseWindow(window:WebView?){
        window?.stopLoading()
        window?.destroy()
       }
      }
      val transport=resultMsg?.obj as? WebView.WebViewTransport ?: run{popup.destroy();return false}
      transport.webView=popup
      resultMsg.sendToTarget()
      return true
     }
     override fun onShowCustomView(view:View?,callback:CustomViewCallback?){
      if(view==null)return
      if(customPlayerView!=null){callback?.onCustomViewHidden();return}
      customPlayerView=view;customPlayerCallback=callback;previousSystemUiVisibility=window.decorView.systemUiVisibility
      // Force landscape for fullscreen playback, even when the device auto-rotate setting is off.
      previousRequestedOrientation=requestedOrientation
      requestedOrientation=android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
      (window.decorView as? ViewGroup)?.addView(view,ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT))
      window.decorView.systemUiVisibility=View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
      // Promote the actual HTML video into Android's fullscreen surface before PiP.
      if(pendingPictureInPictureFromVideo){
       pendingPictureInPictureFromVideo=false
       window.decorView.post{enterNativePictureInPicture(customPlayerView?:view)}
      }
     }
     override fun onHideCustomView(){
      (customPlayerView?.parent as? ViewGroup)?.removeView(customPlayerView)
      customPlayerView=null;customPlayerCallback?.onCustomViewHidden();customPlayerCallback=null
      window.decorView.systemUiVisibility=previousSystemUiVisibility
      // Restore the orientation policy that was active before entering fullscreen.
      requestedOrientation=previousRequestedOrientation
     }
    }
    if(directUrl!=null){
     android.util.Log.i("CloudTVPlayer","Opening provider in full-screen iframe: "+runCatching{Uri.parse(directUrl).host}.getOrNull())
     // Give embedded providers a real HTTPS parent origin and an explicit referrer.
     // YouTube error 153 occurs when its embedded player cannot identify the client.
     loadDataWithBaseURL("https://cloudtv.store/",providerEmbedHtml(directUrl),"text/html","UTF-8",null)
    }else{
     val playerHtml=prepareEmbeddedPlayerHtml(ctx,assetName)
     loadDataWithBaseURL("https://cloudtv.store/movies.html",playerHtml,"text/html","UTF-8",null)
    }
   }
  },onRelease={
   if(activePlayerWebView===it)activePlayerWebView=null
   it.stopLoading();it.loadUrl("about:blank");it.destroy()
  })
 }
 @Composable private fun TrailerOverlay(id:String,close:()->Unit){
  val videoUrl=if(id.startsWith("http",true))id else "https://www.youtube.com/watch?v=$id"
  val payload=remember(videoUrl){JSONObject().put("mode","movie").put("index",0).put("list",JSONArray().put(JSONObject().put("title","Official Trailer").put("video",videoUrl))).put("item",JSONObject().put("title","Official Trailer").put("video",videoUrl)).toString()}
  Column(Modifier.fillMaxSize().background(Color.Black)){
   Row(Modifier.fillMaxWidth().background(Color(0xFF0B1220)).padding(8.dp),verticalAlignment=Alignment.CenterVertically){
    Text("CLOUD TV PLAYER",Modifier.weight(1f),color=cyan,fontWeight=FontWeight.Bold,fontSize=10.sp)
    IconButton(onClick=close){Icon(Icons.Default.Close,null,tint=Color.White)}
   }
   AppPlayerSurface(payload,Modifier.fillMaxWidth().weight(1f),close,"player.html")
  }
 }

}
