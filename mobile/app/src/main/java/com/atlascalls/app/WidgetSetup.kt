package com.atlascalls.app

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONObject

class WidgetSetup:ComponentActivity(){
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        val id=intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,-1)
        val result=Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,id)
        setResult(RESULT_CANCELED,result)
        val kind=Widgets.kind(this,id)
        if(kind==null){finish();return}
        val app=Atlas(this)
        val existing=Widgets.config(this,id)
        val initial=existing?:JSONObject().apply{
            put("interval",30)
            put("scope","watch")
            put("mode","coins")
            put("filters",JSONObject().put("volumeMin","1m"))
            if(kind==WidgetKind.Futures)put("asset",Solana.json())
        }
        setContent{
            AtlasTheme(this){
                Surface(color=Night){
                    WidgetForm(app,kind,initial,existing!=null){
                        if(Widgets.kind(this,id)==kind){
                            Widgets.save(this,id,it)
                            setResult(RESULT_OK,result)
                        }
                        finish()
                    }
                }
            }
        }
    }
}

@Composable private fun Options(title:String,items:Map<String,String>,value:String,set:(String)->Unit){
    if(title.isNotBlank())Caption(title)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(7.dp)){
        for((key,label) in items)FilterChip(key==value,{set(key)},{Text(label)})
    }
}
@Composable private fun SwitchLine(label:String,checked:Boolean,change:(Boolean)->Unit){
    Row(Modifier.fillMaxWidth().clickable{change(!checked)},verticalAlignment=Alignment.CenterVertically){
        Text(label,Modifier.weight(1f));Switch(checked,change)
    }
}
@Composable private fun LineField(label:String,value:String,modifier:Modifier=Modifier,change:(String)->Unit){
    OutlinedTextField(value,{change(it.take(70))},singleLine=true,label={Text(label)},modifier=modifier.fillMaxWidth())
}
@Composable private fun WidgetForm(app:Atlas,kind:WidgetKind,initial:JSONObject,editing:Boolean,save:(JSONObject)->Unit){
    var raw by rememberSaveable{mutableStateOf(initial.toString())}
    val c=remember(raw){JSONObject(raw)}
    var busy by remember{mutableStateOf(false)}
    var problem by remember{mutableStateOf("")}
    val scope=rememberCoroutineScope()
    fun put(k:String,v:Any?){raw=JSONObject(raw).put(k,v).toString();problem=""}
    val single=c.text("scope")=="single"
    val selected=c.asset()
    val earnings=c.optBoolean("earnings")
    val needsAsset=single||kind==WidgetKind.Futures||earnings
    val validAsset=when(kind){
        WidgetKind.News->selected?.type=="coin"
        WidgetKind.Events->selected?.type=="rwa"
        WidgetKind.Futures->selected!=null&&selected.type!="token"
        else->selected!=null
    }
    val calendarOk=kind!=WidgetKind.Events||c.optBoolean("bls",true)||c.optBoolean("fed",true)||earnings||c.optBoolean("unlocks")
    Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(horizontal=18.dp)){
        Row(Modifier.fillMaxWidth().padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically){
            Box(Modifier.weight(1f)){Heading(app.activity.getString(kind.title))}
            TextButton({app.activity.finish()}){Text("Cancel")}
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(9.dp)){
            when(kind){
                WidgetKind.News,WidgetKind.Levels->{
                    val news=kind==WidgetKind.News
                    val choices=linkedMapOf("watch" to "Watchlist","single" to "One asset","portfolio" to "Holdings")
                    if(!news)choices["alerts"]="My alerts"
                    Options("Source",choices,c.text("scope")){
                        put("scope",it)
                        if(it=="single"&&selected==null)put("asset",Solana.json())
                    }
                    if(!single)Caption(if(news)"Up to 5 listed coins" else "Up to 6 assets")
                    if(news)Options("Published within",mapOf("6" to "6h","12" to "12h","24" to "24h","48" to "48h"),c.text("hours").ifBlank{"24"}){put("hours",it.toInt())}
                    else{
                        Options("Chart window",mapOf("1" to "1D","7" to "1W","30" to "1M","90" to "3M"),c.text("days").ifBlank{"7"}){put("days",it.toInt())}
                        Options("Distance to level",mapOf("" to "Any","1" to "1%","2" to "2%","5" to "5%"),c.text("distance")){put("distance",it.toIntOrNull())}
                    }
                }
                WidgetKind.Moves->{
                    var wallets by remember{mutableStateOf<List<JSONObject>?>(null)}
                    var retry by remember{mutableIntStateOf(0)}
                    var failed by remember{mutableStateOf(false)}
                    LaunchedEffect(retry){
                        failed=false
                        wallets=attempt{request("/intelligence/wallets",JSONObject()).list("wallets")}
                        failed=wallets==null
                    }
                    Caption("Tracked wallets")
                    FilterChip(c.text("wallet").isBlank(),{put("wallet","")},{Text("Latest four wallets")})
                    if(failed)TextButton({retry++}){Text("Retry wallet list")}
                    if(wallets?.isEmpty()==true)Caption("No tracked wallets")
                    for(w in wallets.orEmpty()){
                        val address=w.text("address")
                        val label=(walletChains[w.text("network")]?:"Solana")+" · "+address.take(7)+"…"+address.takeLast(6)
                        FilterChip(c.text("wallet")==w.walletKey(),{put("wallet",w.walletKey())},{Text(label)})
                    }
                    if(c.text("wallet").isNotBlank())LineField("Wallet nickname",c.text("alias")){put("alias",it.take(24))}
                    SwitchLine("Show swap values in USD",c.optBoolean("amounts")){put("amounts",it)}
                }
                WidgetKind.Events->{
                    Caption("Calendar sources")
                    SwitchLine("US inflation and employment",c.optBoolean("bls",true)){put("bls",it)}
                    SwitchLine("Federal Reserve",c.optBoolean("fed",true)){put("fed",it)}
                    SwitchLine("Token unlocks",c.optBoolean("unlocks")){put("unlocks",it)}
                    if(c.optBoolean("unlocks")){
                        val feed=produceState<JSONObject?>(null){value=attempt{request("/intelligence/unlocks")}?:JSONObject()}.value
                        if(feed==null)Caption("Checking unlock schedules…")
                        else if(!feed.optBoolean("enabled"))Caption("Token unlocks unavailable")
                        else {
                            Caption(listOf(feed.text("source"),feed.text("note")).filter{it.isNotBlank()}.joinToString(" · "))
                            if(feed.optBoolean("stale"))Caption("Cached schedule · Alerts paused for stale entries")
                            Caption("Timed alerts only · Monthly caps and undated times excluded")
                        }
                    }
                    SwitchLine("Stock earnings · RWA",earnings){put("earnings",it)}
                    if(earnings&&selected?.type=="rwa"){
                        val info=produceState<JSONObject?>(null,selected.id){
                            value=null
                            value=attempt{request("/rwa/compare?id="+enc(selected.id)).optJSONObject("calendar")}?:JSONObject()
                        }.value
                        if(info==null)Caption("Checking earnings…")
                        else{
                            val event=earningsRow(selected,info)
                            if(event!=null)Caption(event.text("title")+" · "+event.text("hint"))
                            Caption(info.text("coverage").ifBlank{"Earnings calendar unavailable"})
                            if(event?.optBoolean("estimated")==true)Caption("Estimated dates · No reminder")
                            val links=androidx.compose.ui.platform.LocalUriHandler.current
                            info.text("url").takeIf{it.startsWith("https://")}?.let{url->
                                TextButton({runCatching{links.openUri(url)}.onFailure{problem="Source unavailable"}}){Text("Issuer or provider ↗")}
                            }
                        }
                    }
                }
                WidgetKind.Futures->Options("Funding venue",mapOf("" to "Top venues","binance_futures" to "Binance","bybit" to "Bybit","okex_swap" to "OKX","hyperliquid" to "Hyperliquid"),c.text("venue")){put("venue",it)}
                WidgetKind.Matches->ScreenSetup(c,::put)
                WidgetKind.Portfolio->{
                    Caption("Saved wallets and manual holdings")
                    SwitchLine("Show USD values",c.optBoolean("amounts")){put("amounts",it)}
                }
            }
            if(needsAsset){
                Caption(when(kind){WidgetKind.News->"Listed coin";WidgetKind.Events->"Tokenized stock";else->"Asset"})
                DailyAssetPicker(app,selected?:Solana){put("asset",it.json())}
                if(!validAsset)Caption(if(earnings)"Choose a stock RWA" else "Choose a listed asset")
            }
            HorizontalDivider(color=Line)
            Options("Refresh interval",mapOf("15" to "15 min","30" to "30 min","60" to "1 hour","180" to "3 hours"),c.text("interval")){put("interval",it.toInt())}
            LineField("Widget name",c.text("label")){put("label",it.take(25))}
            Spacer(Modifier.height(6.dp))
        }
        if(problem.isNotBlank())Text(problem,color=Coral)
        Action(if(busy)"Checking…" else if(editing)"Save changes" else "Save widget",!busy&&calendarOk&&(!needsAsset||validAsset)){
            val form=JSONObject(raw)
            if(kind!=WidgetKind.Matches)save(form)
            else scope.launch{
                busy=true
                try{
                    val submitted=raw
                    val result=widgetFeed(kind,form,null)
                    if(raw!=submitted)return@launch
                    form.put("baseline",result)
                    save(form)
                }catch(e:kotlinx.coroutines.CancellationException){throw e}
                catch(_:Exception){problem="Screen unavailable. Check filters and data coverage."}
                finally{busy=false}
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable private fun ScreenSetup(c:JSONObject,put:(String,Any?)->Unit){
    val mode=c.text("mode")
    val pool=mode=="pools"
    Options("Megafilter",mapOf("coins" to "Coins","pools" to "Pools"),mode){
        if(mode!=it){put("mode",it);put("filters",JSONObject());put("signals",null);put("sort","volume")}
    }
    val filters=c.optJSONObject("filters")?:JSONObject()
    fun edit(k:String,v:String){
        val updated=JSONObject(filters.toString())
        if(v.isBlank())updated.remove(k) else updated.put(k,v)
        put("filters",updated)
    }
    val sorts=linkedMapOf("volume" to "Volume","gainers" to "Gainers","losers" to "Losers")
    if(pool)sorts["liquidity"]="Liquidity" else sorts["cap"]="Market cap"
    Options("Sort by",sorts,c.text("sort").ifBlank{"volume"}){put("sort",it)}
    LineField("Chain",filters.text("chain")){edit("chain",it)}
    if(pool){
        LineField("DEX",filters.text("dex")){edit("dex",it)}
        SwitchLine("Exclude honeypots",filters.has("noHoney")){edit("noHoney",if(it)"yes" else "")}
    }else{
        LineField("Category",filters.text("category")){edit("category",it)}
        LineField("Exchange",filters.text("exchange")){edit("exchange",it)}
    }
    val metrics=linkedMapOf("volume" to "24h volume · USD","change" to "24h change · %")
    if(pool)metrics.putAll(mapOf("liquidity" to "Liquidity · USD","holders" to "Holders","age" to "Age · hours"))
    else metrics.putAll(mapOf("cap" to "Market cap · USD","fdv" to "FDV · USD","price" to "Price · USD"))
    for((key,label) in metrics){
        Caption(label)
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            for(bound in listOf("Min","Max"))LineField(bound,filters.text(key+bound),Modifier.weight(1f)){edit(key+bound,it)}
        }
    }
    if(!pool)for(key in listOf("funding","oi")){
        val signals=c.optJSONObject("signals")?:JSONObject()
        val funding=key=="funding"
        Options(if(funding)"Funding" else "24h open interest",mapOf("" to "Any","1" to if(funding)"Positive" else "Rising","-1" to if(funding)"Negative" else "Falling"),signals.text(key)){
            val next=JSONObject(signals.toString())
            if(it.isEmpty())next.remove(key) else next.put(key,it.toInt())
            put("signals",next.takeIf{it.length()>0})
        }
    }
    Options("Scan depth",mapOf("1" to "Top 20","3" to "Top 60","5" to "Top 100"),c.text("pages").ifBlank{"1"}){put("pages",it.toInt())}
}
