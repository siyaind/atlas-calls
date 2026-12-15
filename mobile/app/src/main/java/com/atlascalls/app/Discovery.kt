package com.atlascalls.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import org.json.JSONObject

internal data class AskAlertDraft(val asset:Asset,val above:Boolean,val target:Double)
internal data class RecentAsk(val query:String,val context:Asset?,val answer:JSONObject,val checked:Long)
internal class DiscoveryState {
    var scan:ScanResult?=null
    var alertDraft by mutableStateOf<AskAlertDraft?>(null)
    var recent by mutableStateOf(emptyList<RecentAsk>())
    var subject by mutableStateOf<Asset?>(null)
    val screens=mutableMapOf<String,ScreenResults>()
    var searchKey=""
    var searchHits=emptyList<Asset>()
    var searchMore=false
    var searchScroll=LazyListState()
}
internal class ScreenResults(val key:String){
    val scroll=LazyListState()
    var page=1
    var data:JSONObject?=null
    var checked=0L
}

internal fun personalQuestion(input:String)=Regex("""(?i)\b(portfolio|exposure|allocation|my holdings|my positions|do i (own|hold|have))\b""").containsMatchIn(input)

internal fun looksLikeQuestion(input:String):Boolean {
    val term=input.trim()
    return term.any{it.isWhitespace()}&&Regex("""(?i)\b(funding|oi|open interest|whales?|exposure|portfolio|allocation|compare|versus|vs|v|risk|price|alerts?|notify|above|below|buy or pass|perps?|supports?|suport|suppport|resistances?|resistences?|resist|floor|ceiling|levels?|s/r|sr|s&r|coins|pools?|mcap|cap|volume|fdv|holders|liquidity|tax|honeypot|traded|gainers|losers)\b""").containsMatchIn(term)
}

@Composable fun SearchScreen(app:Atlas){
    val mode=app.discoveryMode
    Column(Modifier.fillMaxSize()){
        Row(Modifier.padding(horizontal=18.dp).horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            mapOf("search" to "Search","coins" to "Coins","pools" to "Pools").forEach{(key,title)->
                FilterChip(mode==key,{if(mode!=key){app.discoveryMode=key;app.discoverySignals=null;app.discoveryFilters=emptyMap()}},{Text(title)})
            }
        }
        Box(Modifier.weight(1f)){
            if(mode=="search") TokenSearch(app) else key(mode){Screener(app,mode)}
        }
    }
}

@Composable private fun Screener(app:Atlas,mode:String){
    val pools=mode=="pools"
    var dialog by remember{mutableStateOf(false)}
    var applied by app::discoveryFilters
    val sorts=if(pools)mapOf("volume" to "Volume","liquidity" to "Liquidity","newest" to "Newest","gainers" to "Gainers","losers" to "Losers","trades" to "Trades")
        else mapOf("volume" to "Volume","cap" to "Market cap","gainers" to "Gainers","losers" to "Losers","fdv" to "FDV","price" to "Price")
    val sort=applied["sort"]?:"volume"
    val active=applied.filterKeys{it!="sort"}
    val request=JSONObject().put("mode",mode).put("filters",JSONObject(active)).put("sort",sort)
    app.discoverySignals?.let{request.put("signals",JSONObject(it))}
    val screens=app.discoveryState.screens
    val key=request.toString()
    val screen=remember(key){screens[mode]?.takeIf{it.key==key}?:ScreenResults(key).also{screens[mode]=it}}
    val presets=remember{app.activity.getSharedPreferences("atlas_screens",0)}
    var saved by remember{mutableStateOf(presets.getString(mode,null))}
    LazyColumn(Modifier.fillMaxSize(),state=screen.scroll,contentPadding=PaddingValues(horizontal=18.dp,vertical=8.dp)){
        item{
            Row(verticalAlignment=Alignment.CenterVertically){
                Heading(if(pools)"Pool scanner" else "Coin screener")
                Spacer(Modifier.weight(1f))
                TextButton({dialog=true}){Text(if(active.isEmpty())"Filters" else "Filters · "+active.size)}
            }
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                if(saved!=null&&saved!=key)AssistChip(onClick={
                    val config=JSONObject(saved!!)
                    val filters=config.getJSONObject("filters")
                    applied=filters.keys().asSequence().associateWith{filters.getString(it)}+("sort" to config.getString("sort"))
                    app.discoverySignals=config.optJSONObject("signals")?.toString()
                },label={Text("Restore")})
                AssistChip(onClick={
                    saved=if(saved==key)null else key
                    presets.edit().putString(mode,saved).apply()
                },label={Text(if(saved==key)"Saved ✓" else if(saved==null)"Save" else "Replace saved")})
                sorts.forEach{(id,title)-> FilterChip(id==sort,{applied=applied+("sort" to id)},{Text(title)})}
            }
        }
        app.discoverySignals?.let{raw->item{
            val signals=JSONObject(raw)
            val label=listOfNotNull(when(signals.optInt("funding")){1->"Positive funding";-1->"Negative funding";else->null},
                when(signals.optInt("oi")){1->"Rising OI";-1->"Falling OI";else->null}).joinToString(" · ")
            TextButton({app.discoverySignals=null}){Text(label+"  ×")}
        }}
        item{DiscoveryResults(app,request,screen=screen)}
    }
    if(dialog){
        var fields by remember{mutableStateOf(active)}
        val metrics=if(pools)mapOf("volume" to "24h volume · USD","liquidity" to "Liquidity · USD","holders" to "Holders","age" to "Pool age · hours","buyTax" to "Buy tax · %","sellTax" to "Sell tax · %","top" to "Top 10 holders · %","trades" to "24h trades","buys" to "24h buys","sells" to "24h sells")
            else mapOf("cap" to "Market cap · USD","volume" to "24h volume · USD","price" to "Price · USD","ratio" to "Market cap / FDV")
        fun set(k:String,v:String){fields=if(v.isBlank())fields-k else fields+(k to v.take(80))}
        AlertDialog(onDismissRequest={dialog=false},title={Text("Filters")},text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
                val fieldsByName=if(pools)mapOf("chain" to "Network","dex" to "DEX") else mapOf("chain" to "Chain","category" to "Category","exchange" to "Exchange")
                fieldsByName.forEach{(key,title)->
                    OutlinedTextField(fields[key].orEmpty(),{set(key,it)},singleLine=true,label={Text(title)},modifier=Modifier.fillMaxWidth())
                }
                if(pools){
                    mapOf("noHoney" to "Exclude honeypots","score" to "GT score ≥ 75","listed" to "CoinGecko listed","social" to "Social links").forEach{(key,title)->
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Checkbox(fields.containsKey(key),{set(key,if(it)"yes" else "")})
                            Text(title,fontSize=14.sp)
                        }
                    }
                }
                (metrics+mapOf("fdv" to "FDV · USD","change" to "24h change · %")).forEach{(key,title)->
                    Caption(title)
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        listOf("Min","Max").forEach{bound->
                            OutlinedTextField(fields[key+bound].orEmpty(),{set(key+bound,it)},singleLine=true,label={Text(bound)},modifier=Modifier.weight(1f))
                        }
                    }
                }
            }
        },dismissButton={TextButton({fields=emptyMap()}){Text("Clear")}},confirmButton={TextButton({applied=fields+("sort" to sort);dialog=false}){Text("Apply")}})
    }
}

@Composable internal fun DiscoveryResults(
    app:Atlas,body:JSONObject,screen:ScreenResults?=null,prior:RecentAsk?=null,
    onAnswer:(JSONObject,Long)->Unit={_,_->},onNavigate:()->Unit={},onPick:(Asset)->Unit={app.go("asset",it)}
){
    key(body.toString()){
        var page by remember{mutableIntStateOf(screen?.page?:1)}
        var retry by remember{mutableIntStateOf(0)}
        var result by remember{mutableStateOf(prior?.answer?:screen?.data)}
        var resultPage by remember{mutableIntStateOf(screen?.page?:1)}
        var checked by remember{mutableLongStateOf(prior?.checked?:screen?.checked?:0L)}
        var busy by remember{mutableStateOf(result==null)}
        var problem by remember{mutableStateOf("")}
        LaunchedEffect(page,retry){
            if(retry==0&&result!=null&&resultPage==page)return@LaunchedEffect
            if(resultPage!=page||screen==null)result=null
            busy=true;problem=""
            delay(if(body.optBoolean("submitted"))0L else if(body.optString("mode")=="ask")650L else 200L)
            try{
                val payload=JSONObject(body.toString()).put("page",page)
                val personal=personalQuestion(body.optString("query"))
                val data=if(personal)app.api("/discover",payload) else request("/discover",payload)
                ensureActive()
                result=data
                resultPage=page
                checked=System.currentTimeMillis()
                screen?.let{it.page=page;it.data=data;it.checked=checked}
                if(page==1)onAnswer(data,checked)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){problem=e.message?:"Unavailable"}
            finally{busy=false}
        }
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)){
            if(busy)Loading()
            if(problem.isNotBlank()){
                Text(problem,color=Coral)
                TextButton({retry++}){Text("Retry")}
            }
            val r=result
            if(r!=null){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Caption("Checked · "+stamp(checked))
                    Spacer(Modifier.weight(1f))
                    TextButton({retry++},enabled=!busy){Text("Refresh")}
                }
                val text=r.optString("text")
                if(text.isNotBlank())AtlasCard{Text(text,lineHeight=23.sp)}
                val rows=r.optJSONArray("rows")?.objects().orEmpty()
                val first=rows.firstOrNull()?.optJSONObject("asset")?.let{Asset.from(it)}
                fun open(block:()->Unit){onNavigate();block()}
                when(r.optString("action")){
                    "alert"->if(first!=null)r.optJSONObject("draft")?.let{draft->
                        Button({open{
                            app.discoveryState.alertDraft=AskAlertDraft(first,draft.optString("direction")=="above",draft.getDouble("target"))
                            app.go("asset",first)
                        }}){Text("Review price alert")}
                    }
                    "rules"->Button({open{app.tab("alerts");app.alertPage=1}}){Text("Alert rules")}
                    "calls"->Button({open{app.tab("calls")}}){Text("Review calls")}
                    "call"->if(first!=null)Button({open{app.go("call",first)}}){Text("Draft paper call")}
                    "risk"->if(first!=null)Button({open{app.analysis(first,"pulse")}}){Text("Review risk")}
                    "issuers"->if(first!=null)Button({open{app.go("rwa",first)}}){Text("Compare issuers")}
                    "portfolioRisk"->Button({open{app.go("finance")}}){Text("Portfolio risk")}
                }
                if(rows.isEmpty()&&r.has("rows")&&r.optString("intent") in listOf("coins","pools"))Caption("No matches")
                rows.forEach{row->
                    val a=Asset.from(row.getJSONObject("asset"))
                    val detail=row.optString("detail",a.name)
                    AssetLine(a,detail=detail,tail={
                        if(row.has("weight"))Column(horizontalAlignment=Alignment.End){
                            Text(usd(row.optDouble("value")),fontWeight=FontWeight.SemiBold)
                            Caption(if(row.optDouble("weight").isFinite())"%.2f%%".format(row.optDouble("weight")) else "—")
                        }else if(row.has("price"))Column(horizontalAlignment=Alignment.End){
                            Text(usd(row.optDouble("price")),fontSize=14.sp,fontWeight=FontWeight.SemiBold)
                            val change=row.optDouble("change")
                            Text(pct(change)+if(row.has("period"))" "+row.optString("period") else "",fontSize=12.sp,color=if(!change.isFinite())Muted else if(change<0)Coral else Mint)
                        }
                    }){onPick(a)}
                    if(row.has("insight"))Text(row.optString("insight"),lineHeight=20.sp,fontSize=14.sp)
                    if(row.has("volume"))Caption("Vol "+money(row.optDouble("volume"))+" · "+if(row.has("liquidity"))"Liquidity "+money(row.optDouble("liquidity")) else "Cap "+money(row.optDouble("cap")))
                    HorizontalDivider(color=Line)
                }
            }
            if(page>1||r?.optBoolean("more")==true)Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
                TextButton({page--},enabled=page>1&&!busy){Text("Previous")}
                Caption("Page "+page)
                TextButton({page++},enabled=r?.optBoolean("more")==true&&!busy){Text("Next")}
            }
        }
    }
}
