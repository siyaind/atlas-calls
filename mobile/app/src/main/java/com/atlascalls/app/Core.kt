package com.atlascalls.app

import android.app.Application
import android.net.Uri
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import org.json.*
import java.net.*
import java.util.*

val serviceBase = if(BuildConfig.DEBUG) "http://127.0.0.1:8787" else "https://atlascalls.xyz/api"

class AtlasApplication : Application(), coil.ImageLoaderFactory {
    // Redirects must not extend the approved asset hosts. Coil keeps a shared memory and disk cache.
    override fun newImageLoader(): coil.ImageLoader = coil.ImageLoader.Builder(this)
        .okHttpClient(okhttp3.OkHttpClient.Builder().followRedirects(false).build())
        .build()

    override fun onCreate() {
        super.onCreate()
        NoticeSync.restore(this)
        if(!preferences(this).contains("since"))preferences(this).edit().putLong("since",System.currentTimeMillis()).apply()
        val prefs = getSharedPreferences("installation", MODE_PRIVATE)
        device = prefs.getString("id",null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString("id",it).commit()
        }
    }
}
private lateinit var device: String
private class SessionExpired:Exception("Wallet session expired · Reconnect")

suspend fun request(path: String, body: JSONObject? = null, token: String = ""): JSONObject =
    withContext(Dispatchers.IO) {
        require(path.startsWith("/") && !path.startsWith("//"))
        val http = URL("$serviceBase$path").openConnection() as HttpURLConnection
        try {
            http.connectTimeout = 4500
            http.readTimeout = 50000
            http.instanceFollowRedirects = false
            http.setRequestProperty("X-Atlas-Device",device)
            if (token.isNotBlank()) http.setRequestProperty("Authorization","Bearer $token")
            if (body!=null) {
                http.requestMethod = "POST"
                http.doOutput = true
                http.setRequestProperty("Content-Type","application/json")
                http.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val ok = http.responseCode in 200..299
            val raw = (if(ok) http.inputStream else http.errorStream)?.bufferedReader()?.use { it.readText() }
            val json = raw?.let { JSONObject(it) } ?: error("Service unavailable")
            if(http.responseCode==401&&token.isNotBlank()&&json.optString("error").contains("session expired",true)) throw SessionExpired()
            if(!ok) error(json.optString("error","Request failed"))
            json
        } catch(e: java.io.IOException) { error("Connection unavailable") }
        finally { http.disconnect() }
    }

data class Asset(val id:String, val symbol:String, val name:String, val network:String="", val address:String="", val image:String="", val type:String="coin") {
    fun json():JSONObject=JSONObject().put("id",id).put("symbol",symbol).put("name",name).put("network",network).put("address",address).put("image",image).put("type",type)
    companion object {
        fun from(o:JSONObject):Asset {
            fun s(k:String) = o.optString(k).takeUnless { it=="null" }.orEmpty()
            return Asset(s("id"),s("symbol").uppercase(),s("name"),s("network"),s("address"),s("image"),s("type").ifBlank{"coin"})
        }
    }
}
val Solana = Asset("solana","SOL","Solana")
data class Destination(val route:String,val asset:Asset)
class Atlas(val activity:ComponentActivity) {
    val wallet = Wallet(activity)
    private val history = mutableStateListOf(Destination("today",Solana))
    val asset get()=history.last().asset
    val route get()=history.last().route
    val canBack get()=history.size>1
    var scanPdf by mutableStateOf(false)
    var scanText by mutableStateOf("")
    var scanUri by mutableStateOf<Uri?>(null)
    var alertPage by mutableIntStateOf(0)
    var focusedCallId by mutableStateOf("")
    var draftCallAsset by mutableStateOf<Asset?>(null)
    var openWatchlist by mutableStateOf(false)
    var trackerRequest by mutableIntStateOf(0)
    internal val discoveryState=DiscoveryState()
    var swapReminderId by mutableStateOf("")
    var hideBalances by mutableStateOf(activity.getSharedPreferences("appearance",0).getBoolean("hide",false))
    var swapOrders=false
    var trackerAddress=""
    var trackerSelection=""
    var widgetId by mutableIntStateOf(-1)
    var tradesFirst=false
    fun trackWallet(address:String=""){tradesFirst=false;trackerAddress=address;trackerSelection="";go("tracker")}
    var query by mutableStateOf("")
    fun go(route:String,asset:Asset=this.asset) {
        if(history.last()!=Destination(route,asset)) history.add(Destination(route,asset))
    }
    fun tab(route:String) {
        focusedCallId=""
        if(route=="alerts")alertPage=0
        history[0] = Destination(route,Solana)
        while(history.size>1)history.removeAt(history.lastIndex)
    }
    fun back(){ if(canBack)history.removeAt(history.lastIndex) }
    var discoveryMode by mutableStateOf("search")
    var discoverySignals by mutableStateOf<String?>(null)
    var discoveryFilters by mutableStateOf<Map<String,String>>(emptyMap())
    var analysisTab by mutableStateOf("pulse")
    fun analysis(asset:Asset,tab:String){analysisTab=tab;go("intelligence",asset)}
    fun megafilter(mode:String="coins"){query="";discoverySignals=null;discoveryMode=mode;discoveryFilters=emptyMap();go("search")}
    fun search(){query="";discoverySignals=null;discoveryMode="search";discoveryFilters=emptyMap();go("search")}
    fun scan(text:String="",uri:Uri?=null,pdf:Boolean=false){
        discoveryState.scan=null
        scanPdf=pdf;scanText=text;scanUri=uri;go("scan")
    }
    fun message(text:String){Toast.makeText(activity,text,Toast.LENGTH_SHORT).show()}
    fun store(out:android.os.Bundle){
        out.putString("routes",JSONArray(history.takeLast(12).map{it.asset.json().put("route",it.route)}).toString())
        out.putInt("alertsTab",alertPage)
        out.putString("query",query.take(500))
        out.putString("mode",discoveryMode)
        out.putString("analysis",analysisTab)
    }
    fun restore(b:android.os.Bundle){
        val entries=JSONArray(b.getString("routes","[]")).objects().map{Destination(it.getString("route"),Asset.from(it))}
        if(entries.isNotEmpty()){history.clear();history.addAll(entries)}
        alertPage=b.getInt("alertsTab")
        query=b.getString("query","")
        discoveryMode=b.getString("mode","search")
        analysisTab=b.getString("analysis","pulse")
    }
    suspend fun api(path:String,body:JSONObject?=null):JSONObject{
        val sent=wallet.session
        return try{request(path,body,sent)}catch(e:SessionExpired){
            withContext(Dispatchers.Main.immediate){
                if(wallet.session==sent){wallet.expire();message("Wallet session expired · Reconnect")}
            }
            if(body==null && path.substringBefore('?') in setOf("/today","/search","/research","/markets","/rwa","/rwa/history"))request(path) else throw e
        }
    }
}

fun enc(value:String):String = Uri.encode(value)
fun JSONArray.objects():List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
fun usd(value:Double):String {
    if(!value.isFinite()) return "—"
    val precision=when { value==0.0 || kotlin.math.abs(value)>=1->2; kotlin.math.abs(value)>=0.001->5; else->10 }
    if(value!=0.0 && kotlin.math.abs(value)<1e-10) return "$"+String.format(Locale.US,"%.3g",value)
    val numeric=String.format(Locale.US,"%,."+precision+"f",kotlin.math.abs(value))
    return (if(value<0)"−" else "")+"$"+ if(precision>2)numeric.trimEnd('0').trimEnd('.') else numeric
}
fun pct(value:Double):String = if(value.isFinite())String.format(Locale.US,"%+.2f%%",value) else "—"
fun money(n:Double):String {
    if(!n.isFinite())return "—"
    val factor=when{n>=1e12->1e12 to "T";n>=1e9->1e9 to "B";n>=1e6->1e6 to "M";n>=1e4->1e3 to "K";else->return usd(n)}
    return usd(n/factor.first)+factor.second
}
