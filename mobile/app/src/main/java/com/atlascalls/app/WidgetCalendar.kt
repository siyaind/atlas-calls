package com.atlascalls.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val bls="https://www.bls.gov/schedule/news_release/bls.ics"
private const val fed="https://www.federalreserve.gov/json/calendar.json"
private val eastern=ZoneId.of("America/New_York")
private val releases=mapOf(
    "Consumer Price Index" to "US inflation · CPI",
    "Producer Price Index" to "US producer prices · PPI",
    "Employment Situation" to "US jobs report",
    "Job Openings and Labor Turnover Survey" to "US job openings · JOLTS",
    "Employment Cost Index" to "Employment cost index"
)
internal data class Release(val name:String,val at:Long,val source:String,val url:String)
internal fun blsSchedule(raw:String):List<Release>{
    val format=DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss")
    return raw.split("BEGIN:VEVENT").drop(1).mapNotNull{entry->
        val lines=entry.substringBefore("END:VEVENT").lines().map{it.trim()}
        val title=lines.find{it.startsWith("SUMMARY:")}?.substringAfter(':')?:return@mapNotNull null
        val label=releases[title]?:return@mapNotNull null
        val dt=lines.find{it.startsWith("DTSTART;TZID=US-Eastern:")||it.startsWith("DTSTART;TZID=America/New_York:")}?:return@mapNotNull null
        val at=runCatching{LocalDateTime.parse(dt.substringAfter(':'),format).atZone(eastern).toInstant().toEpochMilli()}.getOrNull()?:return@mapNotNull null
        Release(label,at,"BLS","https://www.bls.gov/schedule/")
    }
}
internal fun fedSchedule(raw:String):List<Release> = JSONObject(raw).list("events").mapNotNull{event->
    if(event.text("type")!="FOMC")return@mapNotNull null
    val title=when(event.text("title").lowercase()){
        "fomc meeting"->"Fed rate decision"
        "fomc minutes"->"Fed meeting minutes"
        "fomc press conference"->"Fed press conference"
        else->return@mapNotNull null
    }
    val at=runCatching{
        val date=YearMonth.parse(event.text("month")).atDay(event.text("days").toInt())
        val time=LocalTime.parse(event.text("time").replace(".","").uppercase(Locale.US),DateTimeFormatter.ofPattern("h:mm a",Locale.US))
        date.atTime(time).atZone(eastern).toInstant().toEpochMilli()
    }.getOrNull()?:return@mapNotNull null
    Release(title,at,"Federal Reserve","https://www.federalreserve.gov/monetarypolicy/fomccalendars.htm")
}
private suspend fun calendarText(source:String)=withContext(Dispatchers.IO){
    val http=URL(source).openConnection() as HttpURLConnection
    try{
        http.connectTimeout=7000
        http.readTimeout=12000
        http.instanceFollowRedirects=false
        http.setRequestProperty("User-Agent","AtlasCalls/1.5 (Android; https://atlascalls.xyz)")
        check(http.responseCode==200)
        http.inputStream.bufferedReader().use{stream->
            val out=StringBuilder()
            val chunk=CharArray(8192)
            while(true){
                val n=stream.read(chunk)
                if(n<0)break
                check(out.length+n<=2500000)
                out.append(chunk,0,n)
            }
            out.toString()
        }
    }finally{http.disconnect()}
}
internal suspend fun calendarFeed(c:JSONObject):JSONObject{
    val events=mutableListOf<Release>()
    val unavailable=mutableListOf<String>()
    var loaded=0
    suspend fun include(source:String, block:suspend ()->List<Release>){
        val rows=attempt{block()}
        if(rows==null)unavailable+=source else {loaded++;events.addAll(rows)}
    }
    if(c.optBoolean("bls",true))include("BLS"){blsSchedule(calendarText(bls)).also{check(it.isNotEmpty())}}
    if(c.optBoolean("fed",true))include("Fed"){fedSchedule(calendarText(fed)).also{check(it.isNotEmpty())}}
    if(c.optBoolean("unlocks"))include("Unlocks"){
        val data=request("/intelligence/unlocks")
        check(data.optBoolean("enabled"))
        data.list("events").map{
            Release(it.text("symbol")+" unlock · "+decimalLabel(it.optDouble("amount"),true),it.getLong("at"),"Tokenomist","https://tokenomist.ai/")
        }
    }
    val now=System.currentTimeMillis()
    val rows=events.filter{it.at>now}.distinctBy{it.name to it.at}.sortedBy{it.at}.take(40).map{
        feedRow(it.name,it.source,null,it.url).put("event",it.at)
    }.toMutableList()
    if(c.optBoolean("earnings")){
        val a=c.asset()
        val result=if(a?.type=="rwa")attempt{request("/rwa/compare?id="+enc(a.id)).getJSONObject("calendar")} else null
        if(result==null)unavailable+="Earnings" else{
            loaded++
            result.optJSONObject("event")?.let{event->
                rows+=feedRow(a!!.symbol+" earnings",event.text("date")+" · "+event.text("period")+" US",a)
                    .put("dateOnly",event.text("date"))
            }
        }
    }
    if(loaded==0)error("No calendar coverage")
    rows.sortBy{it.optLong("event",Long.MAX_VALUE).takeIf{it!=Long.MAX_VALUE}?:LocalDate.parse(it.text("dateOnly")).atStartOfDay(eastern).toInstant().toEpochMilli()}
    return snapshot(rows,if(unavailable.isEmpty())"Scheduled" else unavailable.joinToString()+" unavailable")
}
internal fun absoluteEventHint(row:JSONObject):String{
    val at=row.optLong("event")
    return if(at>0)stamp(at)+" · "+row.text("hint") else row.text("hint")
}

internal fun eventHint(row:JSONObject,now:Long):String{
    val at=row.optLong("event")
    if(at<=0)return row.text("hint")
    val minutes=(at-now+59999)/60000
    val countdown=when{
        minutes<=0->"Due"
        minutes<60->"In ${minutes}m"
        minutes<1440->"In ${minutes/60}h ${minutes%60}m"
        else->"In ${minutes/1440}d ${minutes%1440/60}h"
    }
    return "$countdown · "+stamp(at)+" · "+row.text("hint")
}
