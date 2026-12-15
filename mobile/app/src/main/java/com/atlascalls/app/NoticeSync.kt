package com.atlascalls.app

import android.appwidget.AppWidgetManager
import android.content.*
import androidx.work.*
import com.google.android.gms.tasks.Tasks
import com.google.firebase.*
import com.google.firebase.messaging.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.*
import org.json.*
import java.time.*
import java.util.concurrent.TimeUnit

internal data class Threshold(val label:String,val initial:Double,val min:Double,val max:Double)
internal val thresholds=linkedMapOf(
 "walletMin" to Threshold("Wallet trade · USD",100.0,0.0,1e12),
 "fundingDelta" to Threshold("Funding change · pp",0.01,0.000001,100.0),
 "oiDelta" to Threshold("Open interest · 1h %",5.0,0.01,100000.0),
 "valueDelta" to Threshold("Portfolio move · %",3.0,0.01,100000.0))
internal fun SharedPreferences.threshold(k:String)=getString(k,null)?.toDoubleOrNull()?:thresholds.getValue(k).initial
internal fun SharedPreferences.pushOn()=getBoolean("enabled",true)&&getBoolean("push",false)
internal fun refreshInbox(c:Context,wake:Boolean=false){
    val job=OneTimeWorkRequestBuilder<PriceAlertWorker>().setInputData(workDataOf("wake" to wake))
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
    WorkManager.getInstance(c).enqueueUniqueWork("atlas-sync-$wake",if(wake)ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE,job)
}
class AtlasMessaging:FirebaseMessagingService(){
    override fun onMessageReceived(message:RemoteMessage){
        if(message.data["type"]=="atlas.sync"&&preferences(this).pushOn()){
            preferences(this).edit().putLong("lastPush",System.currentTimeMillis()).apply()
            refreshInbox(this,true)
        }
    }
    override fun onNewToken(token:String){if(preferences(this).pushOn())refreshInbox(this)}
    override fun onDeletedMessages(){if(preferences(this).pushOn())refreshInbox(this,true)}
}
internal object NoticeSync{
    private val mutex=Mutex()
    fun restore(c:Context){
        val p=preferences(c)
        if(!p.pushOn())return
        runCatching{
            val config=JSONObject(p.getString("firebase",null)?:return)
            if(FirebaseApp.getApps(c).none{it.name==FirebaseApp.DEFAULT_APP_NAME})
                FirebaseApp.initializeApp(c,FirebaseOptions.Builder().setApplicationId(config.getString("appId"))
                    .setProjectId(config.getString("projectId")).setGcmSenderId(config.getString("senderId"))
                    .setApiKey(config.getString("apiKey")).build())
        }
    }
    private suspend fun token(c:Context):String?{
        val p=preferences(c)
        if(!p.pushOn())return null
        val config=request("/notifications/config")
        if(!config.optBoolean("enabled"))return null
        p.edit().putString("firebase",config.toString()).apply()
        restore(c)
        return Tasks.await(FirebaseMessaging.getInstance().token,10,TimeUnit.SECONDS)
    }
    suspend fun check(c:Context,wake:Boolean=false)=withContext(Dispatchers.IO){
        mutex.withLock{
            val p=preferences(c)
            if(wake){
                if(p.pushOn())Inbox.accept(c,request("/notifications/inbox",JSONObject()).list("events"))
                return@withLock
            }
            val options=JSONObject()
            topics.keys.forEach{options.put(it,it!="liquidation"&&p.mode(it)!="Off")}
            thresholds.keys.forEach{options.put(it,p.threshold(it))}
            val key=attempt{token(c)}
            if(!p.pushOn()&&p.getBoolean("registered",false)){
                if(attempt{request("/notifications/unregister",JSONObject())}!=null)p.edit().putBoolean("registered",false).apply()
            }
            val result=attempt{request("/notifications/check",JSONObject().put("preferences",options).put("pushToken",key))}
            val missing=mutableListOf<String>()
            if(result!=null){
                Inbox.accept(c,result.list("events"))
                val issues=result.optJSONArray("missing")?:JSONArray()
                for(i in 0 until issues.length())missing+=issues.getString(i)
            }else{
                val price=attempt{request("/alerts/evaluate",JSONObject())}
                val other=attempt{request("/notices",JSONObject())}
                price?.let{markEvents(c,it.list("events"),false)}
                other?.let{markEvents(c,it.list("events"),false)}
                if(price==null&&other==null)missing+="connection" else missing+="extended alerts"
            }
            if(result!=null)p.edit().putBoolean("registered",result.optBoolean("registered")).apply()
            val now=LocalDateTime.now()
            for(k in listOf("morning","evening")){
                val id=k+now.toLocalDate()
                val hour=p.getInt(k+"Hour",if(k=="morning")8 else 19)
                if(p.mode(k)=="Off"||now.hour !in hour..hour+3||p.getString("last$k","")==id)continue
                val brief=attempt{
                    if(k=="morning"){
                        val values=request("/watchlist").list("items").mapNotNull{r->
                            r.num("priceUsd")?.let{r.asset()?.symbol+" "+usd(it)}
                        }
                        if(values.isEmpty())return@attempt null
                        notice(id,k,"Watchlist · ${values.size} priced",values.take(5).joinToString(" · "))
                    }else{
                        val d=request("/portfolio?widget=true")
                        if(d.list("positions").isEmpty()||d.optInt("unpriced")>0||d.text("warning").isNotEmpty())return@attempt null
                        notice(id,k,"Portfolio close",usd(d.getDouble("totalUsd"))+" · ${d.list("positions").size} positions")
                    }
                }
                if(brief!=null){Inbox.accept(c,listOf(brief));p.edit().putString("last$k",id).apply()}
                else missing+=k
            }
            if(p.mode("calendar")!="Off"&&attempt{calendar(c,p)}!=true)missing+="calendar"
            Inbox.flush(c)
            val time=System.currentTimeMillis()
            val editor=p.edit().putLong("attempted",time)
            if(result!=null){
                if(missing.isEmpty())editor.putLong("lastComplete",time)
                for(k in listOf("price","whale","order","rwa","news","wallet","levels","funding","interest","portfolio")){
                    val group=when(k){
                        "funding","interest"->"derivatives"
                        "whale","order","rwa"->"rules"
                        else->k
                    }
                    if(options.optBoolean(k)&&k !in missing&&group !in missing)editor.putLong("success.$k",time)
                }
            }
            editor.putString("missing",missing.distinct().joinToString()).apply()
            if("connection" in missing)error("Connection unavailable")
        }
    }
    private suspend fun calendar(c:Context,p:SharedPreferences):Boolean{
        val now=System.currentTimeMillis()
        val ids=AppWidgetManager.getInstance(c).getAppWidgetIds(ComponentName(c,WidgetKind.Events.provider))
        var complete=true
        val items=ids.flatMap{
            val d=Widgets.data(c,it)
            if(d==null||Widgets.failed(c,it)||now-d.optLong("at") !in 0L..86400000L){
                complete=false
                emptyList()
            }else{
                if(d.text("note").contains("unavailable",true)||d.text("note").contains("Stale",true))complete=false
                d.list("items")
            }
        }
        val data=if(ids.isEmpty()){
            var saved=JSONObject(p.getString("calendarData","{}")!!)
            if(now-saved.optLong("at")>21600000){
                saved=calendarFeed(JSONObject())
                p.edit().putString("calendarData",saved.toString()).apply()
            }
            if(saved.text("note").contains("unavailable",true))complete=false
            saved.list("items")
        }else items

        val lead=p.getInt("lead",60)*60000L
        Inbox.accept(c,data.mapNotNull{r->
            val at=r.optLong("event")
            if(!calendarAlertDue(r,now,lead))return@mapNotNull null
            notice("event:$at"+r.text("dateOnly")+r.text("title"),"calendar",r.text("title"),absoluteEventHint(r))
                .put("url",r.text("link")).put("asset",r.optJSONObject("asset"))
        })
        return complete
    }
}
