package com.atlascalls.app

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

private const val oneDayMs = 86400000L
private val periods = listOf("Target","Daily","Weekly","30 days")
private val days = listOf(0L,1L,7L,30L)

@Composable
internal fun SwapChips(options:List<String>, current:Int, enabled:Boolean, select:(Int)->Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        options.forEachIndexed { i,v ->
            FilterChip(current==i,{select(i)},{Text(v)},enabled=enabled)
        }
    }
}

@Composable
private fun DecimalField(label:String,value:String,enabled:Boolean,onChange:(String)->Unit) {
    OutlinedTextField(value,{ if(it.length<=38 && it.matches(Regex("[0-9]*[.]?[0-9]*")))onChange(it) },
        label={Text(label)},modifier=Modifier.fillMaxWidth(),singleLine=true,enabled=enabled,
        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal))
}

@Composable
internal fun SwapOrders(app:Atlas, pay:String, receive:String, amount:String, bps:Int,
    label:(String)->String, focus:String, clear:()->Unit, select:(JSONObject)->Unit) {
    val context=app.activity
    val scope=rememberCoroutineScope()
    val uri=LocalUriHandler.current
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){}
    var mode by remember { mutableIntStateOf(0) }
    var target by remember(pay,receive,amount) { mutableStateOf("") }
    var orders by remember { mutableStateOf(emptyList<JSONObject>()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    fun refresh(body:JSONObject?=null) {
        if(busy)return
        busy=true
        error=""
        scope.launch {
            try {
                val response=app.api("/orders",body)
                orders=response.getJSONArray("plans").objects()
                if(response.optBoolean("partial"))error="Some transaction statuses could not be refreshed"
                if(body!=null && !body.has("remove")){
                    target=""
                    scheduleAtlasChecks(context)
                    if(Build.VERSION.SDK_INT>=33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
                        permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }catch(e:CancellationException){throw e}
            catch(e:Exception){error=e.message?:"Reminder unavailable"}
            finally{busy=false}
        }
    }
    LaunchedEffect(focus){refresh()}
    if(focus.isNotBlank()) TextButton({clear()}){Text("All reminders")}
    else {
        SwapChips(periods,mode,!busy){mode=it}
        if(mode==0)DecimalField("Minimum receive · "+label(receive),target,!busy){target=it}
        Caption("Reminder only · Each swap requires wallet approval")
        Action("Save "+periods[mode].lowercase()+" reminder",
            !busy&&amount.isNotBlank()&&pay!=receive&&receive.isNotBlank()&&pay.isNotBlank()&&(mode!=0||target.isNotBlank())) {
            refresh(JSONObject().put("inputMint",pay).put("outputMint",receive)
                .put("amount",if(amount.startsWith("."))"0"+amount else amount)
                .put("target",if(target.startsWith("."))"0"+target else target)
                .put("slippageBps",bps).put("cadence",days[mode]*oneDayMs))
        }
    }
    if(error.isNotEmpty())Text(error,color=Coral)
    if(busy)Loading()
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Box(Modifier.weight(1f)){Heading(if(focus.isEmpty())"Saved reminders" else "Swap reminder")}
        TextButton({refresh()},enabled=!busy){Text("Refresh")}
    }
    val visible=orders.filter{focus.isBlank()||it.optString("id")==focus}
    if(!busy&&visible.isEmpty()&&error.isBlank())Caption(if(focus.isBlank())"No reminders yet" else "Reminder no longer available")
    visible.forEach { x ->
        val state=x.getString("status")
        val output=label(x.getString("outputMint"))
        val cadence=x.getLong("cadence")
        AtlasCard {
            Heading(x.getString("amount")+" "+label(x.getString("inputMint"))+" → "+output)
            Caption("Solana · " + shortMint(x.getString("inputMint")) + " → " + shortMint(x.getString("outputMint")))
            if(cadence>0){
                Caption(periods[days.indexOf(cadence/oneDayMs)]+" · "+DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date(x.getLong("due"))))
            }else Caption("Minimum "+x.getString("target")+" "+output)
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Caption(if(state=="Active"&&x.optInt("triggered")==1)"Ready for review" else state)
                Spacer(Modifier.weight(1f))
                if(state=="Active")TextButton(enabled=!busy && x.getLong("due")<=System.currentTimeMillis(),onClick={select(x)}){Text("Review")}
                if(state !in setOf("Pending","Submitted","Uncertain"))TextButton(enabled=!busy,onClick={refresh(JSONObject().put("remove",x.getString("id")))}){Text("Remove",color=Coral)}
            }
            if(!x.isNull("signature"))TextButton({uri.openUri("https://explorer.solana.com/tx/"+x.getString("signature"))}){Text("Transaction ↗")}
        }
    }
}

@Composable
internal fun BridgeScreen(app:Atlas) {
    val scope=rememberCoroutineScope()
    val chains=listOf("Base","Ethereum","Arbitrum")
    var destination by remember { mutableIntStateOf(0) }
    var amount by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var data by remember(amount,destination){ mutableStateOf<JSONObject?>(null) }
    var error by remember(amount,destination){ mutableStateOf("") }
    var expired by remember(data){ mutableStateOf(false) }
    LaunchedEffect(data){
        val result=data?:return@LaunchedEffect
        delay((result.getLong("expires")-System.currentTimeMillis()).coerceAtLeast(0L))
        expired=true
    }
    AtlasCard {
        Heading("USDC · Solana")
        DecimalField("Amount",amount,!busy){amount=it}
        Caption("Destination")
        SwapChips(chains,destination,!busy){destination=it}
        Caption("LI.FI · Quotes only · 0.5% slippage · 0.10% Atlas fee included")
    }
    Action(if(busy)"Comparing…" else "Compare bridges",!busy&&amount.isNotBlank()){
        busy=true
        data=null
        error=""
        scope.launch{
            try{
                data=app.api("/swap/bridge",JSONObject().put("amount",if(amount.startsWith("."))"0"+amount else amount)
                    .put("chain",chains[destination]))
            }catch(e:CancellationException){throw e}
            catch(e:Exception){error=e.message?:"Routes unavailable"}
            finally{busy=false}
        }
    }
    if(error.isNotEmpty())Text(error,color=Coral)
    data?.let{q->
        if(expired)Caption("Quotes expired")
        else{
            Caption("Estimated Atlas fee · "+q.getString("fee")+" USDC included")
            q.getJSONArray("routes").objects().forEach{r->
                AtlasCard{
                    Caption(r.getString("via")+" · "+chains[destination])
                    Heading(r.getString("output")+" USDC")
                    Caption("Minimum "+r.getString("minimum")+" USDC")
                    if(!r.isNull("gas"))Caption("Gas estimate "+usd(r.optDouble("gas")))
                }
            }
        }
    }
}
