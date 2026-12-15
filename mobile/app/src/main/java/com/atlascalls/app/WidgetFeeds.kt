package com.atlascalls.app

import kotlinx.coroutines.*
import org.json.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

internal fun JSONObject.text(k:String)=if(isNull(k))"" else optString(k).trim()
internal fun JSONObject.num(k:String)=optDouble(k).takeIf{it.isFinite()}
internal fun JSONObject.list(k:String)=optJSONArray(k)?.objects().orEmpty()
internal fun JSONObject.asset()=optJSONObject("asset")?.let(Asset::from)
internal fun stamp(at:Long)=Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MMM d, HH:mm"))
internal fun readTime(s:String)=runCatching{Instant.parse(s).toEpochMilli()}.getOrDefault(0L)
internal fun feedRow(title:String,hint:String,asset:Asset?=null,link:String="")=
    JSONObject().put("title",title).put("hint",hint).put("asset",asset?.json()).put("link",link)
internal fun snapshot(rows:List<JSONObject>,note:String)=JSONObject().put("items",JSONArray(rows)).put("note",note).put("at",System.currentTimeMillis())
internal suspend fun <T> attempt(block:suspend ()->T):T?=try{block()}catch(e:CancellationException){throw e}catch(_:Exception){null}
private fun JSONObject.assetBody(a:Asset)=put("asset",a.json()).put("widget",true)
private suspend fun tracked()=request("/watchlist?only=assets").list("assets").map(Asset::from)
private suspend fun selected(c:JSONObject):List<Asset> = when(c.text("scope")){
    "single"->listOfNotNull(c.asset())
    "portfolio"->request("/portfolio?widget=true").list("positions").mapNotNull{it.asset()}
    else->tracked()
}.distinctBy{it.dailyKey()}

internal suspend fun widgetFeed(kind:WidgetKind,c:JSONObject,previous:JSONObject?):JSONObject=when(kind){
    WidgetKind.News->news(c)
    WidgetKind.Portfolio->portfolioWidget(c)
    WidgetKind.Levels->levels(c)
    WidgetKind.Moves->moves(c)
    WidgetKind.Events->calendarFeed(c)
    WidgetKind.Futures->futures(c)
    WidgetKind.Matches->matches(c,previous)
}

private suspend fun portfolioWidget(c:JSONObject):JSONObject{
    val d=request("/portfolio?widget=true")
    require(d.text("warning").isBlank()&&d.optInt("unpriced")==0){"Incomplete portfolio"}
    val positions=d.list("positions")
    if(positions.isEmpty())return snapshot(emptyList(),"No saved holdings")
    val reveal=c.optBoolean("amounts")
    val total=d.getDouble("totalUsd")
    val rows=mutableListOf(feedRow(if(reveal)usd(total) else "Portfolio · ••••",
        "${positions.size} "+(if(positions.size==1)"position" else "positions")+" · saved holdings"))
    rows+=positions.sortedByDescending{it.optDouble("valueUsd")}.take(2).mapNotNull{p->
        val asset=p.asset()?:return@mapNotNull null
        feedRow(asset.symbol,if(reveal)usd(p.getDouble("valueUsd")) else "Holding",asset)
    }
    return snapshot(rows,"Saved holdings")
}

internal fun storyKey(s:String)=s.lowercase().replace(Regex("""[^\p{L}\p{N}]+""")," ").trim()
private suspend fun news(c:JSONObject):JSONObject{
    val coins=selected(c).filter{it.type=="coin" && it.id.isNotEmpty()}
    if(coins.isEmpty())return snapshot(emptyList(),"No listed coins selected")
    val articles=mutableListOf<JSONObject>()
    var loaded=0
    val window=c.optInt("hours",24)*3600000L
    for(a in coins.take(5)){
        val d=attempt{request("/intelligence/pulse",JSONObject().assetBody(a))}?:continue
        loaded++
        for(item in d.list("headlines")){
            val date=readTime(item.text("date"))
            if(System.currentTimeMillis()-date !in 0L..window || item.text("title").isEmpty())continue
            val headline=item.text("title").replace(Regex("""\s+""")," ").take(300)
            val move=d.num("change")?.let{" · "+pct(it)+" 24h"}.orEmpty()
            articles+=feedRow(headline,a.symbol+move+" · "+item.text("source")+" · "+stamp(date),a,item.text("url"))
                .put("published",date).put("source",item.text("source"))
        }
    }
    check(loaded>0)
    val rows=articles.sortedByDescending{it.getLong("published")}.distinctBy{it.text("link").substringBefore('?').ifBlank{it.text("title")}}
        .groupBy{storyKey(it.text("title"))}.values.map{group->
            val sources=group.map{it.text("source")}.distinct().size
            group.first().apply{if(sources>1)put("hint",text("hint")+" · $sources sources")}
        }
    return snapshot(rows,"$loaded/${coins.size} coins · ${window/3600000}h")
}

internal fun gap(price:Double,level:Double)=100.0*(price-level)/level
private suspend fun levels(c:JSONObject):JSONObject{
    val rules=attempt{request("/alerts").list("rules").filter{it.optBoolean("active")}}
    val assets=if(c.text("scope")=="alerts"){
        checkNotNull(rules).mapNotNull{it.asset()}
    }else selected(c)
    val candidates=assets.distinctBy{it.dailyKey()}
    if(candidates.isEmpty())return snapshot(emptyList(),"No assets in this list")
    val rows=mutableListOf<JSONObject>()
    var loaded=0
    val days=c.optInt("days",7)
    for(a in candidates.take(6)){
        val query="type="+enc(a.type)+"&id="+enc(a.id)+"&network="+enc(a.network)+"&address="+enc(a.address)
        val d=attempt{request("/research?$query&days=$days")}?:continue
        val price=d.num("price")?.takeIf{it>0}?:continue
        loaded++
        val possible=mutableListOf<Pair<Double,String>>()
        rules?.filter{it.asset()?.dailyKey()==a.dailyKey()}?.forEach{r->
            r.num("target")?.let{possible+=it to "Alert "+if(r.text("direction")=="above")"≥" else "≤"}
        }
        val analysis=d.optJSONObject("analysis")
        for((key,bound) in mapOf("support" to "high","resistance" to "low")){
            analysis?.optJSONObject(key)?.num(bound)?.let{possible+=it to "${days}d $key"}
        }
        val (target,description)=possible.filter{it.first>0}.minByOrNull{abs(gap(price,it.first))}?:continue
        val diff=gap(price,target)
        if(abs(diff)<=c.optDouble("distance",1000000.0)){
            val side=if(diff<0)"below" else if(diff>0)"above" else "at level"
            val distance=if(diff==0.0)side else String.format(Locale.US,"%.2f%% %s",abs(diff),side)
            rows+=feedRow(a.symbol+"  "+usd(price)+"  ·  "+distance,description+" "+usd(target),a).put("rank",abs(diff))
        }
    }
    check(loaded>0)
    return snapshot(rows.sortedBy{it.optDouble("rank")},"$loaded/${candidates.size} checked"+if(rules==null)" · alerts unavailable" else "")
}

internal fun swapToken(token:JSONObject?,amounts:Boolean):String{
    if(token==null)return ""
    val label=token.text("symbol").ifEmpty{token.text("address").let{it.take(4)+"…"+it.takeLast(4)}}
    return (if(amounts)token.num("amount")?.let{decimalLabel(it,true)+" "}.orEmpty() else "")+label
}
internal fun swapTitle(t:JSONObject,amounts:Boolean):String{
    val from=swapToken(t.optJSONObject("from"),amounts)
    val to=swapToken(t.optJSONObject("to"),amounts)
    return if(from.isNotBlank()&&to.isNotBlank())"$from → $to" else t.text("side").replaceFirstChar{it.uppercase()}.ifBlank{"Swap"}
}
internal fun JSONObject.walletKey()=text("network")+":"+text("address")
private suspend fun moves(c:JSONObject):JSONObject{
    val wallets=request("/intelligence/wallets",JSONObject()).list("wallets").filter{c.text("wallet").isEmpty()||it.walletKey()==c.text("wallet")}
    if(wallets.isEmpty())return snapshot(emptyList(),"No tracked wallet")
    val rows=mutableListOf<JSONObject>()
    val amounts=c.optBoolean("amounts")
    var loaded=0
    val seen=mutableSetOf<String>()
    for(w in wallets.take(4)){
        val result=attempt{request("/intelligence/wallet",JSONObject(w.toString()).put("widget",true))}?:continue
        if(!result.optBoolean("tradesAvailable"))continue
        loaded++
        val label=c.text("alias").takeIf{c.text("wallet").isNotBlank()}.orEmpty().ifBlank{w.text("address").let{it.take(4)+"…"+it.takeLast(4)}}
        for(t in result.list("trades")){
            val at=readTime(t.text("time"))
            if(at<=0)continue
            val hash=t.text("hash")
            if(hash.isNotEmpty()&&!seen.add(w.walletKey()+":"+hash+":"+t.text("index")+":"+swapTitle(t,true)))continue
            val value=if(amounts)t.num("value")?.let{" · "+money(it)}.orEmpty() else ""
            val chain=walletChains[w.text("network")]?:"Solana"
            val hint=listOf(label,chain,stamp(at),t.text("dex")).filter{it.isNotBlank()}.joinToString(" · ")
            rows+=feedRow(swapTitle(t,false)+value,hint).put("time",at).put("wallet",w.walletKey())
        }
    }
    check(loaded>0)
    return snapshot(rows.sortedByDescending{it.optLong("time")},"$loaded/${wallets.size} wallets")
}

private suspend fun futures(c:JSONObject):JSONObject{
    val a=c.asset()?:Solana
    val d=request("/intelligence/perps",JSONObject().assetBody(a))
    check(d.text("status")!="Market data unavailable")
    val rows=mutableListOf<JSONObject>()
    val oi=d.num("interest")
    if(oi!=null||d.num("movement")!=null){
        rows+=feedRow(a.symbol+"  "+usd(d.optDouble("price"))+"  ·  "+pct(d.optDouble("movement"))+" 24h",
            "Open interest "+money(d.optDouble("interest")),a)
        rows+=feedRow("OI  "+pct(d.optDouble("change1"))+" 1h  ·  "+pct(d.optDouble("change24"))+" 24h",
            if(d.text("source")=="Underlying")"Across venues" else "Reported contracts",a)
    }
    val venue=c.text("venue")
    val contracts=d.list("contracts").filter{it.num("funding")!=null&&(venue.isEmpty()||it.text("exchange")==venue)}
    val rates=contracts.distinctBy{it.text("market")}.take(6).map{
        feedRow(String.format(Locale.US,"%+.5f%%  ·  %s",it.optDouble("funding"),it.text("symbol")),it.text("market")+" · reported funding",a)
    }
    if(rates.isNotEmpty())rows.addAll(minOf(rows.size,1),rates)
    else if(venue.isNotBlank())rows+=feedRow("No reported rate",venue,a)
    return snapshot(rows,"${a.symbol} · Funding intervals vary")
}

internal fun matchKey(r:JSONObject)=r.asset()?.dailyKey().orEmpty()+":"+r.text("pool")
internal fun matchRows(raw:List<JSONObject>,previous:Set<String>?,until:Long):List<JSONObject>{
    return raw.distinctBy(::matchKey).mapNotNull{r->
        val a=r.asset()?:return@mapNotNull null
        val fresh=previous!=null && matchKey(r) !in previous
        val hint=listOfNotNull(r.text("detail").ifBlank{null},"24h vol "+money(r.optDouble("volume")),r.text("insight").ifBlank{null}).joinToString(" · ")
        feedRow((if(fresh)"New · " else "")+a.symbol+"  "+usd(r.optDouble("price"))+"  "+pct(r.optDouble("change")),hint,a)
            .put("key",matchKey(r)).put("newAt",if(fresh)until else 0)
    }.sortedByDescending{it.optLong("newAt")}
}
private suspend fun matches(c:JSONObject,previous:JSONObject?):JSONObject{
    val ask=JSONObject().put("mode",c.text("mode").ifBlank{"coins"}).put("sort",c.text("sort").ifBlank{"volume"})
        .put("filters",c.optJSONObject("filters")?:JSONObject()).put("signals",c.optJSONObject("signals"))
    val raw=mutableListOf<JSONObject>()
    var checked=0
    var more=false
    for(page in 1..c.optInt("pages",1).coerceIn(1,5)){
        val data=request("/discover",ask.put("page",page))
        check(!ask.has("signals")||data.optBoolean("signalsApplied"))
        val items=data.getJSONArray("rows").objects()
        raw+=items
        checked+=data.optInt("examined",items.size)
        more=data.optBoolean("more")
        if(!more)break
    }
    val now=System.currentTimeMillis()
    val prev=previous?.list("items")?.associateBy{it.text("key")}
    val rows=matchRows(raw,prev?.keys,now).onEach{row->
        val at=prev?.get(row.text("key"))?.optLong("newAt")?:0
        if(at>now-3600000L){
            row.put("newAt",at).put("title","New · "+row.text("title"))
        }
    }.sortedByDescending{it.optLong("newAt")}
    val status=if(prev==null)"Baseline" else "${rows.count{it.optLong("newAt")>0}} new · 1h"
    return snapshot(rows,status+" · "+(if(more)"top " else "")+checked+" checked")
}
