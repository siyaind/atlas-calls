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

class AtlasApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        val prefs = getSharedPreferences("installation", MODE_PRIVATE)
        device = prefs.getString("id",null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString("id",it).commit()
        }
    }
}
private lateinit var device: String

suspend fun request(path: String, body: JSONObject? = null, token: String = ""): JSONObject =
    withContext(Dispatchers.IO) {
        require(path.startsWith("/") && !path.startsWith("//"))
        val http = URL("http://127.0.0.1:8787$path").openConnection() as HttpURLConnection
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
    var scanConfirmed by mutableStateOf(false)
    var scanText by mutableStateOf("")
    var scanUri by mutableStateOf<Uri?>(null)
    var query by mutableStateOf("")
    fun go(route:String,asset:Asset=this.asset) {
        if(history.last()!=Destination(route,asset)) history.add(Destination(route,asset))
    }
    fun tab(route:String) {
        history[0] = Destination(route,Solana)
        while(history.size>1)history.removeAt(history.lastIndex)
    }
    fun back(){ if(canBack)history.removeAt(history.lastIndex) }
    fun search(){query="";go("search")}
    fun scan(text:String="",uri:Uri?=null,pdf:Boolean=false){scanConfirmed=false;scanPdf=pdf;scanText=text;scanUri=uri;go("scan")}
    fun message(text:String){Toast.makeText(activity,text,Toast.LENGTH_SHORT).show()}
    suspend fun api(path:String,body:JSONObject?=null)=request(path,body,wallet.session)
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
