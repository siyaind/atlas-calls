package com.atlascalls.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private fun timeLabel(ms: Long): String = SimpleDateFormat("MMM d · HH:mm", Locale.getDefault()).format(Date(ms))
internal fun forecastLabel(value: String, benchmark: String):String = when {
    benchmark=="USD" -> if(value=="pass") "Fall in USD" else "Rise in USD"
    value=="pass" -> "Trail $benchmark"
    else -> "Beat $benchmark"
}

private fun outcomeLabel(call:JSONObject) = when {
    call.isNull("correct") -> "Tie"
    call.optBoolean("correct") -> "Correct"
    else -> "Incorrect"
}

private fun comparison(call:JSONObject):String {
    val delta=call.getDouble("edgePct")
    val symbol=call.optString("symbol").ifBlank { call.optJSONObject("asset")?.optString("symbol").orEmpty() }.uppercase()
    val base=call.getString("benchmark")
    val number=String.format(Locale.US,"%.2f",abs(delta))
    val gap=if(number=="0.00")"less than 0.01" else number
    return when {
        call.isNull("correct") -> "$symbol matched $base"
        base=="USD" -> "$symbol "+(if(delta>0)"rose" else "fell")+" $gap%"
        else -> "$symbol "+(if(delta>0)"beat" else "trailed")+" $base by $gap pp"
    }
}

// A review grants access only to the outcome of this installation’s exact
// decision. Opening the journal still requires a current wallet session.
internal suspend fun reviewSignedCall(c:android.content.Context,id:String):Boolean {
    val d=if(id.matches(Regex("[a-f0-9]{48}")))request("/calls/review",JSONObject().put("id",id)) else JSONObject()
    val status=d.optString("status")
    if(status=="pending")return false
    val event=when(status){
        "resolved" -> {
            check(d.getString("id")==id)
            val decision=forecastLabel(d.getString("decision"),d.getString("benchmark"))
            val title=d.getString("symbol").uppercase()+" · "+outcomeLabel(d)
            notice("review:$id","call",title,"$decision · ${d.getInt("hours")}h · "+comparison(d))
        }
        "unavailable" -> {
            Inbox.accept(c,listOf(notice("pending:$id","call",d.text("symbol")+" · Awaiting price",
                "${d.optInt("hours",1)}h vs ${d.text("benchmark")} · No reliable closing price yet").put("callId",id)))
            return false
        }
        else -> notice("review:$id","call","Paper decision due","Open your signed history to review the outcome.")
    }
    Inbox.accept(c,listOf(event.put("callId",id)))
    return true
}
private val durations = listOf(1,4,24)
private fun JSONObject.period() = "${optInt("hours",1)}h vs ${getString("benchmark")}"

@Composable
private fun DetailLine(label: String, value: String, color: Color = Ink) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { Caption(label) }
        Text(value, color = color, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    }
}

@Composable
private fun ReturnBar(label: String, value: Double, max: Double) {
    val color = if (value < 0) Coral else Mint
    DetailLine(label, pct(value), color)
    Canvas(Modifier.fillMaxWidth().height(12.dp)) {
        val origin = size.width / 2
        drawLine(Line, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 5.dp.toPx())
        drawLine(color, Offset(origin, size.height / 2),
            Offset(origin + (value / max).toFloat() * origin, size.height / 2), 5.dp.toPx())
        drawLine(Muted, Offset(origin, 0f), Offset(origin, size.height), 1.dp.toPx())
    }
}

@Composable
private fun ResultCard(call: JSONObject, onOpen: (() -> Unit)? = null) {
    val asset = Asset.from(call.getJSONObject("asset"))
    val status = call.getString("status")
    val replay = call.optBoolean("replay")
    val base = call.getString("benchmark")
    val delta = call.optDouble("edgePct")
    val display = when {
        replay -> "REPLAY"
        status == "unavailable" -> "AWAITING PRICE"
        status == "pending" && call.optLong("dueAt") <= System.currentTimeMillis() -> "DUE"
        status == "pending" -> "ACTIVE"
        else -> outcomeLabel(call).uppercase()
    }
    var proof by remember(call) { mutableStateOf(false) }
    AtlasCard(onClick = onOpen) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(asset.symbol.uppercase(), color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(display, color = when (display) {
                "INCORRECT" -> Coral
                "CORRECT", "ACTIVE" -> Mint
                else -> Muted
            }, fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 1.sp)
        }
        Caption(forecastLabel(call.getString("decision"),base) + "  ·  " + call.period() + "  ·  " + timeLabel(call.getLong("createdAt")))
        Spacer(Modifier.height(4.dp))
        if (status == "resolved" && delta.isFinite()) {
            val label = if (replay) when {
                call.isNull("correct") -> "Would have tied"
                call.optBoolean("correct") -> "Would have been correct"
                else -> "Would have been incorrect"
            } else null
            Text(listOfNotNull(label,comparison(call)).joinToString(" · "),color=Ink,fontWeight=FontWeight.SemiBold)
            val assetReturn = call.getDouble("returnPct")
            val benchmarkReturn = call.getDouble("solReturnPct")
            val limit = maxOf(abs(assetReturn), abs(benchmarkReturn), .001)
            ReturnBar(asset.symbol.uppercase(), assetReturn, limit)
            ReturnBar(base, benchmarkReturn, limit)
            HorizontalDivider(color = Line)
            DetailLine("Difference", String.format(Locale.US, "%+.2f pp", delta))
            DetailLine("Entry → close", usd(call.getDouble("entryUsd")) + " → " + usd(call.getDouble("exitUsd")))
            Caption("Observed · "+timeLabel(call.optLong("entryAt",call.getLong("createdAt")))+" → "+
                timeLabel(call.optLong("exitAt",call.getLong("dueAt"))))
            if (base!="USD" && !call.isNull("entryBenchmarkAt") && !call.isNull("exitBenchmarkAt")) {
                Caption(base+" · "+timeLabel(call.getLong("entryBenchmarkAt"))+" → "+timeLabel(call.getLong("exitBenchmarkAt")))
            }
            if(replay)Caption("Historical replay · Excluded from signed record")
        } else {
            DetailLine("Entry", usd(call.getDouble("entryUsd")))
            DetailLine("Review", timeLabel(call.getLong("dueAt")))
        }
        if (!replay) {
            call.optString("source").takeIf { it.isNotBlank() }?.let { Caption("Private source · $it") }
            call.optString("reason").takeIf { it.isNotBlank() }?.let { Text(it, color = Ink, fontSize = 14.sp) }
            TextButton(onClick = { proof = !proof }, contentPadding = PaddingValues(0.dp)) {
                Text(if (proof) "Hide signature" else "Signed · View proof", color = Mint)
            }
            if (proof) {
                SelectionContainer {
                    Text(call.optString("message") + "\n\n" + call.optString("signature"),
                        color = Muted, fontSize = 12.sp, lineHeight = 17.sp)
                }
            }
        }
    }
}

@Composable
fun CallsScreen(app: Atlas) {
    val scope = rememberCoroutineScope()
    val session = app.wallet.session
    val signedIn = session.isNotBlank()
    var history by remember(session) { mutableStateOf<List<JSONObject>>(emptyList()) }
    var filter by rememberSaveable { mutableStateOf("All") }
    var refresh by remember { mutableIntStateOf(0) }
    var error by remember(session) { mutableStateOf("") }
    var loading by remember(session) { mutableStateOf(signedIn) }
    var connecting by remember { mutableStateOf(false) }
    var replaying by remember { mutableStateOf(false) }
    var replay by remember { mutableStateOf<JSONObject?>(null) }
    var replayError by remember { mutableStateOf("") }
    val target = app.focusedCallId
    val scroll = rememberLazyListState()
    LaunchedEffect(replay) {
        if(replay!=null){
            withFrameNanos { }
            scroll.animateScrollToItem(1)
        }
    }
    LaunchedEffect(target,session) {
        if(target.isNotBlank())scroll.scrollToItem(0)
    }
    LaunchedEffect(session, refresh, target) {
        if (!signedIn) return@LaunchedEffect
        loading = true
        error = ""
        try {
            history = app.api("/calls").getJSONArray("calls").objects()
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "History unavailable" }
        finally { loading = false }
        val next = history.filter { it.optString("status") != "resolved" }.minOfOrNull {
            it.optLong("retryAt", it.optLong("dueAt"))
        }
        if (next != null) {
            delay((next - System.currentTimeMillis() + 1_000L).coerceAtLeast(15_000L))
            refresh++
        }
    }
    val periods = history.map { it.period() }.distinct()
    var selection by rememberSaveable { mutableStateOf("") }
    val period = selection.takeIf { it in periods }
    val selected = history.filter { period==null || it.period() == period }
    val scored = selected.filter { !it.isNull("correct") }
    val sources = scored.filter { it.optString("source").isNotBlank() }
        .groupBy { it.getString("source").lowercase(Locale.ROOT) }.values.sortedByDescending { it.size }
    val hits = scored.count { it.optBoolean("correct") }
    val focus = history.find{it.text("id")==target}
    val shown = selected.filter { when (filter) {
        "Active" -> it.text("status") == "pending"
        "Scored" -> it.text("status") == "resolved" && !it.isNull("correct")
        "Waiting" -> it.text("status") == "unavailable"
        "Ties" -> it.text("status") == "resolved" && it.isNull("correct")
        "Rise / beat" -> it.text("decision") == "follow"
        "Fall / trail" -> it.text("decision") == "pass"
        else -> true
    } }
    fun connect(){
        if(connecting)return
        connecting=true
        scope.launch {
            try { app.wallet.connect() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { app.message(e.message ?: "Wallet unavailable") }
            finally { connecting = false }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), state=scroll, contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if(target.isNotBlank()) {
            item {
                Row(verticalAlignment=Alignment.CenterVertically){
                    Box(Modifier.weight(1f)){ Heading("Signed decision") }
                    TextButton({app.focusedCallId=""}){Text("All calls")}
                }
                if(!signedIn)Action(if(connecting)"Connecting…" else "Connect signing wallet",!connecting){connect()}
                else if(focus!=null) ResultCard(focus){ app.go("asset",Asset.from(focus.getJSONObject("asset"))) }
                else if(!loading && error.isBlank()) Caption("Call unavailable for this wallet")
                if(signedIn){
                    if(loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color=Mint)
                    if(error.isNotBlank())Text(error,color=Coral)
                    TextButton({refresh++},enabled=!loading){Text("Refresh")}
                }
            }
            return@LazyColumn
        }
        if(!signedIn || history.isEmpty()&&!loading&&error.isBlank()) {
            item {
                AtlasCard {
                    Caption("HISTORICAL REPLAY · 1H")
                    Heading("Did SOL rise against USD?")
                    Action(if(replaying)"Checking prices…" else "Replay the last priced hour",!replaying){
                        replaying=true
                        replayError=""
                        replay=null
                        scope.launch {
                            try{
                                replay=request("/calls/replay",JSONObject().put("asset",Solana.json()).put("hours",1)
                                    .put("benchmark","USD").put("decision","follow")).getJSONObject("call")
                            }catch(e:CancellationException){throw e}
                            catch(e:Exception){replayError=e.message?:"Replay unavailable"}
                            finally{replaying=false}
                        }
                    }
                    if(replayError.isNotBlank())Text(replayError,color=Coral)
                }
            }
            replay?.let{ sample->item{ResultCard(sample)} }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { app.go("call") }, modifier = Modifier.weight(1f)) { Text("New call") }
                OutlinedButton(onClick = { app.go("community") }, modifier = Modifier.weight(1f)) { Text("Circles") }
            }
        }
        if(!signedIn) item {
            OutlinedButton({connect()},enabled=!connecting,modifier=Modifier.fillMaxWidth()){
                Text(if(connecting)"Connecting…" else "Connect for signed history")
            }
        }
        if (signedIn) {
            if(history.isNotEmpty())item{
                AtlasCard {
                    Caption("SIGNED RECORD · WALLET HISTORY")
                    if(periods.size>1)Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        FilterChip(period==null,{selection=""},{Text("All periods")})
                        periods.forEach{value->FilterChip(period==value,{selection=value},{Text(value)})}
                    } else Caption(periods.first())
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(if (scored.isEmpty()) "—" else String.format(Locale.US, "%.0f%%", hits * 100.0 / scored.size),
                                color = Mint, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                            Caption("Hit rate")
                        }
                        Column(Modifier.weight(1f)) {
                            Heading("$hits / ${scored.size}")
                            Caption("Hits / scored")
                        }
                        Column {
                            Heading(selected.count { it.text("status") == "pending" }.toString())
                            Caption("Active")
                        }
                    }
                    if(scored.isNotEmpty()){
                        val week=scored.filter{it.optLong("dueAt")>=System.currentTimeMillis()-604800000L}
                        DetailLine("Last 7 days","${week.count{it.optBoolean("correct")}} / ${week.size} correct")
                        val split=listOf("follow","pass").map{kind->
                            val rows=scored.filter{it.text("decision")==kind}
                            (if(kind=="follow")"Rise / beat" else "Fall / trail")+" ${rows.count{it.optBoolean("correct")}}/${rows.size}"
                        }
                        Caption(split.joinToString("  ·  "))
                    }
                }
            }
            if (sources.isNotEmpty()) item {
                var expanded by rememberSaveable { mutableStateOf(false) }
                AtlasCard {
                    Caption("Private sources  ·  Hits / scored")
                    (if(expanded)sources else sources.take(3)).forEach { entries ->
                        DetailLine(entries.first().getString("source"), "${entries.count { it.optBoolean("correct") }} / ${entries.size}")
                    }
                    if(sources.size>3) TextButton({expanded=!expanded}){ Text(if(expanded)"Fewer sources" else "All sources") }
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    Heading("History")
                    TextButton(onClick = { refresh++ }, enabled = !loading) { Text("Refresh") }
                }
                if (history.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (name in listOf("All", "Active", "Scored", "Waiting", "Ties", "Rise / beat", "Fall / trail")) {
                        FilterChip(selected = filter == name, onClick = {
                            filter = name
                            if(name=="All")selection=""
                        }, label = { Text(name) })
                    }
                }
            }
            if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth(), color = Mint) }
            if (error.isNotBlank()) item { Text(error, color = Coral) }
            if (shown.isEmpty() && !loading && error.isEmpty()) item { Caption(if(history.isEmpty())"No signed calls yet" else "No calls match") }
            items(shown, key = { it.getString("id") }) { record ->
                ResultCard(record) { app.go("asset", Asset.from(record.getJSONObject("asset"))) }
            }
        }
    }
}

private fun Asset.requiresUsd() = (type=="coin" && id=="solana") ||
    (type=="token" && network=="solana" && address==nativeSol)

@Composable
fun CallScreen(app: Atlas) {
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val initial = app.asset
    var selectedAsset by rememberSaveable(initial.dailyKey()) { mutableStateOf(initial.json().toString()) }
    val asset = remember(selectedAsset){Asset.from(JSONObject(selectedAsset))}
    DisposableEffect(asset){
        app.draftCallAsset=asset
        onDispose { if(app.draftCallAsset==asset)app.draftCallAsset=null }
    }
    var decision by rememberSaveable { mutableStateOf("follow") }
    var preferred by rememberSaveable { mutableStateOf("SOL") }
    val onlyUsd = asset.requiresUsd()
    val benchmark = if(onlyUsd)"USD" else preferred
    var hours by rememberSaveable { mutableIntStateOf(1) }
    var replay by remember(asset, decision, benchmark, hours) { mutableStateOf<JSONObject?>(null) }
    var busy by remember { mutableStateOf("") }
    var error by remember(asset, decision, benchmark, hours) { mutableStateOf("") }
    var source by rememberSaveable { mutableStateOf("") }
    var reason by rememberSaveable { mutableStateOf("") }

    var confirming by remember { mutableStateOf(false) }
    val session=app.wallet.session
    val connect=session.isBlank()
    val forecast=forecastLabel(decision,benchmark)
    val summary=asset.symbol.uppercase()+" · "+forecast+" · "+hours+"h"
    LaunchedEffect(replay,error){
        if(replay!=null || error.isNotBlank()) {
            withFrameNanos { }
            scroll.animateScrollTo(scroll.maxValue)
        }
    }
    fun submit(mode: String) {
        if (busy.isNotEmpty()) return
        busy = mode
        error = ""
        scope.launch {
            try {
                val body = JSONObject().put("asset",asset.json()).put("decision",decision)
                    .put("hours",hours).put("benchmark",benchmark)
                when (mode) {
                    "replay" -> {
                        replay=null
                        replay=request("/calls/replay", body).getJSONObject("call")
                    }
                    "connect" -> app.wallet.connect()
                    else -> {
                        val challenge = app.api("/calls/challenge", body)
                        val draft = challenge.getJSONObject("draft")
                        val signedAsset=Asset.from(draft.getJSONObject("asset"))
                        val market=if(asset.type=="token")asset.network+"/"+asset.address else asset.type+"/"+asset.id
                        val lines=challenge.getString("message").lines()
                        val direction="Decision "+decision.uppercase(Locale.ROOT)+" • "+draft.getJSONObject("asset").getString("symbol")
                        val duration="Duration $hours hour"+(if(hours==1)"" else "s")+" from acceptance. Compare percentage returns."
                        check(draft.getInt("hours")==hours && draft.getString("benchmark")==benchmark &&
                            draft.getString("decision")==decision && signedAsset.dailyKey()==asset.dailyKey() &&
                            signedAsset.symbol==asset.symbol.uppercase() && lines.contains(direction) &&
                            lines.contains("Market "+market) && lines.contains(duration) &&
                            lines.any{it.startsWith("Reference USD ") && it.contains(" vs $benchmark USD ")} &&
                            session.isNotEmpty() && session==app.wallet.session) {
                            "Call terms changed. Refresh and retry."
                        }
                        val signed = app.wallet.signCall(challenge)
                        check(session==app.wallet.session){"Wallet changed"}
                        val call=app.api("/calls", signed.put("source",source.trim()).put("reason",reason.trim())).getJSONObject("call")
                        val reminder=runCatching { scheduleCallReview(app.activity,call) }
                        app.message(if(reminder.isSuccess)"Call recorded" else "Recorded · Review reminder unavailable")
                        // The route's saved state is reused when opening the next draft.
                        selectedAsset=initial.json().toString()
                        decision="follow"
                        preferred="SOL"
                        hours=1
                        source=""
                        reason=""
                        app.tab("calls")
                        app.focusedCallId=call.getString("id")
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "Request unavailable" }
            finally { busy = "" }
        }
    }

    if(confirming && !connect)AlertDialog(
        onDismissRequest={confirming=false},
        title={Text("Sign paper decision?")},
        text={
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text(summary,fontWeight=FontWeight.SemiBold)
                Caption(if(asset.type=="token")asset.network+" · "+asset.address else asset.name+" · "+asset.id)
                Caption(if(benchmark=="SOL")"Compare percentage returns over ${hours}h." else "Compare USD price over ${hours}h.")
                Caption("Equal returns are a tie. No funds move.")
                Caption("Wallet · "+app.wallet.address.take(6)+"…"+app.wallet.address.takeLast(5))
            }
        },
        confirmButton={TextButton({confirming=false;submit("sign")}){Text("Continue to wallet")}},
        dismissButton={TextButton({confirming=false}){Text("Cancel")}}
    )
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AtlasCard {
            Caption("PAPER DECISION")
            if(busy.isEmpty())DailyAssetPicker(app,asset){selectedAsset=it.json().toString()}
            else Heading(asset.symbol.uppercase()+" · "+asset.name)
            if (asset.address.isNotBlank()) Caption(asset.network + " · " + asset.address)
            HorizontalDivider(color = Line)
            Row(verticalAlignment=Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.weight(1f)) { Caption("Duration") }
                durations.forEach { h -> FilterChip(hours == h, { hours = h }, { Text("${h}h") }, enabled=busy.isEmpty()) }
            }
            Row(verticalAlignment=Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.weight(1f)) { Caption("Benchmark") }
                (if (onlyUsd) listOf("USD") else listOf("SOL","USD")).forEach { value ->
                    FilterChip(benchmark == value, { preferred = value }, { Text(value) }, enabled=busy.isEmpty())
                }
            }
            Text(if(benchmark=="USD")"Will ${asset.symbol} rise or fall in ${hours}h?"
                else "Will ${asset.symbol} beat SOL over ${hours}h?",fontWeight=FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (option in listOf("follow", "pass")) {
                    FilterChip(
                        selected = decision == option, modifier = Modifier.weight(1f),
                        onClick = { decision = option }, enabled = busy.isEmpty(),
                        label = { Text(forecastLabel(option,benchmark)) }
                    )
                }
            }
            OutlinedTextField(source, { source = it.take(60) }, label = { Text("Private source") },
                singleLine = true, enabled = busy.isEmpty(), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(reason, { reason = it.take(500) }, label = { Text("Private reason") },
                maxLines = 4, enabled = busy.isEmpty(), modifier = Modifier.fillMaxWidth())
            Action(when {
                busy == "sign" -> "Signing…"
                busy == "connect" -> "Connecting…"
                connect -> "Connect wallet"
                else -> "Review · $forecast"
            }, busy.isEmpty()) { if(connect)submit("connect") else confirming=true }
        }
        OutlinedButton(onClick = { submit("replay") }, enabled = busy.isEmpty(), modifier = Modifier.fillMaxWidth()) {
            Text(if (busy == "replay") "Loading…" else "Historical replay · ${hours}h")
        }
        replay?.let { ResultCard(it) }
        if (error.isNotEmpty()) Text(error, color = Coral)
    }
}
