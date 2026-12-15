package com.atlascalls.app

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

internal fun financeRate(value:Double):String =
    if(value.isFinite()) String.format(Locale.US,"%.2f%%",value) else "—"
private fun rate(value: Double)=financeRate(value)
private fun stamp(row:JSONObject):String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(row.getLong("updated")))

@Composable
private fun FinanceChips(labels:List<String>, selected:Int, choose:(Int)->Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { i,name -> FilterChip(selected==i,{choose(i)},{Text(name)}) }
    }
}

@Composable
fun FinanceScreen(app:Atlas) {
    var tab by remember { mutableIntStateOf(0) }
    var revision by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("") }
    var response by remember(tab,app.wallet.address) { mutableStateOf<JSONObject?>(null) }
    var saving by remember { mutableStateOf(false) }
    var csv by remember { mutableStateOf("") }
    var scope by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var page by remember(scope,query) { mutableIntStateOf(1) }
    val jobs=rememberCoroutineScope()
    val endpoint=if(tab==1) "/finance/yields?scope="+listOf("solana","all","saved")[scope]+"&search="+enc(query)+"&page="+page else "/finance"
    LaunchedEffect(endpoint,revision,app.wallet.address,tab) {
        status=""
        if(tab==3) return@LaunchedEffect
        if(tab==1 && query.isNotEmpty()) delay(350)
        try {
            val next=app.api(endpoint)
            if(tab==1 && next.getJSONArray("items").length()==0 && page>1) page--
            else response=next
        }
        catch(e:CancellationException){throw e}
        catch(e:Exception){status=e.message?:"Unavailable";response=null}
    }
    fun submit(body:JSONObject, yields:Boolean=false){
        if(saving)return
        saving=true
        jobs.launch {
            try {
                app.api(if(yields) "/finance/yields" else "/finance",body)
                if(body.has("csv")) csv=""
                revision++
            }catch(e:CancellationException){throw e}
            catch(e:Exception){app.message(e.message?:"Unavailable")}
            finally{saving=false}
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal=18.dp)) {
        FinanceChips(listOf("Risk","Yield","Exchanges","Records"),tab){tab=it}
        if(tab==1){
            OutlinedTextField(query,{query=it.take(50)},modifier=Modifier.fillMaxWidth(),singleLine=true,
                label={Text("Asset, protocol or chain")})
            FinanceChips(listOf("Solana","All chains","Saved"),scope){scope=it}
        }
        val report=response
        val reportTab=tab
        if(tab==3)key(app.wallet.address){FinanceRecords(app)}
        else if(status.isNotEmpty()){
            Caption(status)
            TextButton({revision++}){Text("Retry")}
        } else if(report==null) Loading()
        else key(tab,report.optInt("page",1)){
            LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(vertical=12.dp),
                       verticalArrangement=Arrangement.spacedBy(12.dp)){
                when(reportTab){
                    0 -> {
                        val rows=report.getJSONArray("rows").objects()
                        val total=report.getDouble("total")
                        item {
                            AtlasCard {
                                Caption("Priced long positions · USD")
                                Heading(usd(total))
                                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                                    Column { Caption("Largest"); Text(rate(100*(rows.firstOrNull()?.optDouble("weight")?:Double.NaN))) }
                                    Column { Caption("Top three"); Text(rate(if(total>0)100*report.getDouble("top3") else Double.NaN)) }
                                    Column { Caption("HHI · 10k"); Text(if(total>0)report.getInt("hhi").toString() else "—") }
                                }
                                report.optString("warning").takeIf{it.isNotBlank()}?.let{Caption(it)}
                                if(report.getInt("excluded")>0) Caption("${report.getInt("excluded")} excluded · unpriced or nonpositive")
                                if(report.getJSONArray("exchanges").length()>0) Caption("Includes exchange snapshots")
                            }
                        }
                        if(rows.isEmpty())item{Action("Portfolio"){app.go("portfolio")}}
                        else {
                            item { StressCard(rows,total) }
                            item { key(revision){FinanceHistoryRisk(app)} }
                            item { Heading("Concentration") }
                            items(rows){row->
                                val a=Asset.from(row.getJSONObject("asset"))
                                val weight=row.getDouble("weight")
                                Column(verticalArrangement=Arrangement.spacedBy(5.dp)){
                                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                        Column(Modifier.weight(1f)){
                                            Text(a.symbol,maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.SemiBold)
                                            Caption(usd(row.getDouble("valueUsd"))+"  ·  "+ rate(100*weight))
                                        }
                                        if(a.id=="solana" || (a.network=="solana" && a.address.isNotBlank())){
                                            TextButton({app.go("swap",a)}){Text("Swap")}
                                        }
                                    }
                                    Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(Line)){
                                        Box(Modifier.fillMaxWidth(weight.toFloat().coerceIn(0f,1f)).fillMaxHeight().background(Mint))
                                    }
                                }
                            }
                        }
                    }
                    1 -> {
                        val pools=report.getJSONArray("items").objects()
                        item{Caption("DefiLlama · ${stamp(report)} · ${report.getInt("count")} by TVL")}
                        if(report.getInt("count")>60) item{
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
                                TextButton(onClick={page--},enabled=page>1 && page==report.getInt("page")){Text("Previous")}
                                Caption("Page ${report.getInt("page")} of ${(report.getInt("count")+59)/60}")
                                TextButton(onClick={page++},enabled=page*60<report.getInt("count") && page==report.getInt("page")){Text("Next")}
                            }
                        }
                        items(pools,key={it.getString("pool")}){pool->
                            AtlasCard {
                                Row(verticalAlignment=Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(pool.getString("symbol"),fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
                                        Caption(pool.getString("project")+" · "+pool.getString("chain"))
                                    }
                                    val saved=pool.getBoolean("saved")
                                    TextButton(onClick={submit(JSONObject().put("pool",pool.getString("pool")).put("saved",!saved),true)},enabled=!saving){
                                        Text(if(saved)"Unsave" else "Save")
                                    }
                                }
                                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                                    Column {Caption("APY");Text(rate(pool.optDouble("apy")),color=Mint)}
                                    Column {Caption("30d avg");Text(rate(pool.optDouble("apyMean30d")))}
                                    Column {Caption("TVL");Text(money(pool.optDouble("tvlUsd")))}
                                }
                                Caption("Base "+rate(pool.optDouble("apyBase"))+" · Rewards "+rate(pool.optDouble("apyReward")))
                                if(pool.optString("ilRisk")=="yes") Text("Impermanent loss exposure",color=Coral,fontSize=13.sp)
                                FinancePoolDetail(app,pool)
                            }
                        }
                    }
                    2 -> {
                        item {
                            AtlasCard {
                                Caption("Read-only balances")
                                val allowed=report.optJSONArray("available")
                                for(venue in listOf("Binance","Coinbase","Kraken","OKX")){
                                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
                                        Text(venue,fontWeight=FontWeight.SemiBold)
                                        if((0 until (allowed?.length()?:0)).any{allowed?.optString(it)==venue})
                                            TextButton(onClick={submit(JSONObject().put("venue",venue))}, enabled=!saving){Text("Sync balances")}
                                        else Caption("Not connected")
                                    }
                                }
                            }
                        }
                        item {
                            AtlasCard {
                                Heading("Balance snapshot")
                                OutlinedTextField(csv,{csv=it.take(12001)},modifier=Modifier.fillMaxWidth(),minLines=2,maxLines=5,
                                    label={Text("CSV · CoinGecko ID, quantity")})
                                Action(if(report.getJSONArray("exchanges").objects().any{it.optString("venue")=="CSV"})"Replace snapshot" else "Import snapshot",
                                    csv.isNotBlank() && !saving){submit(JSONObject().put("venue","CSV").put("csv",csv))}
                            }
                        }
                        report.getJSONArray("exchanges").objects().forEach{snapshot->
                            val venue=snapshot.getString("venue")
                            item{
                                Row(verticalAlignment=Alignment.CenterVertically){
                                    Column(Modifier.weight(1f)){Heading(venue);Caption(stamp(snapshot))}
                                    TextButton(onClick={submit(JSONObject().put("venue",venue).put("remove",true))},enabled=!saving){Text("Remove",color=Coral)}
                                }
                            }
                            items(snapshot.getJSONArray("items").objects()){row->
                                val asset=Asset.from(row.getJSONObject("asset"))
                                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                                    Column(Modifier.weight(1f)){Text(asset.symbol);Caption(row.getString("quantity"))}
                                    Text(usd(row.optDouble("valueUsd")))
                                }
                            }
                        }
                    }
                }
                item{TextButton(onClick={revision++},enabled=!saving){Text("Refresh")}}
            }
        }
    }
}

@Composable
private fun StressCard(rows:List<JSONObject>,total:Double) {
    val universe=rows.filter{it.getJSONObject("asset").optString("type")!="cash"}
    if(universe.isEmpty())return
    var selected by remember(rows) { mutableIntStateOf(0) }
    var shock by remember { mutableFloatStateOf(-20f) }
    val index=selected.coerceIn(0,universe.size)
    val exposed=if(index==0)universe.sumOf{it.getDouble("valueUsd")}else universe[index-1].getDouble("valueUsd")
    val delta=exposed*shock/100
    AtlasCard {
        Heading("Stress test")
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            item{ FilterChip(index==0,{selected=0},{Text("All except cash")}) }
            items(universe.size){i->
                val a=Asset.from(universe[i].getJSONObject("asset"))
                val label=if(a.type=="token")a.symbol+" · "+a.address.takeLast(5) else a.symbol
                FilterChip(index==i+1,{selected=i+1},{Text(label)})
            }
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
            Caption("Price shock")
            Text(pct(shock.toDouble()))
        }
        Slider(shock,{shock=it.roundToInt().toFloat()},valueRange=-100f..100f)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
            Column { Caption("Scenario");Text(usd(total+delta),fontWeight=FontWeight.Bold) }
            Column(horizontalAlignment=Alignment.End) { Caption("Change");Text(usd(delta)+" · "+pct(100*delta/total),color=if(delta<0)Coral else Mint) }
        }
    }
}
