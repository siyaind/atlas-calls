package com.atlascalls.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
private fun decisionLabel(value: String) = if (value == "pass") "Pass" else "Follow"
private fun decisionBody(asset: Asset, decision: String): JSONObject =
    JSONObject().put("asset", asset.json()).put("decision", decision)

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
        status == "unavailable" -> "UNPRICED"
        status == "pending" -> "ACTIVE"
        call.isNull("correct") -> "TIE"
        call.optBoolean("correct") -> "HIT"
        else -> "MISS"
    }
    var proof by remember(call) { mutableStateOf(false) }
    AtlasCard(onClick = onOpen) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(asset.symbol.uppercase(), color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(display, color = when (display) {
                "MISS" -> Coral
                "HIT", "ACTIVE" -> Mint
                else -> Muted
            }, fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 1.sp)
        }
        Caption(decisionLabel(call.getString("decision")) + "  ·  1h vs " + base + "  ·  " + timeLabel(call.getLong("createdAt")))
        Spacer(Modifier.height(4.dp))
        if (status == "resolved" && delta.isFinite()) {
            val assetReturn = call.getDouble("returnPct")
            val benchmarkReturn = call.getDouble("solReturnPct")
            val limit = maxOf(abs(assetReturn), abs(benchmarkReturn), .001)
            ReturnBar(asset.symbol.uppercase(), assetReturn, limit)
            ReturnBar(base, benchmarkReturn, limit)
            HorizontalDivider(color = Line)
            DetailLine("Difference", String.format(Locale.US, "%+.2f pp", delta))
            DetailLine("Entry → close", usd(call.getDouble("entryUsd")) + " → " + usd(call.getDouble("exitUsd")))
        } else {
            DetailLine("Entry", usd(call.getDouble("entryUsd")))
            DetailLine("Review", timeLabel(call.getLong("dueAt")))
        }
        if (!replay) {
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
    var filter by remember { mutableStateOf("All") }
    var refresh by remember { mutableIntStateOf(0) }
    var error by remember(session) { mutableStateOf("") }
    var loading by remember(session) { mutableStateOf(signedIn) }
    var connecting by remember { mutableStateOf(false) }
    LaunchedEffect(session, refresh) {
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
    val scored = history.filter { !it.isNull("correct") }
    val hits = scored.count { it.optBoolean("correct") }
    val shown = history.filter { when (filter) {
        "Active" -> it.optString("status") == "pending"
        "Closed" -> it.optString("status") == "resolved"
        "Pass" -> it.optString("decision") == "pass"
        else -> true
    } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            AtlasCard {
                Caption("PAPER CALLS  /  1H")
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (scored.isEmpty()) "—" else String.format(Locale.US, "%.0f%%", hits * 100.0 / scored.size),
                            color = Mint, fontSize = 34.sp, fontWeight = FontWeight.Bold)
                        Caption("Hit rate")
                    }
                    Column(Modifier.weight(1f)) {
                        Heading("$hits / ${scored.size}")
                        Caption("Hits / scored")
                    }
                    Column {
                        Heading(history.count { it.optString("status") == "pending" }.toString())
                        Caption("Active")
                    }
                }
                if (!signedIn) Action(if (connecting) "Connecting…" else "Connect wallet", !connecting) {
                    scope.launch {
                        connecting = true
                        try { app.wallet.connect() }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { app.message(e.message ?: "Wallet unavailable") }
                        finally { connecting = false }
                    }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { app.go("call") }, modifier = Modifier.weight(1f)) { Text("New call") }
                OutlinedButton(onClick = { app.go("community") }, modifier = Modifier.weight(1f)) { Text("Circles") }
            }
        }
        if (signedIn) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    Heading("History")
                    TextButton(onClick = { refresh++ }, enabled = !loading) { Text("Refresh") }
                }
                if (history.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (name in listOf("All", "Active", "Closed", "Pass")) {
                        FilterChip(selected = filter == name, onClick = { filter = name }, label = { Text(name) })
                    }
                }
            }
            if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth(), color = Mint) }
            if (error.isNotBlank()) item { Text(error, color = Coral) }
            if (shown.isEmpty() && !loading && error.isEmpty()) item { Caption("No calls yet") }
            items(shown, key = { it.getString("id") }) { record ->
                ResultCard(record) { app.go("asset", Asset.from(record.getJSONObject("asset"))) }
            }
        }
    }
}

@Composable
fun CallScreen(app: Atlas) {
    val scope = rememberCoroutineScope()
    val asset = app.asset
    var decision by remember(asset) { mutableStateOf("follow") }
    var replay by remember(asset, decision) { mutableStateOf<JSONObject?>(null) }
    var busy by remember { mutableStateOf("") }
    var error by remember(asset, decision) { mutableStateOf("") }
    val benchmark = if ((asset.type == "coin" && asset.id == "solana") || (asset.type == "token" && asset.network == "solana" &&
        asset.address == "So11111111111111111111111111111111111111112")) "USD" else "SOL"
    fun submit(mode: String) {
        if (busy.isNotEmpty()) return
        scope.launch {
            busy = mode
            error = ""
            try {
                val body = decisionBody(asset, decision)
                when (mode) {
                    "replay" -> replay = app.api("/calls/replay", body).getJSONObject("call")
                    "connect" -> app.wallet.connect()
                    else -> {
                        val challenge = app.api("/calls/challenge", body)
                        val signed = app.wallet.signCall(challenge)
                        app.api("/calls", signed)
                        app.message("Call recorded")
                        app.go("calls")
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "Request unavailable" }
            finally { busy = "" }
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AtlasCard {
            Caption("PAPER CALL  /  1H")
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Heading(asset.symbol.uppercase())
                    Caption(asset.name)
                }
                TextButton(onClick = { app.search() }, enabled = busy.isEmpty()) { Text("Change asset") }
            }
            if (asset.address.isNotBlank()) Caption(asset.network + " · " + asset.address)
            HorizontalDivider(color = Line)
            DetailLine("Benchmark", benchmark)
            DetailLine("Duration", "1 hour")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (option in listOf("follow", "pass")) {
                    FilterChip(
                        selected = decision == option, modifier = Modifier.weight(1f),
                        onClick = { decision = option }, enabled = busy.isEmpty(),
                        label = { Text(decisionLabel(option)) }
                    )
                }
            }
            val connect = app.wallet.session.isEmpty()
            Action(when {
                busy == "sign" -> "Signing…"
                busy == "connect" -> "Connecting…"
                connect -> "Connect wallet"
                else -> "Sign " + decisionLabel(decision)
            }, busy.isEmpty()) { submit(if (connect) "connect" else "sign") }
        }
        if (error.isNotEmpty()) Text(error, color = Coral)
        OutlinedButton(onClick = { submit("replay") }, enabled = busy.isEmpty(), modifier = Modifier.fillMaxWidth()) {
            Text(if (busy == "replay") "Loading…" else "Historical replay · 1h")
        }
        replay?.let { ResultCard(it) }
    }
}
