package com.atlascalls.app

import android.Manifest
import androidx.compose.material.icons.filled.Notifications
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit

private const val channelId = "atlas_price_rules"
private const val workName = "atlas_price_checks"

fun scheduleAtlasChecks(context: Context) {
    val manager = WorkManager.getInstance(context)
    val work = PeriodicWorkRequestBuilder<PriceAlertWorker>(15, TimeUnit.MINUTES)
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .build()
    manager.enqueueUniquePeriodicWork(workName, ExistingPeriodicWorkPolicy.KEEP, work)
}

private fun canNotify(context: Context): Boolean {
    val manager = context.getSystemService(NotificationManager::class.java)
    return manager.areNotificationsEnabled() && manager.getNotificationChannel(channelId)?.importance != NotificationManager.IMPORTANCE_NONE
}

private fun priceDelivery(context:Context):String{
    val p=preferences(context)
    return when{
        p.mode("price")=="Off"->"Price targets off"
        !p.getBoolean("enabled",true)||!canNotify(context)->"Inbox only"
        p.mode("price")=="Digest"->"Daily digest"
        p.pushOn()&&p.getBoolean("registered",false)->"Push registered"
        else->"Background checks · 15 min or longer"
    }
}

private fun JSONObject.ruleLabel(): String {
    val asset = Asset.from(getJSONObject("asset"))
    val comparator = if (optString("direction") == "above") "≥" else "≤"
    return "${asset.symbol.uppercase()} $comparator $${decimalLabel(optDouble("target"))}"
}

private fun localTime(ms: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ms))

@SuppressLint("MissingPermission")
@Synchronized
internal fun markEvents(context:Context,events:List<JSONObject>,foreground:Boolean){
    Inbox.accept(context,events.map{row->
        if(!row.has("title"))row.put("title",row.ruleLabel()).put("body",row.dailyMoney("price")+" · CoinGecko").put("kind","price")
        else if(row.text("kind").isBlank())row.put("kind",when{
            Regex("swap due|limit reached",RegexOption.IGNORE_CASE).containsMatchIn(row.text("title"))->"order"
            Regex("premium|discount",RegexOption.IGNORE_CASE).containsMatchIn(row.text("title"))->"rwa"
            else->"whale"
        })
        row
    },foreground)
}

fun scheduleCallReview(context: Context,call:JSONObject) {
    val delay=(call.getLong("dueAt")-System.currentTimeMillis()).coerceAtLeast(0)
    val task=androidx.work.OneTimeWorkRequestBuilder<CallReviewWorker>()
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL,60,TimeUnit.SECONDS)
        .setInputData(androidx.work.workDataOf("call" to call.getString("id")))
        .setInitialDelay(delay,TimeUnit.MILLISECONDS).build()
    WorkManager.getInstance(context).enqueueUniqueWork("review-"+call.getString("id"),androidx.work.ExistingWorkPolicy.KEEP,task)
}

class CallReviewWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context,params) {
    override suspend fun doWork():Result {
        val callId=inputData.getString("call").orEmpty()
        if(callId.isEmpty())return Result.success()
        if(attempt{reviewSignedCall(applicationContext,callId)}==true)return Result.success()
        return if(runAttemptCount<14)Result.retry() else Result.failure()
    }
}

class PriceAlertWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        return try {
            NoticeSync.check(applicationContext,inputData.getBoolean("wake",false))
            Result.success()
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { if (runAttemptCount < 2) Result.retry() else Result.failure() }
    }
}

@Composable
fun PriceRulesScreen(app: Atlas) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var rules by remember { mutableStateOf(emptyList<JSONObject>()) }

    var events by remember { mutableStateOf(emptyList<JSONObject>()) }
    var revision by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var enabled by remember { mutableStateOf(canNotify(context)) }
    val muted=preferences(context).mode("price")=="Off"
    var editing by remember { mutableStateOf(false) }
    var id by remember { mutableStateOf("") }
    var asset by remember { mutableStateOf(app.asset) }
    var threshold by remember { mutableStateOf("") }
    var above by remember { mutableStateOf(true) }
    var deleting by remember { mutableStateOf<JSONObject?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        enabled = granted && canNotify(context)
    }
    val preferences = remember(context) { context.getSharedPreferences(workName, Context.MODE_PRIVATE) }
    fun prompt() {
        if (Build.VERSION.SDK_INT >= 33 && !preferences.getBoolean("requested", false)) {
            preferences.edit().putBoolean("requested", true).apply()
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }
    }
    LifecycleResumeEffect(Unit) {
        enabled = canNotify(context)
        onPauseOrDispose { }
    }
    fun render(report: JSONObject) {
        rules = report.getJSONArray("rules").objects()
        events = report.getJSONArray("events").objects()
        if (rules.any { it.optBoolean("active") }) scheduleAtlasChecks(context)
        markEvents(context, events, true)
        status = if (report.optInt("unavailable") > 0) "Some prices unavailable" else ""
    }
    LaunchedEffect(revision) {
        busy = true
        try { render(if(muted)app.api("/alerts") else app.api("/alerts/evaluate", JSONObject())) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            try { render(app.api("/alerts")) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { }
            status = "Price check unavailable"
        } finally { busy = false }
    }
    fun update(body: JSONObject) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val creating = editing
                val response=app.api("/alerts", body)
                render(response)
                if(response.optBoolean("existing"))app.message("Matching alert active")
                deleting = null
                editing = false
                if (creating) {
                    if (!enabled && Build.VERSION.SDK_INT >= 33 && !preferences.getBoolean("requested", false)) prompt()
                    revision++
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { app.message(e.message ?: "Rule unavailable") }
            finally { busy = false }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                if(muted)TextButton({app.alertPage=2}){Text("Price targets off · Settings")}
                else{
                    Button(enabled = !busy, onClick = { id=""; asset=app.asset; above=true; threshold=""; editing=true }) { Text("New alert") }
                    TextButton(enabled = !busy, onClick = { revision++ }) { Text("Check now") }
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Mint)
            if (status.isNotEmpty()) Text(status, color = Coral)
            if (rules.isNotEmpty()) {
                if (!enabled&&!muted) TextButton(onClick = { prompt() }) { Text("Enable notifications") }
                TextButton({app.alertPage=2}){Text(priceDelivery(context))}
            }
        }
        if (rules.isEmpty() && !busy && status.isEmpty()) item { Caption("No price alerts") }
        items(rules, key = { it.getString("id") }) { rule ->
            AtlasCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f).clickable { app.go("asset", Asset.from(rule.getJSONObject("asset"))) }) {
                        Text(rule.ruleLabel(), fontWeight = FontWeight.SemiBold, color = Ink)
                        val stamp = rule.optLong("checked")
                        Caption(if (stamp > 0) "${rule.dailyMoney("last")} · ${localTime(stamp)}" else "Pending")
                    }
                    Switch(checked = rule.optBoolean("active"), enabled = !busy, onCheckedChange = {
                        update(JSONObject().put("id", rule.getString("id")).put("active", it))
                    })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val state = when {
                        !rule.optBoolean("active") -> "Paused"
                        muted -> "Muted"
                        rule.optBoolean("inside") -> "Reached"
                        else -> "Watching"
                    }
                    Caption(state)
                    Spacer(Modifier.weight(1f))
                    TextButton(enabled = !busy, onClick = {
                        id = rule.getString("id")
                        asset = Asset.from(rule.getJSONObject("asset"))
                        above = rule.optString("direction") == "above"
                        threshold = decimalLabel(rule.getDouble("target"))
                        editing = true
                    }) { Text("Edit") }
                    TextButton(enabled = !busy, onClick = { deleting = rule }) { Text("Delete", color = Coral) }
                }
            }
        }
    }
    if (editing) AlertDialog(
        onDismissRequest = { if (!busy) editing = false }, title = { Text(if (id.isBlank()) "Price alert" else "Edit alert") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (id.isBlank()) DailyAssetPicker(app, asset) { asset = it }
                else Text(asset.name)
                Caption(priceDelivery(context))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilterChip(above, onClick = { above = true }, label = { Text("At or above") })
                    FilterChip(!above, onClick = { above = false }, label = { Text("At or below") })
                }
                OutlinedTextField(threshold, onValueChange = { threshold = it.replace(',', '.').take(48) }, singleLine = true,
                    label = { Text("Target · USD") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            }
        },
        confirmButton = {
            val target = threshold.toDoubleOrNull()
            TextButton(enabled = !busy && !muted && target != null && target > 0 && target < 1e30, onClick = {
                update(JSONObject().put("id", id).put("asset", asset.json()).put("target", target)
                    .put("direction", if (above) "above" else "below"))
            }) { Text("Save") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { editing = false }) { Text("Cancel") } }
    )
    deleting?.let { rule ->
        AlertDialog(onDismissRequest = { if (!busy) deleting = null }, title = { Text("Delete alert?") },
            text = { Text(rule.ruleLabel()) },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                update(JSONObject().put("id", rule.getString("id")).put("remove", true))
            }) { Text("Delete", color = Coral) } },
            dismissButton = { TextButton(enabled = !busy, onClick = { deleting = null }) { Text("Cancel") } })
    }
}
internal fun presetPrice(price:Double,change:Int):String {
    val result=java.math.BigDecimal.valueOf(price)
        .multiply(java.math.BigDecimal.valueOf(100L+change)).movePointLeft(2)
    val places=maxOf(2,5-result.precision()+result.scale())
    return result.setScale(places,java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
}

@Composable fun TokenAlert(app:Atlas,asset:Asset,currentPrice:Double){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var open by remember {mutableStateOf(false)}
    var price by remember {mutableDoubleStateOf(Double.NaN)}
    var target by remember {mutableStateOf("")}
    var above by remember {mutableStateOf(true)}
    var saving by remember {mutableStateOf(false)}
    var error by remember {mutableStateOf("")}
    var matches by remember(asset){mutableStateOf<List<JSONObject>>(emptyList())}
    var loaded by remember(asset){mutableStateOf(false)}
    fun sync(data:JSONObject){
        matches=data.list("rules").filter{it.asset()?.dailyKey()==asset.dailyKey()}
        loaded=true
    }
    LaunchedEffect(asset,open){attempt{request("/alerts")}?.let{sync(it)}}
    val draft=app.discoveryState.alertDraft
    LaunchedEffect(draft,asset){
        if(draft!=null&&draft.asset.dailyKey()==asset.dailyKey()){
            price=currentPrice
            above=draft.above
            target=java.math.BigDecimal.valueOf(draft.target).stripTrailingZeros().toPlainString()
            error=""
            open=true
            app.discoveryState.alertDraft=null
        }
    }
    val muted=preferences(context).mode("price")=="Off"
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ ok->
        if(!ok)app.message("Alert saved · Notifications off")
    }
    OutlinedButton(onClick={
        price=currentPrice;target="";above=true;error="";open=true
    }){
        Icon(androidx.compose.material.icons.Icons.Default.Notifications,null,Modifier.size(17.dp))
        Spacer(Modifier.width(6.dp))
        Text(when{
            muted->"Alerts off"
            matches.isEmpty()->"Set alert"
            matches.none{it.optBoolean("active")}->"Alerts paused"
            else->"Alerts · "+matches.count{it.optBoolean("active")}
        })
    }
    if(!open)return
    val value=target.toDoubleOrNull()
    val valid=value!=null&&value>0&&value<1e30
    LaunchedEffect(currentPrice){
        if(!price.isFinite()&&currentPrice>0)price=currentPrice
    }
    AlertDialog(onDismissRequest={if(!saving)open=false},
        title={Text(asset.symbol+" price alert")},
        text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Caption(asset.name)
            if(asset.address.isNotEmpty())Caption(asset.network+" · "+asset.address.take(6)+"…"+asset.address.takeLast(6))
            Text("Price · "+usd(price),fontWeight=FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                FilterChip(above,{above=true;target=""},{Text("At or above")},enabled=!saving)
                FilterChip(!above,{above=false;target=""},{Text("At or below")},enabled=!saving)
            }
            OutlinedTextField(target,{target=it.replace(',','.').take(48)},enabled=!saving,modifier=Modifier.fillMaxWidth(),
                label={Text("Target price · USD")},singleLine=true,
                keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal))
            if(price>0&&price.isFinite())Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                listOf(5,10,20).forEach{percent->
                    AssistChip(onClick={
                        target=presetPrice(price,if(above)percent else -percent)
                    },label={Text((if(above)"+" else "−")+percent+"%")},enabled=!saving)
                }
            }
            if(valid&&price.isFinite()&&(if(above)price>=value!! else price<=value!!))Caption("Already at this threshold")
            Text(priceDelivery(context),color=if(muted)Coral else Muted)
            matches.take(3).forEach{rule->
                Caption(rule.ruleLabel()+if(rule.optBoolean("active"))"" else " · Paused")
            }
            if(error.isNotEmpty())Text(error,color=Coral)
            if(muted)TextButton({open=false;app.tab("alerts");app.alertPage=2}){Text("Delivery settings")}
            if(matches.isNotEmpty()||!loaded)TextButton({open=false;app.tab("alerts");app.alertPage=1},enabled=!saving){Text("Manage alerts")}
        }},
        confirmButton={TextButton(onClick={
            if(!saving&&value!=null){
                saving=true;error=""
                scope.launch {
                    try{
                        val data=request("/alerts",JSONObject().put("asset",asset.json()).put("direction",if(above)"above" else "below").put("target",value))
                        sync(data)
                        open=false
                        scheduleAtlasChecks(context)
                        refreshInbox(context)
                        val prefs=context.getSharedPreferences(workName,Context.MODE_PRIVATE)
                        if(!canNotify(context)&&Build.VERSION.SDK_INT>=33&&!prefs.getBoolean("requested",false)){
                            prefs.edit().putBoolean("requested",true).apply()
                            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                        app.message((if(data.optBoolean("existing"))"Matching alert active" else "Alert saved")+" · "+priceDelivery(context))
                    }catch(e:CancellationException){throw e}
                    catch(e:Exception){error=e.message?:"Could not save alert"}
                    finally{saving=false}
                }
            }
        },enabled=valid&&!saving&&!muted){Text(if(saving)"Saving…" else "Save alert")}},
        dismissButton={TextButton({open=false},enabled=!saving){Text("Cancel")}}
    )
}
