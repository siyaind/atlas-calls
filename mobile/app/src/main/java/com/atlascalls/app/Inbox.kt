package com.atlascalls.app

import android.annotation.SuppressLint
import android.app.*
import android.content.*
import android.net.Uri
import org.json.*
import java.time.*

internal val topics=linkedMapOf(
 "price" to "Price targets","levels" to "Support & resistance","news" to "Watchlist news",
 "wallet" to "Tracked wallets","whale" to "Whale trades","portfolio" to "Portfolio value",
 "funding" to "Funding rates","interest" to "Open interest","liquidation" to "Liquidations",
 "rwa" to "RWA premiums","order" to "Swap reminders","call" to "Call reviews",
 "matches" to "New matches widget","calendar" to "Economic calendar","morning" to "Watchlist briefing",
 "evening" to "Portfolio close")
internal fun preferences(c:Context)=c.getSharedPreferences("notification_center",Context.MODE_PRIVATE)
internal fun SharedPreferences.mode(k:String)=getString(k,if(k in setOf("price","whale","order","rwa","call"))"Alert" else "Off")!!
internal fun quiet(hour:Int,start:Int,end:Int)=if(start>end)hour>=start||hour<end else hour in start until end
internal fun SharedPreferences.silentAt(hour:Int)=getBoolean("quiet",false)&&quiet(hour,getInt("start",22),getInt("end",7))
internal fun notice(id:String,kind:String,title:String,body:String)=JSONObject().put("id",id).put("kind",kind)
    .put("title",title).put("body",body).put("at",System.currentTimeMillis())
internal fun JSONObject.masked(hide:Boolean):JSONObject{
    if(!hide||text("kind") !in setOf("portfolio","wallet","evening"))return this
    return JSONObject(toString()).put("title",topics[text("kind")]).put("body","Balances hidden")
}
internal object Inbox{
    const val OPEN="com.atlascalls.app.NOTICE"
    fun rows(c:Context)=JSONArray(preferences(c).getString("rows","[]")).objects()
    private fun save(p:SharedPreferences,rows:List<JSONObject>,seen:List<String>){
        p.edit().putString("rows",JSONArray(rows.take(150)).toString())
            .putString("seen",JSONArray(seen.take(1200)).toString()).apply()
    }
    @Synchronized fun accept(c:Context,incoming:List<JSONObject>,foreground:Boolean=false){
        val p=preferences(c)
        val existing=rows(c)
        val past=JSONArray(p.getString("seen","[]"))
        val seen=(0 until past.length()).map{past.getString(it)}.toMutableSet()
        seen.addAll(existing.map{it.text("id")})
        val legacy=c.getSharedPreferences("atlas_price_checks",0).getStringSet("seen",emptySet()).orEmpty()
        val now=System.currentTimeMillis()
        val start=p.getLong("since",now)
        if(!p.contains("since"))p.edit().putLong("since",now).apply()
        val hour=LocalTime.now().hour
        val accepted=mutableListOf<JSONObject>()
        val added=mutableListOf<String>()
        val show=mutableListOf<JSONObject>()
        for(row in incoming.sortedByDescending{it.optLong("at")}){
            val id=row.text("id")
            if(id.isBlank()||!seen.add(id))continue
            added+=id
            val kind=row.text("kind")
            if(kind !in topics||p.mode(kind)=="Off")continue
            val old=id in legacy||row.optLong("at")<start-60000||row.optLong("at")<now-86400000L
            row.put("read",old)
            accepted+=row
            if(old||foreground||!p.getBoolean("enabled",true))continue
            when{
                p.mode(kind)=="Digest"->row.put("queue","daily")
                p.silentAt(hour)->row.put("queue","quiet")
                else->show+=row
            }
        }
        if(added.isNotEmpty())save(p,(accepted+existing).sortedByDescending{it.optLong("at")},(added+seen).distinct())
        if(show.size>3)summary(c,show) else show.forEach{post(c,it)}
    }
    @Synchronized fun flush(c:Context,now:LocalDateTime=LocalDateTime.now()){
        val p=preferences(c)
        if(p.silentAt(now.hour)||!p.getBoolean("enabled",true))return
        val data=rows(c)
        val today=now.toLocalDate().toString()
        val daily=now.hour>=p.getInt("digestHour",8)&&p.getString("lastDigest","")!=today
        val due=data.filter{!it.optBoolean("read")&&p.mode(it.text("kind"))!="Off"&&
            (it.text("queue")=="quiet"||daily&&it.text("queue")=="daily")}
        if(due.isEmpty())return
        if(due.any{it.text("queue")=="daily"})p.edit().putString("lastDigest",today).apply()
        due.forEach{it.remove("queue")}
        p.edit().putString("rows",JSONArray(data).toString()).apply()
        summary(c,due)
    }
    private fun summary(c:Context,data:List<JSONObject>)=post(c,notice("digest","digest","Atlas · ${data.size} "+if(data.size==1)"update" else "updates",
        data.take(4).joinToString("\n"){it.masked(c.getSharedPreferences("appearance",0).getBoolean("hide",false)).text("title")}))
    @SuppressLint("MissingPermission")
    private fun post(c:Context,incoming:JSONObject){
        val row=incoming.masked(c.getSharedPreferences("appearance",0).getBoolean("hide",false))
        val m=c.getSystemService(NotificationManager::class.java)
        if(!m.areNotificationsEnabled())return
        val k=row.text("kind")
        val channel=when(k){"price"->"atlas_price_rules";"call"->"paper_reviews";else->"atlas_$k"}
        m.createNotificationChannel(NotificationChannel(channel,topics[k]?:"Digests",NotificationManager.IMPORTANCE_DEFAULT))
        val id=row.text("id")
        val i=Intent(c,MainActivity::class.java).setAction(OPEN).setData(Uri.Builder().scheme("atlas-notice").authority("open").appendPath(id).build())
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val tap=PendingIntent.getActivity(c,0,i,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n=Notification.Builder(c,channel).setSmallIcon(android.R.drawable.ic_dialog_info)
            .setSubText(if(k in setOf("price","whale","levels","news","wallet","interest","funding","portfolio","morning","evening","matches","call"))"Data by CoinGecko API" else null)
            .setContentTitle(row.text("title")).setContentText(row.text("body")).setStyle(Notification.BigTextStyle().bigText(row.text("body")))
            .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true).setContentIntent(tap).setWhen(row.optLong("at")).build()
        try{m.notify(id,1,n)}catch(_:SecurityException){}
    }
    @Synchronized fun update(c:Context,id:String?=null,remove:Boolean=false){
        val m=c.getSystemService(NotificationManager::class.java)
        val data=rows(c).filter{
            if(id!=null&&it.text("id")!=id)true else{
                m.cancel(it.text("id"),1)
                it.put("read",true).remove("queue")
                !remove
            }
        }
        if(id==null||data.none{!it.optBoolean("read")})m.cancel("digest",1)
        preferences(c).edit().putString("rows",JSONArray(data).toString()).apply()
    }
    fun open(app:Atlas,id:String,fromSystem:Boolean=false){
        val r=rows(app.activity).find{it.text("id")==id}?:return app.tab("alerts")
        update(app.activity,id)
        val a=r.asset()
        when(val k=r.text("kind")){
            "wallet"->{app.trackerSelection=r.text("wallet");app.trackerAddress="";app.tradesFirst=true;app.trackerRequest++;app.go("tracker")}
            "portfolio","evening"->app.go("portfolio")
            "morning"->{app.openWatchlist=true;app.tab("markets")}
            "order"->{app.swapOrders=true;app.swapReminderId=r.text("orderId");app.go("swap")}
            "call"->{
                app.tab("calls")
                app.focusedCallId=r.text("callId").ifBlank{r.text("id").removePrefix("review:")}
            }
            "news","calendar"->{
                val url=Uri.parse(r.text("url"))
                if(!fromSystem&&url.scheme=="https"&&!url.host.isNullOrBlank()){
                    runCatching{app.activity.startActivity(Intent(Intent.ACTION_VIEW,url))}.onFailure{app.message("Link unavailable")}
                }else if(a!=null)app.go("asset",a) else app.tab("alerts")
            }
            else->if(a!=null)when(k){
                "whale"->app.analysis(a,"whales")
                "funding","interest"->app.analysis(a,"perps")
                "liquidation"->app.analysis(a,"heat")
                "rwa"->app.go("rwa",a)
                else->app.go("asset",a)
            }else app.tab("alerts")
        }
    }
}
