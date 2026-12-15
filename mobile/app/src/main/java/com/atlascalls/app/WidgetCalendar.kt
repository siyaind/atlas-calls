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
private fun earningsZone(asset:Asset)=if(asset.id=="asml-holding-nv")ZoneId.of("Europe/Amsterdam") else eastern
internal fun earningsDateLabel(asset:Asset,event:JSONObject):String{
    val market=if(earningsZone(asset)==eastern)"ET" else "Amsterdam"
    return listOf(event.text("date"),event.text("period"),market).filter{it.isNotBlank()}.joinToString(" · ")
}
internal fun earningsRow(a:Asset,calendar:JSONObject):JSONObject?{
    val event=calendar.optJSONObject("event")?:return null
    val date=runCatching{LocalDate.parse(event.text("date"))}.getOrNull()?:return null
    val estimate=event.optBoolean("estimated",true)||calendar.text("status")!="scheduled"
    val title=a.symbol+" earnings"+if(estimate)" · Estimate" else ""
    val hint=earningsDateLabel(a,event)+" · "+calendar.text("source").ifBlank{"Unverified source"}
    return feedRow(title,hint,a,calendar.text("url")).put("dateOnly",date.toString())
        .put("zone",earningsZone(a).id).put("estimated",estimate).put("notify",!estimate)
        .put("detail",calendar.text("coverage"))
}
internal fun unlockRow(r:JSONObject):JSONObject?{
    val at=r.optLong("at")
    val amount=r.num("amount")?:return null
    val symbol=r.text("symbol")
    val precision=r.text("precision")
    val maximum=r.text("amountType")=="maximum"
    if(at<=0||amount<=0||symbol.isBlank()||r.text("source").isBlank()||
        r.text("amountType") !in setOf("maximum","scheduled"))return null
    val stale=r.optBoolean("stale")
    val date=Instant.ofEpochMilli(at).atZone(ZoneOffset.UTC).toLocalDate()
    val label=if(r.text("type")=="cliff")"cliff unlock" else "unlock"
    val title="$symbol $label · "+(if(maximum)"up to " else "")+decimalLabel(amount,true)
    val whenText=when(precision){
        "day"->"$date UTC · "
        "month"->YearMonth.from(date).format(DateTimeFormatter.ofPattern("MMM uuuu",Locale.US))+" · "
        "time"->""
        else->return null
    }
    val hint=whenText+(if(stale)"Stale · " else "")+r.text("source")
    val row=feedRow(title,hint,null,r.text("url")).put("detail",r.text("detail"))
        .put("zone","UTC").put("maximum",maximum).put("stale",stale)
        .put("notify",precision=="time"&&!maximum&&!stale&&!r.optBoolean("estimated"))
    return when(precision){
        "time"->row.put("event",at)
        "day"->row.put("dateOnly",date.toString())
        else->row.put("monthOnly",YearMonth.from(date).toString())
    }
}
private fun JSONObject.calendarZone()=if(text("zone").isBlank())eastern else ZoneId.of(text("zone"))
internal fun calendarVisible(row:JSONObject,now:Long):Boolean=runCatching{
    when{
        row.has("event")->row.optLong("event")>now
        row.has("monthOnly")->YearMonth.parse(row.text("monthOnly"))>=YearMonth.from(Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC))
        row.has("dateOnly")->LocalDate.parse(row.text("dateOnly"))>=Instant.ofEpochMilli(now).atZone(row.calendarZone()).toLocalDate()
        else->true
    }
}.getOrDefault(false)
private fun calendarSort(row:JSONObject):Long{
    if(row.has("event"))return row.getLong("event")
    val date=if(row.has("monthOnly"))YearMonth.parse(row.text("monthOnly")).atDay(1) else LocalDate.parse(row.text("dateOnly"))
    return date.atStartOfDay(row.calendarZone()).toInstant().toEpochMilli()
}
internal fun calendarAlertDue(r:JSONObject,now:Long,lead:Long):Boolean{
    if(!r.optBoolean("notify")||r.has("monthOnly")||r.optBoolean("estimated")||r.optBoolean("maximum")||r.optBoolean("stale"))return false
    if(r.has("event"))return r.optLong("event")-now in 1L..lead
    // A verified earnings date has no precise release time. A day reminder is
    // independent of the lead-time setting and uses the issuer's calendar day.
    return runCatching{r.text("dateOnly")==Instant.ofEpochMilli(now).atZone(r.calendarZone()).toLocalDate().toString()}.getOrDefault(false)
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
    val notes=mutableListOf<String>()
    val rows=events.distinctBy{it.name to it.at}.map{
        feedRow(it.name,it.source,null,it.url).put("event",it.at).put("notify",true)
    }.toMutableList()
    if(c.optBoolean("unlocks")){
        val data=attempt{request("/intelligence/unlocks")}
        if(data==null||!data.optBoolean("enabled"))unavailable+="Unlocks"
        else{
            loaded++
            rows+=data.list("events").mapNotNull(::unlockRow)
            if(data.optBoolean("stale"))notes+="Stale unlock schedule"
            if(data.optBoolean("partial"))notes+="Partial unlock coverage"
            if(data.text("note").isNotBlank())notes+=data.text("note")
        }
    }
    if(c.optBoolean("earnings")){
        val a=c.asset()
        val result=if(a?.type=="rwa")attempt{request("/rwa/compare?id="+enc(a.id)).getJSONObject("calendar")} else null
        if(result==null||a==null)unavailable+="Earnings" else{
            loaded++
            val row=earningsRow(a,result)
            if(row!=null)rows+=row
            else notes+=result.text("coverage").ifBlank{"Earnings unavailable"}
        }
    }
    if(loaded==0)error("No calendar coverage")
    val now=System.currentTimeMillis()
    if(unavailable.isNotEmpty())notes+=unavailable.joinToString()+" unavailable"
    return snapshot(rows.filter{calendarVisible(it,now)}.sortedBy(::calendarSort).take(80),
        notes.distinct().joinToString(" · ").ifBlank{"Scheduled"})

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
