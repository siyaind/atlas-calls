package com.atlascalls.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

@Composable
internal fun FinanceHistoryRisk(app: Atlas) {
    var open by remember { mutableStateOf(false) }
    AtlasCard {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
            Heading("Historical risk")
            TextButton({open=!open}){Text(if(open)"Close" else "Analyze")}
        }
        if(open) Load("/finance/risk",app){ r->
            Caption("90d · Current weights · ${r.getInt("days")} daily returns")
            Caption("Coverage "+financeRate(100*r.getDouble("coverage")))
            if(r.has("volatility")){
                val symbols=r.getJSONArray("assets")
                Caption((0 until symbols.length()).joinToString(" · "){symbols.getString(it)})
                listOf("Annualized volatility" to "volatility","Worst day" to "worst",
                    "1d VaR · 95%" to "var95","1d expected shortfall · 95%" to "tail95").forEach{(label,k)->
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                        Caption(label)
                        Text(financeRate(100*r.getDouble(k)),fontWeight=FontWeight.SemiBold)
                    }
                }
            }else Caption("Insufficient common history")
        }
    }
}

@Composable
internal fun FinancePoolDetail(app: Atlas, pool: JSONObject){
    var open by remember(pool.getString("pool")){mutableStateOf(false)}
    TextButton({open=!open}){Text(if(open)"Close" else "History & alternatives")}
    if(open) Load("/finance/pool?pool="+enc(pool.getString("pool")),app){r->
        val history=r.getJSONArray("history").objects()
        if(history.size>1){
            val date=DateTimeFormatter.ofPattern("dd MMM").withZone(ZoneOffset.UTC)
            Caption("APY · "+date.format(Instant.ofEpochMilli(history.first().getLong("at")))+" – "+
                date.format(Instant.ofEpochMilli(history.last().getLong("at"))))
            Box(Modifier.fillMaxWidth().height(92.dp)){Chart(history.map{it.getDouble("apy")})}
        }else Caption("History unavailable")
        val options=r.getJSONArray("alternatives").objects()
        if(options.isEmpty()) Caption("No comparable higher 30d APY")
        else{
            Text("Same asset · Higher 30d APY",fontWeight=FontWeight.SemiBold)
            options.forEach { option->
                HorizontalDivider(color=Line)
                Text(option.getString("project")+" · "+option.getString("symbol"))
                Caption("30d "+financeRate(option.optDouble("apyMean30d"))+" · Base "+
                    financeRate(option.optDouble("apyBase"))+" · TVL "+money(option.optDouble("tvlUsd")))
            }
        }
    }
}

@Composable
internal fun FinanceRecords(app: Atlas){
    val current=LocalDate.now(ZoneOffset.UTC).year
    var year by remember { mutableIntStateOf(current) }
    var revision by remember { mutableIntStateOf(0) }
    var dialog by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf("") }
    var trades by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var pendingCsv by remember { mutableStateOf<String?>(null) }
    val jobs=rememberCoroutineScope()
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")){uri->
        val data=pendingCsv
        pendingCsv=null
        if(uri!=null && data!=null)jobs.launch{
            try{
                withContext(Dispatchers.IO){
                    checkNotNull(app.activity.contentResolver.openOutputStream(uri,"wt")).bufferedWriter().use{it.write(data)}
                }
                app.message("Records exported")
            }catch(e:CancellationException){throw e}
            catch(_:Exception){app.message("Export failed")}
        }else if(uri!=null)app.message("Export expired")
    }
    fun submit(body:JSONObject){
        if(working)return
        working=true
        jobs.launch{
            try{
                app.api("/finance/records",body)
                if(body.has("day"))year=body.getString("day").take(4).toInt()
                remove=""
                dialog=false
                revision++
            }catch(e:CancellationException){throw e}
            catch(e:Exception){app.message(e.message?:"Could not save entry")}
            finally{working=false}
        }
    }
    val path="/finance/records?year="+year
    Column(Modifier.fillMaxSize()){
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
            TextButton(onClick={year--},enabled=year>2009&&!working){Text("Previous")}
            Heading(year.toString())
            TextButton(onClick={year++},enabled=year<current&&!working){Text("Next")}
        }
        key(revision,year){
            Load(path,app){data->
                val records=data.getJSONArray("rows").objects()
                val months=data.getJSONArray("monthly").objects()
                val high=months.maxOf{it.getDouble("usd")}
                LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(vertical=12.dp),
                    verticalArrangement=Arrangement.spacedBy(12.dp)){
                    item {
                        AtlasCard {
                            Caption("Recorded yield · Gross USD")
                            Heading(usd(data.getDouble("gross")))
                            if(high>0)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp)){
                                months.forEachIndexed{i,m->
                                    val fraction=m.getDouble("usd")/high
                                    Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally) {
                                        Box(Modifier.fillMaxWidth().height(64.dp),contentAlignment=Alignment.BottomCenter){
                                            Box(Modifier.fillMaxWidth().height((2+62*fraction).dp).background(if(fraction>0)Mint else Line,RoundedCornerShape(3.dp)))
                                        }
                                        Text("JFMAMJJASOND"[i].toString(),fontSize=10.sp,color=Muted)
                                    }
                                }
                            }
                            val unknown=data.getInt("unpriced")
                            if(unknown>0)Caption("$unknown yield entries without USD")
                            Action("Add record",!working){dialog=true}
                        }
                    }
                    item {
                        AtlasCard {
                            Heading("Annual CSV")
                            Caption("${records.size} manual records · UTC · "+if(app.wallet.address.isBlank())"Device" else "Wallet")
                            if(app.wallet.address.isNotBlank()){
                                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
                                    Caption("Include indexed Solana swaps")
                                    Switch(checked=trades,onCheckedChange={trades=it},enabled=!working)
                                }
                            }
                            OutlinedButton(onClick={
                                working=true
                                jobs.launch {
                                    try{
                                        val report=app.api(path+"&export=csv&wallet="+trades)
                                        pendingCsv=report.getString("csv")
                                        save.launch("Atlas-Records-$year.csv")
                                    }catch(e:CancellationException){throw e}
                                    catch(e:Exception){app.message(e.message?:"Export failed")}
                                    finally{working=false}
                                }
                            },enabled=!working&&(trades||records.isNotEmpty()),modifier=Modifier.fillMaxWidth()){
                                Text(if(working)"Working…" else "Export records")
                            }
                        }
                    }
                    items(records,key={it.getString("id")}){r->
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                            Column(Modifier.weight(1f)){
                                Text(r.getString("kind")+" · "+r.getString("amount")+" "+r.getString("asset"),fontWeight=FontWeight.SemiBold)
                                Caption(r.getString("day")+" · "+usd(r.optDouble("usd")))
                                if(!r.isNull("source"))Caption(r.getString("source"))
                            }
                            TextButton(onClick={remove=r.getString("id")},enabled=!working){Text("Remove",color=Coral)}
                        }
                    }
                }
            }
        }
    }
    if(dialog)FinanceEntry(working,year,{dialog=false},::submit)
    if(remove.isNotEmpty())AlertDialog(onDismissRequest={remove=""},title={Text("Remove record?")},
        confirmButton={TextButton(onClick={submit(JSONObject().put("remove",remove))},enabled=!working){Text("Remove",color=Coral)}},
        dismissButton={TextButton({remove=""}){Text("Cancel")}})
}

@Composable
private fun FinanceEntry(working:Boolean,year:Int,dismiss:()->Unit,submit:(JSONObject)->Unit){
    val values=remember{mutableStateMapOf("kind" to "Yield","day" to LocalDate.now(ZoneOffset.UTC).withYear(year).toString())}
    AlertDialog(onDismissRequest=dismiss,title={Text("New record")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                listOf("Yield","Buy","Sell","Transfer in","Transfer out","Fee").forEach{kind->
                    FilterChip(values["kind"]==kind,{values["kind"]=kind},{Text(kind)})
                }
            }
            for((key,label) in listOf("day" to "UTC date","asset" to "Asset","amount" to "Quantity","usd" to "Gross USD",
                "fee" to "Fee USD","source" to "Source","reference" to "Reference")){
                val decimal=key in listOf("amount","usd","fee")
                OutlinedTextField(values[key].orEmpty(),{values[key]=it.take(220)},label={Text(label)},singleLine=true,
                    keyboardOptions=KeyboardOptions(keyboardType=if(decimal)KeyboardType.Decimal else KeyboardType.Text))
            }
        }
    },confirmButton={TextButton(onClick={submit(JSONObject(values.toMap()))},enabled=!working){Text("Save")}},
        dismissButton={TextButton(dismiss){Text("Cancel")}})
}
