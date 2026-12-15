package com.atlascalls.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import org.json.*
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.graphics.vector.ImageVector

@Composable fun TodayScreen(app:Atlas){
    var refresh by remember { mutableIntStateOf(0) }
    var snapshot by remember { mutableStateOf<JSONObject?>(null) }
    var error by remember { mutableStateOf(false) }
    LaunchedEffect(refresh){
        error=false
        try{snapshot=app.api("/today")}catch(e:CancellationException){throw e}catch(e:Exception){error=true}
    }
    var personal by remember(app.wallet.session){mutableStateOf<JSONObject?>(null)}
    var unavailable by remember(app.wallet.session){mutableStateOf(false)}
    LaunchedEffect(refresh,app.wallet.session){
        unavailable=false
        try{personal=app.api("/dashboard"); ensureActive()}
        catch(e:CancellationException){throw e}
        catch(_:Exception){unavailable=true}
    }
    val d=snapshot
    val markets=d?.optJSONArray("coins")?.objects().orEmpty().filter { it.has("price") }
    val movers=markets.filterNot{it.getJSONObject("asset").optString("symbol") in setOf("USDT","USDC","DAI","USDS")}.sortedByDescending{ kotlin.math.abs(it.optDouble("change",0.0)) }
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(18.dp,10.dp),verticalArrangement=Arrangement.spacedBy(18.dp)){
        item {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(Panel).clickable{app.search()}.padding(14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                Icon(Icons.Default.Search,null,tint=Muted,modifier=Modifier.size(20.dp))
                Text("Search tokens, contracts & RWAs",color=Muted,fontSize=15.sp)
            }
        }
        item {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(9.dp)){
                OutlinedButton({app.trackWallet()},Modifier.weight(1f),contentPadding=PaddingValues(4.dp)){Text("Track wallet")}
                OutlinedButton({app.megafilter()},Modifier.weight(1f),contentPadding=PaddingValues(4.dp)){Text("Megafilter")}
                OutlinedButton({app.scan()},Modifier.weight(1f),contentPadding=PaddingValues(4.dp)){Text("Scan")}
            }
        }
        if(personal?.let{it.isNull("calls")&&it.isNull("portfolio")&&it.list("watched").isEmpty()}==true)item{
            AtlasCard(onClick={app.tab("calls")}){
                Text("Paper calls",color=Mint,fontWeight=FontWeight.SemiBold)
                Heading("Would your tip have beaten SOL?")
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text("Historical replay  ›",color=Mint,modifier=Modifier.weight(1f))
                    TextButton({app.go("call",Solana)}){Text("New call")}
                }
            }
        }
        if(unavailable||personal?.optBoolean("partial")==true||error&&d!=null)item {
            TextButton({refresh++}){Text("Some data unavailable · Retry",color=Coral)}
        }
        personal?.let { brief ->
            brief.optJSONObject("portfolio")?.let { p ->
                item {
                    SectionLink("Portfolio"){app.tab("portfolio")}
                    if(app.hideBalances)Heading("••••••") else Text((if(p.optBoolean("partial"))"Partial · " else "")+usd(p.optDouble("totalUsd")),fontSize=26.sp,fontWeight=FontWeight.Bold)
                    if(!app.hideBalances)p.optJSONObject("change")?.let { PortfolioChange(app,it) }
                }
            }
            brief.optJSONObject("calls")?.let { c ->
                item { AtlasCard(onClick={app.tab("calls");app.focusedCallId=c.optJSONObject("latest")?.text("id").orEmpty()}) {
                    Heading("Paper calls · "+c.optInt("active")+" active")
                    val clock=java.text.SimpleDateFormat("MMM d · HH:mm",java.util.Locale.getDefault())
                    if(!c.isNull("next"))Caption("Next review · "+clock.format(java.util.Date(c.getLong("next"))))
                    c.optJSONObject("latest")?.let { last ->
                        val edge=last.optDouble("edgePct")
                        Caption("Latest result · "+clock.format(java.util.Date(last.getLong("at"))))
                        val verdict=when{last.isNull("correct")->"Tie";last.optBoolean("correct")->"Correct";else->"Miss"}
                        Text("${last.text("symbol")} · ${forecastLabel(last.text("decision"),last.text("benchmark"))} · ${last.optInt("hours",1)}h")
                        Text(verdict,color=when(verdict){"Correct"->Mint;"Miss"->Coral;else->Muted},fontWeight=FontWeight.Bold)
                        Caption("Asset performance · %+.2f pp vs %s".format(edge,last.optString("benchmark")))
                    }
                    if(c.optInt("unavailable")>0)Caption("Awaiting reliable prices · "+c.getInt("unavailable"))
                }}
            }
            val watched=brief.optJSONArray("watched")?.objects().orEmpty()
            if(watched.isNotEmpty()) item {
                Heading("Watchlist")
                watched.forEach { row ->
                    val a=Asset.from(row.getJSONObject("asset"))
                    val v=row.optDouble("change24h")
                    AssetLine(a,tail={
                        Text(usd(row.optDouble("priceUsd")))
                        if(v.isFinite())Text(pct(v)+" 24h",color=if(v<0)Coral else Mint,fontSize=12.sp)
                    }){app.go("asset",a)}
                }
            }
        }
        item{
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                Quick("News","news",Icons.Default.Star,app)
                Quick("Swap","swap",Icons.Default.Refresh,app)
                Quick("RWAs","rwa",Icons.Default.Info,app)
                Quick("Circles","community",Icons.Default.Person,app)
                Quick("Risk","finance",Icons.Default.Lock,app)
            }
        }
        item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Brush.linearGradient(listOf(Mint.copy(.12f),Panel))).padding(18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
                    Text("Global market cap",color=Ink,fontSize=14.sp)
                    IconButton({refresh++}){Icon(Icons.Default.Refresh,"Refresh",tint=Muted)}
                }
                if(d==null){if(error)TextButton({refresh++}){Text("Retry")}else Loading()}
                else {
                    val change=d.optDouble("change")
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                        Text(money(d.optDouble("cap")),fontWeight=FontWeight.SemiBold,letterSpacing=(-1.7).sp,fontSize=38.sp)
                        Text(pct(change)+"  24h",fontWeight=FontWeight.Medium,color=if(change<0)Coral else Mint,fontSize=13.sp)
                    }
                    HorizontalDivider(color=Ink.copy(.09f))
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                        Datum("Volume",money(d.optDouble("volume")))
                        Datum("BTC share",d.optDouble("dominance").takeIf{it.isFinite()}?.let{"%.1f%%".format(it)}?:"—")
                        Datum("Fear & greed",d.optString("fear","—"))
                    }
                }
            }
        }
        item { WidgetShortcut(app) }
        if(movers.isNotEmpty())item{
            SectionLink("Market movers") {app.tab("markets")}
            Spacer(Modifier.height(6.dp))
            movers.take(4).forEach{item->
                val a=Asset.from(item.getJSONObject("asset"))
                val change=item.optDouble("change")
                val color=if(change<0)Coral else Mint
                AssetLine(a,tail={
                    Box(Modifier.size(66.dp,34.dp)){Chart(item.optJSONArray("points").doubles(),color)}
                    Column(Modifier.widthIn(min=100.dp),horizontalAlignment=Alignment.End){
                        Text(usd(item.optDouble("price")),fontWeight=FontWeight.SemiBold,fontSize=15.sp)
                        Text(pct(change),color=color,fontSize=13.sp)
                    }
                }){app.go("asset",a)}
            }
        }
        if(d!=null)item{
            SectionLink("Real-world assets"){app.go("rwa")}
            d?.optJSONArray("rwas")?.objects()?.take(4)?.forEach{item->
                val a=Asset.from(item.getJSONObject("asset"))
                AssetLine(a,tail={
                    Text(usd(item.optDouble("price")),fontWeight=FontWeight.SemiBold)
                    Text(pct(item.optDouble("change")),color=if(item.optDouble("change")<0)Coral else Mint,fontSize=13.sp)
                }){app.go("asset",a)}
            }
        }
    }
}
@Composable private fun Quick(label:String,route:String,icon:ImageVector,app:Atlas){
    Column(Modifier.clickable {if(route=="scan")app.scan()else app.go(route)}.widthIn(min=52.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(6.dp)){
        Box(Modifier.size(46.dp).clip(RoundedCornerShape(16.dp)).background(Panel),contentAlignment=Alignment.Center){
            when(route){
                "scan" -> ScanGlyph()
                "swap","intelligence","finance" -> Canvas(Modifier.size(24.dp)){
                    fun p(x:Int,y:Int)=androidx.compose.ui.geometry.Offset(size.width*x/24,size.height*y/24)
                    fun line(a:Int,b:Int,c:Int,d:Int)=drawLine(Mint,p(a,b),p(c,d),2.dp.toPx(),StrokeCap.Round)
                    when(route){
                        "swap"->{line(3,8,21,8);line(17,4,21,8);line(3,16,21,16);line(3,16,7,20)}
                        "intelligence"->{line(4,18,4,12);line(10,18,10,4);line(16,18,16,10);line(22,18,22,7)}
                        else -> {
                            drawArc(Mint,155f,230f,false,p(2,3),androidx.compose.ui.geometry.Size(size.width*.83f,size.height*.83f),style=androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx(),cap=StrokeCap.Round))
                            line(12,14,17,9);drawCircle(Mint,2.dp.toPx(),p(12,14))
                        }
                    }
                }
                else -> Icon(icon,null,tint=Mint,modifier=Modifier.size(22.dp))
            }
        }
        Text(label,fontSize=12.sp,color=Ink)
    }
}
@Composable fun Datum(label:String,value:String){
    Column(verticalArrangement=Arrangement.spacedBy(3.dp)){Caption(label);Text(value,fontWeight=FontWeight.SemiBold,fontSize=15.sp)}
}
@Composable fun SectionLink(title:String,tap:()->Unit){
    Row(Modifier.fillMaxWidth().clickable(onClick=tap),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
        Heading(title);Text("See all  ›",color=Mint,fontSize=13.sp)
    }
}
@Composable fun AssetScreen(app:Atlas) {
    val original=app.asset
    var header by remember(original) { mutableStateOf(original) }
    var currentPrice by remember(original){mutableDoubleStateOf(Double.NaN)}
    var days by androidx.compose.runtime.saveable.rememberSaveable(original.dailyKey()){mutableStateOf(app.activity.getSharedPreferences("appearance",0).getString("period","7")!!)}
    var crossAt by remember(original,days){mutableLongStateOf(0)}
    var revision by remember(original,days){mutableIntStateOf(0)}
    var outdated by remember(original,days){mutableStateOf(false)}
    LaunchedEffect(crossAt){
        if(crossAt>0L){
            val wait=if(revision==0)0L else 90000L
            delay(wait)
            outdated=false
            revision++
        }
    }
    val query="type="+enc(original.type)+"&id="+enc(original.id)+"&network="+enc(original.network)+"&address="+enc(original.address)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
            AssetIcon(header,46)
            Column(Modifier.weight(1f)){Heading(original.symbol);Caption(original.name)}
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically){
            WatchButton(app,header)
            TokenAlert(app,header,currentPrice)
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            listOf("1" to "1D","7" to "1W","30" to "1M","90" to "3M").forEach{(n,t)-> FilterChip(selected=days==n,onClick={days=n},label={Text(t)})}
        }
        Load("/research?$query&days=$days",app,revision){ d->
            val a=Asset.from(d.getJSONObject("asset"))
            LaunchedEffect(a,original) {
                if (a.dailyKey() == original.dailyKey() && approvedAssetImage(a.image)) {
                    header = original.copy(image = a.image)
                }
            }
            val identity=when {
                a.address.isNotBlank() -> a.network.uppercase()+" · "+a.address
                a.type=="rwa" -> "Underlying · "+a.id
                else -> "CoinGecko · "+a.id
            }
            if(a.type=="token")androidx.compose.foundation.text.selection.SelectionContainer { Caption(identity) }
            LiveChart(d,query,days,onZoneCross={outdated=true;crossAt=System.currentTimeMillis()}){ currentPrice=it }
            val insight=d.optJSONObject("analysis")
            if(outdated) Caption("Level crossed · Updating analysis")
            else if(insight!=null)AtlasCard {
                Text(a.symbol+" · "+days+"D analysis",color=Mint,fontWeight=FontWeight.SemiBold)
                insight.text("text").takeIf{it.isNotBlank()}?.let { Text(it,fontSize=15.sp,lineHeight=21.sp) }
                if(insight.text("asOf").isNotBlank())Caption("Chart · "+insight.text("asOf"))
            }
            if(a.type!="rwa")Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                listOf("perps" to "Funding & OI","whales" to "Whales","pulse" to "Risk","money" to "Holders","heat" to "Liquidations","research" to "Research").forEach{(tab,label)->
                    AssistChip(onClick={app.analysis(a,tab)},label={Text(label)})
                }
            }
            Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                if((a.type=="coin" && a.id in setOf("solana","usd-coin")) || (a.network=="solana" && a.address.isNotBlank()))Button({app.go("swap",a)},modifier=Modifier.weight(1f)){Text("Swap")}
                OutlinedButton({app.go("call",a)},modifier=Modifier.weight(1f)){Text("New call")}
            }
            if(a.type=="rwa") Action("Compare issuers"){app.go("rwa",a)}
            if(a.type!="token")androidx.compose.foundation.text.selection.SelectionContainer { Caption(identity) }
            val metrics=listOf("Market cap" to "cap","24h volume" to "volume","24h high" to "high","24h low" to "low","FDV" to "fdv","All-time high" to "ath","Liquidity" to "liquidity","Open interest" to "oi")
                .filter{d.optDouble(it.second).isFinite()}
            if(metrics.isNotEmpty())AtlasCard{
                metrics.chunked(2).forEach{pair->
                    Row(Modifier.fillMaxWidth()){pair.forEach{(label,k)->Box(Modifier.weight(1f)){Datum(label,money(d.optDouble(k)))}}}
                }
                if(d.has("updated")&&!d.isNull("updated"))Caption(d.optString("updated").replace("T"," ").take(19)+" UTC")
            }
            if(a.type=="token" && a.address.isNotBlank())AtlasCard{
                Caption(a.network.uppercase()+" · Market details")
                listOf("Pool" to "pool","GT score" to "score","Holders" to "holders","Developer share (%)" to "developer","Mint authority" to "mint","Freeze authority" to "freeze").forEach{(label,k)->
                    if(!d.isNull(k))Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Caption(label);Text(d.getString(k),fontSize=14.sp)}
                }
            }
            if(!d.isNull("description")&&d.optString("description").isNotBlank()){
                var open by remember {mutableStateOf(false)}
                AtlasCard(onClick={open=!open}){
                    Text("About "+a.name,fontWeight=FontWeight.SemiBold)
                    Text(d.optString("description"),color=Muted,fontSize=14.sp,maxLines=if(open)Int.MAX_VALUE else 3,overflow=TextOverflow.Ellipsis)
                }
            }
        }
    }
}
