package com.atlascalls.app

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.KeyboardType
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Locale

private fun JSONObject.intelNum(name: String) = optDouble(name).takeIf { it.isFinite() }
private fun JSONObject.moneyValue(name: String) = intelNum(name)?.let { usd(it) } ?: "—"
private fun JSONObject.rate(name: String) = intelNum(name)?.let { String.format(Locale.US, "%+.5f%%", it) } ?: "—"
private fun JSONObject.people(name: String) = optJSONArray(name)?.objects().orEmpty()
private fun String.clippedKey() = if (length > 16) take(6) + "…" + takeLast(6) else this
private fun JSONObject.walletKey() = optString("network") + ":" + optString("address")

@Composable
private fun IntelPair(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = Muted, style = MaterialTheme.typography.bodySmall)
        Text(value, color = Ink, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun PerpSummary(data: JSONObject) {
    AtlasCard {
        Caption(data.getString("source") + " · Open interest")
        Text(data.moneyValue("interest"), style = MaterialTheme.typography.headlineMedium, color = Ink)
        val points = data.people("history").mapNotNull { it.intelNum("interest") }
        if (points.size > 1) {
            Caption("Recent observations")
            Box(Modifier.fillMaxWidth().height(70.dp)) { Chart(points) }
        }
        val funding = data.people("history").mapNotNull { it.intelNum("funding") }
        if (funding.size > 1) {
            Caption("Funding · recent observations")
            Box(Modifier.fillMaxWidth().height(54.dp)) { Chart(funding) }
        }
        data.intelNum("change1")?.let { IntelPair("OI · 1h", pct(it)) }
        data.intelNum("change24")?.let { IntelPair("OI · 24h", pct(it)) }
        IntelPair("Volume · 24h", data.moneyValue("volume"))
        if (data.intelNum("funding") != null) IntelPair("Funding", data.rate("funding"))
        val reported = data.optInt("reported")
        if (reported > 0) {
            val positive = data.optInt("positive")
            IntelPair("Positive funding", "$positive / $reported contracts")
            LinearProgressIndicator(progress = { positive.toFloat() / reported }, modifier = Modifier.fillMaxWidth(), color = Mint, trackColor = Line)
        }
    }
}

@Composable
private fun ContractRow(t: JSONObject) {
    AtlasCard {
        Text(t.optString("market"), color = Ink, fontWeight = FontWeight.SemiBold)
        Caption(t.optString("symbol"))
        IntelPair("Open interest", t.moneyValue("oi"))
        IntelPair("Funding · reported", t.rate("funding"))
        IntelPair("24h volume", t.moneyValue("volume"))
        t.intelNum("basis")?.let { IntelPair("Basis · reported", String.format(Locale.US, "%+.4f", it)) }
        t.intelNum("last")?.let { Caption(whenSeen(it.toLong()*1000)) }
    }
}

@Composable
private fun WalletRow(
    row: JSONObject, network: String, watching: Boolean, enabled: Boolean,
    onWatch: (String, String, Boolean) -> Unit
) {
    val address = row.optString("address")
    AtlasCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(row.optString("label").ifBlank { address.clippedKey() }, color = Ink)
                Caption(if (row.optString("label").isBlank()) network else address.clippedKey())
            }
            TextButton(onClick = { onWatch(network, address, !watching) }, enabled = enabled) {
                Text(if (watching) "Following" else "Follow")
            }
        }
        row.intelNum("share")?.let { IntelPair("Supply", String.format(Locale.US, "%.3f%%", it)) }
        if (row.intelNum("realized") != null) IntelPair("Realized PnL", row.moneyValue("realized"))
        if (row.intelNum("unrealized") != null) IntelPair("Unrealized PnL", row.moneyValue("unrealized"))
        if (row.intelNum("buys") != null && row.intelNum("sells") != null)
            IntelPair("Buys / sells", row.optString("buys") + " / " + row.optString("sells"))
    }
}

@Composable
private fun AddressDetail(app: Atlas, row: JSONObject, remove: () -> Unit) {
    var expanded by remember(row) { mutableStateOf(false) }
    var report by remember(row) { mutableStateOf<JSONObject?>(null) }
    var failed by remember(row) { mutableStateOf(false) }
    LaunchedEffect(expanded, row) {
        if (expanded && report == null) {
            failed = false
            try { report = app.api("/intelligence/wallet", row) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
        }
    }
    AtlasCard(onClick = { expanded = !expanded }) {
        IntelPair(row.getString("network"), row.getString("address").clippedKey())
        if (expanded) {
            Caption(row.getString("address"))
            when {
                failed -> Caption("Wallet activity unavailable")
                report == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                else -> report?.let { r ->
                    IntelPair("Realized PnL", r.moneyValue("realized"))
                    IntelPair("Unrealized PnL", r.moneyValue("unrealized"))
                    r.people("trades").forEach { trade ->
                        IntelPair(trade.optString("dex") + " · " + trade.optString("side"), trade.moneyValue("value"))
                        Caption(trade.optString("time"))
                    }
                }
            }
            TextButton(onClick = remove) { Text("Unfollow", color = Coral) }
        }
    }
}

@Composable
fun IntelligenceScreen(app: Atlas) {
    val asset = app.asset
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf("pulse") }
    var data by remember(asset, tab) { mutableStateOf<JSONObject?>(null) }
    val turns = remember(asset){ mutableStateListOf<JSONObject>() }
    var question by remember(asset) { mutableStateOf("") }
    var typed by remember { mutableStateOf("") }
    var request by remember(asset, tab) { mutableIntStateOf(0) }
    var loading by remember(asset, tab) { mutableStateOf(false) }
    var error by remember(asset, tab) { mutableStateOf<String?>(null) }
    var wallets by remember { mutableStateOf(listOf<JSONObject>()) }
    var saving by remember { mutableStateOf(false) }
    var holders by remember { mutableStateOf(true) }

    fun follow(network: String, address: String, active: Boolean) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                val result = app.api("/intelligence/watch", JSONObject().put("network", network)
                    .put("address", address).put("active", active))
                wallets = result.people("wallets")
                typed = ""
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { app.message(e.message ?: "Update failed") }
            finally { saving = false }
        }
    }

    LaunchedEffect(asset, tab, request) {
        if (tab == "research" && request == 0) return@LaunchedEffect
        loading = true
        error = null
        try {
            val payload=JSONObject().put("asset", asset.json())
            val asked=question.trim()
            if(tab=="research") payload.put("question",asked).put("history",org.json.JSONArray(turns.takeLast(4)))
            val result = app.api("/intelligence/$tab",payload)
            if(tab=="research") {
                turns.add(JSONObject().put("question",asked).put("answer",result.optString("answer")).put("mode",result.optString("mode")))
                if(turns.size>12) turns.removeAt(0)
                question=""
            }
            data = result
            if (result.has("wallets")) wallets = result.people("wallets")
            if (tab == "heat" && result.has("symbol")) {
                loading = false
                while (isActive) {
                    delay(9000)
                    data = app.api("/intelligence/heat", JSONObject().put("asset", asset.json()))
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "Data unavailable" }
        finally { loading = false }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Heading(asset.symbol)
                    Caption(asset.name)
                }
                TextButton(onClick = { app.search() }) { Text("Search") }
                if (tab != "research") TextButton(onClick = { request++ }, enabled = !loading) { Text("Refresh") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("pulse" to "Pulse", "research" to "Research", "whales" to "Whales", "perps" to "Perps", "heat" to "Liquidations",
                    "money" to "Smart money", "wallets" to "Following")
                    .forEach { (value, label) ->
                        FilterChip(selected = value == tab, onClick = { tab = value }, label = { Text(label) })
                    }
            }
        }
        if (tab == "research") item {
            OutlinedTextField(value = question, onValueChange = { question = it.take(400) },
                label = { Text(if(turns.isEmpty())"Research question" else "Follow-up question") }, enabled=!loading, modifier = Modifier.fillMaxWidth(), maxLines = 4)
            Spacer(Modifier.height(10.dp))
            Action(if (question.isBlank()) "Generate brief" else "Ask Atlas", !loading) { request++ }
        }
        if (tab=="research") {
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    if(turns.isNotEmpty())TextButton(enabled=!loading,onClick={turns.clear();data=null}){Text("Clear")}
                    listOf("Risk","Funding","Holders","Sentiment").forEach { topic ->
                        AssistChip(onClick={question=topic;request++},label={Text(topic)},enabled=!loading)
                    }
                }
            }
            items(turns.reversed()){ turn ->
                AtlasCard {
                    Caption(turn.optString("mode"))
                    if(turn.optString("question").isNotBlank())Text(turn.optString("question"),color=Mint)
                    Text(turn.optString("answer"),color=Ink)
                }
            }
        }
        if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        error?.let { message -> item { Text(message, color = Coral) } }
        val d = data ?: return@LazyColumn
        when (tab) {
            "pulse" -> item { MarketPulse(d) }
            "whales" -> {
                item { WhaleOptions(app, asset, d) { request++ } }
                val swaps = d.people("trades")
                if (swaps.isEmpty() && d.optBoolean("available")) item { Caption("No qualifying swaps") }
                items(swaps.take(60)) { trade ->
                    AtlasCard {
                        IntelPair(trade.optString("side") + " · " + whenSeen(trade.optLong("at")), trade.moneyValue("volume"))
                        val wallet = trade.optString("wallet")
                        if (wallet.isNotBlank()) {
                            val network = d.optString("network")
                            val watched = wallets.any { it.walletKey() == network + ":" + wallet }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(wallet.clippedKey(), color = Ink, modifier = Modifier.weight(1f))
                                TextButton(enabled = !saving, onClick = { follow(network, wallet, !watched) }) {
                                    Text(if (watched) "Following" else "Follow")
                                }
                            }
                        }
                        val uri = LocalUriHandler.current
                        val hash = trade.optString("hash")
                        if (d.optString("network") == "solana") {
                            Text("View on Solscan ↗", color = Mint, modifier = Modifier.clickable {
                                runCatching { uri.openUri("https://solscan.io/tx/" + enc(hash)) }
                            })
                        } else Caption(hash.clippedKey())
                    }
                }
            }
            "heat" -> item { LiquidationMap(d) }
            "perps" -> {
                if (d.intelNum("interest") != null || d.optInt("count") > 0) item { PerpSummary(d) }
                val rows = d.people("contracts")
                if (rows.isEmpty()) item { Caption(d.optString("status").ifBlank { "No perpetuals listed" }) }
                else {
                    item { Heading(if (d.optBoolean("truncated")) "Top 250 perpetuals" else "Perpetuals · " + rows.size) }
                    items(rows) { ContractRow(it) }
                }
            }
            "money" -> {
                val network = d.optString("network")
                item {
                    if (network.isNotBlank()) AtlasCard {
                        Caption(network + " · " + d.optString("address").clippedKey())
                        d.intelNum("holderCount")?.let { IntelPair("Holders", NumberFormat.getIntegerInstance().format(it)) }
                        d.intelNum("top10")?.let { IntelPair("Top 10 share", "$it%") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(holders, { holders = true }, { Text("Holders") })
                        FilterChip(!holders, { holders = false }, { Text("Top traders") })
                    }
                }
                val ranked = d.people(if (holders) "holders" else "traders")
                if (ranked.isEmpty()) item { Caption(d.optString("status").ifBlank { "Rankings unavailable" }) }
                items(ranked) { row ->
                    WalletRow(row, network, wallets.any { it.walletKey() == network + ":" + row.optString("address") },
                        !saving, ::follow)
                }
            }
            "research" -> item {
                d.optJSONObject("signal")?.let { MarketPulse(it) }
            }
            "wallets" -> {
                item {
                    OutlinedTextField(typed, { typed = it.trim().take(44) }, label = { Text("Solana address") },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Action("Follow wallet", !saving && typed.matches(Regex("[1-9A-HJ-NP-Za-km-z]{32,44}"))) {
                        follow("solana", typed, true)
                    }
                }
                items(wallets, key = { it.walletKey() }) { row ->
                    AddressDetail(app, row) { follow(row.getString("network"), row.getString("address"), false) }
                }
            }
        }
    }
}

private fun whenSeen(at: Long) = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
    .format(Date(at))

@Composable
private fun MarketPulse(d: JSONObject) {
    val own = d.optJSONObject("personal")
    val risk = d.optJSONObject("risk")
    val uri = LocalUriHandler.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (own != null && (own.optBoolean("watched") || own.intelNum("units") != null || own.optInt("calls") > 0)) {
            AtlasCard {
                Heading("Your activity")
                if (own.optBoolean("watched")) Caption("On your watchlist")
                if (d.intelNum("exposureUsd") != null) IntelPair("Manual position", d.moneyValue("exposureUsd"))
                if (own.optInt("calls") > 0) {
                    IntelPair("Calls", own.optInt("calls").toString())
                    if (own.optInt("scored") > 0)
                        IntelPair("Correct · resolved", own.optInt("correct").toString() + " / " + own.optInt("scored"))
                }
            }
        }
        AtlasCard {
            Heading("Sentiment")
            if (d.intelNum("fear") != null) {
                IntelPair("Market fear & greed", d.optInt("fear").toString() + " / 100")
                LinearProgressIndicator(progress = { d.optInt("fear").coerceIn(0, 100) / 100f },
                    color = Mint, trackColor = Line, modifier = Modifier.fillMaxWidth())
                Caption(d.optString("mood").replace('_',' ').replaceFirstChar { it.uppercase() })
            }
            d.intelNum("votes")?.let { IntelPair("Positive coin votes", String.format(Locale.US, "%.1f%%", it)) }
            if (d.optInt("reported") > 0) IntelPair("Positive funding", d.optInt("positive").toString() + " / " + d.optInt("reported"))
            if (d.intelNum("fear") == null && d.intelNum("votes") == null && d.optInt("reported") == 0)
                Caption("Sentiment unavailable")
        }
        if (risk != null) AtlasCard {
            val score = risk.intelNum("value")
            Heading("Market stress")
            if (score != null) {
                Text(score.toInt().toString() + " / 100", style = MaterialTheme.typography.headlineMedium,
                    color = if (score >= 60) Coral else Ink)
                Caption("Estimated · equal-weight risk factors")
            } else Caption("Insufficient data for a score")
            risk.people("factors").forEach { factor ->
                IntelPair(factor.optString("label"), pct(factor.optDouble("value")))
                LinearProgressIndicator(progress = { factor.optInt("stress") / 100f }, color = Coral,
                    trackColor = Line, modifier = Modifier.fillMaxWidth())
            }
        }
        d.people("headlines").forEach { article ->
            AtlasCard(onClick = {
                val url = article.optString("url")
                if (url.startsWith("https://")) runCatching { uri.openUri(url) }
            }) {
                Caption(article.optString("source") + "  ·  " + article.optString("date").take(10))
                Text(article.optString("title"), color = Ink)
            }
        }
        if (d.optLong("asOf") > 0L) Caption("Checked " + whenSeen(d.optLong("asOf")))
    }
}

@Composable
private fun WhaleOptions(app: Atlas, asset: Asset, d: JSONObject, reload: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (!allowed) app.message("Notifications disabled")
    }
    val active = d.optJSONObject("rule")
    var amount by remember(asset, d) { mutableStateOf(active?.optString("minimumUsd") ?: "10000") }
    var busy by remember { mutableStateOf(false) }
    fun save(target: JSONObject, enabled: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                app.api("/intelligence/whale-rule", JSONObject().put("asset", target)
                    .put("minimumUsd", amount.toDoubleOrNull()?.takeIf { it.isFinite() }).put("enabled", enabled))
                if (enabled) {
                    scheduleAtlasChecks(context)
                    if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                reload()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { app.message(e.message ?: "Whale rule unavailable") }
            finally { busy = false }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (d.has("address")) AtlasCard {
            Caption(d.optString("network") + " · " + d.optString("address").clippedKey())
            OutlinedTextField(value = amount, onValueChange = { amount = it.take(16) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), label = { Text("Swap above · USD") },
                modifier = Modifier.fillMaxWidth())
            Action(if (active == null) "Create whale alert" else "Update whale alert",
                !busy && (amount.toDoubleOrNull() ?: 0.0) in 0.01..1e12 && (d.optBoolean("available") || active != null)) {
                save(asset.json(), true)
            }
        }
        if (d.people("rules").isNotEmpty()) AtlasCard {
            Caption("Active whale alerts")
            d.people("rules").forEach { r ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.optString("symbol") + " > " + r.moneyValue("minimumUsd"), color = Ink)
                        Caption(r.optString("network") + " · " + r.optString("address").clippedKey())
                    }
                    TextButton(enabled = !busy, onClick = {
                        save(JSONObject().put("type","token").put("address", r.getString("address"))
                            .put("network",r.getString("network")), false)
                    }) { Text("Remove", color = Coral) }
                }
            }
        }
        if (d.optBoolean("available"))
            Caption(d.optString("scope") + " · swaps above " + usd(active?.optDouble("minimumUsd") ?: 10000.0))
        else Caption("Whale activity unavailable")
    }
}

@Composable
private fun LiquidationMap(d: JSONObject) {
    val rows = d.people("rows")
    val max = rows.maxOfOrNull { row ->
        val a = row.getJSONArray("bins")
        (0 until a.length()).maxOfOrNull { a.optDouble(it) } ?: 0.0
    } ?: 0.0
    var selected by remember(d.optLong("start")) { mutableIntStateOf(11) }
    AtlasCard {
        Heading("Liquidation heatmap")
        Caption("Bybit · " + d.optString("symbol") + " · " + d.optString("state"))
        if (rows.isNotEmpty()) {
            val start = d.getLong("start")
            val since = d.optLong("observingSince", System.currentTimeMillis())
            Caption("5 min intervals · " + d.optInt("count") + " events")
            if (d.intelNum("observingSince") != null) Caption("Observing since " + whenSeen(since))
            val levels = d.people("levels")
            if (levels.isNotEmpty()) {
                val peak = levels.maxOf { level ->
                    val bins = level.getJSONArray("bins")
                    (0 until bins.length()).maxOf { bins.getDouble(it) }
                }
                Caption("Bankruptcy price · USDT")
                levels.forEach { level ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(String.format(Locale.US, "%.6g", level.getDouble("high")), color = Ink,
                            modifier = Modifier.width(77.dp), style = MaterialTheme.typography.labelSmall)
                        val bins = level.getJSONArray("bins")
                        for (j in 0 until bins.length()) {
                            val cell = bins.getDouble(j)
                            val shade = when {
                                start + (j + 1) * 300000L <= since -> Night
                                cell <= 0 -> Line
                                else -> Mint.copy(alpha = (0.2 + 0.8 * cell / peak).toFloat().coerceIn(0f, 1f))
                            }
                            Box(Modifier.weight(1f).height(if (selected == j) 27.dp else 22.dp)
                                .background(shade, RoundedCornerShape(3.dp)).clickable { selected = j })
                        }
                    }
                }
            }
            for ((i, row) in rows.withIndex()) {
                val bins = row.getJSONArray("bins")
                val col = if (i == 0) Coral else Mint
                val total = (0 until bins.length()).sumOf { bins.optDouble(it) }
                IntelPair(row.optString("name"), String.format(Locale.US,"%,.2f USDT",total))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (j in 0 until bins.length()) {
                        val size = bins.optDouble(j)
                        Box(Modifier.weight(1f).height(if (selected == j) 36.dp else 30.dp)
                            .background(if (start + (j + 1) * 300000L <= since) Night else if (size == 0.0 || max == 0.0) Line else col.copy(alpha = (0.22 + 0.78 * size / max).toFloat()),
                                RoundedCornerShape(4.dp)).clickable { selected = j })
                    }
                }
            }
            if (start + (selected + 1) * 300000L <= since) {
                Caption("Outside observation window")
            } else if (d.optInt("count") > 0) {
                Caption(whenSeen(start + selected * 300000L))
                rows.forEach { row ->
                    IntelPair(row.optString("name"),String.format(Locale.US,"%,.2f USDT",row.getJSONArray("bins").optDouble(selected)))
                }
            } else Caption("No liquidations observed")
            Caption("Estimated notional · bankruptcy price × size")
        }
    }
}
