package com.atlascalls.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

private val marketClock = DateTimeFormatter.ofPattern("MMM d, HH:mm z").withZone(ZoneId.systemDefault())
private fun quoteTime(row: JSONObject): String =
    runCatching { marketClock.format(Instant.parse(row.getString("updated"))) }.getOrDefault("—")

@Composable
fun RwaScreen(app: Atlas) {
    var id by rememberSaveable(app.asset) {
        mutableStateOf(app.asset.takeIf { it.type == "rwa" }?.id.orEmpty())
    }
    var filter by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var page by rememberSaveable { mutableIntStateOf(1) }
    var refresh by remember { mutableIntStateOf(0) }
    var body by remember { mutableStateOf<JSONObject?>(null) }
    var error by remember { mutableStateOf(false) }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    BackHandler(id.isNotEmpty()) { id = "" }
    LaunchedEffect(filter, query, page, refresh, id) {
        body = null
        error = false
        if (id.isEmpty()) {
            listState.scrollToItem(0)
            if (query.isNotBlank()) delay(350)
            try {
                body = app.api("/rwa?type=$filter&search=${enc(query.trim())}&page=$page")
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = true }
        }
    }
    if (id.isNotEmpty()) {
        Comparison(app, id) { id = "" }
        return
    }
    val rows = body?.optJSONArray("items")?.objects().orEmpty()
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            OutlinedTextField(query, { query = it.take(120); page = 1 }, singleLine = true,
                label = { Text("Search real-world assets") }, modifier = Modifier.fillMaxWidth())
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("" to "All", "stock" to "Stocks", "etf" to "ETFs", "commodity" to "Commodities")
                    .forEach { (key, name) ->
                        FilterChip(filter == key, { filter = key; page = 1 }, { Text(name) })
                    }
            }
        }
        if (error) item { TextButton(onClick = { refresh++ }) { Text("Retry markets") } }
        else if (body == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        else if (rows.isEmpty()) item { Caption("No matching assets") }
        else item { Caption("CoinGecko  ·  Tokenized market  ·  USD  ·  24h") }
        items(rows) { row ->
            val a = Asset.from(row.getJSONObject("asset"))
            Row(Modifier.fillMaxWidth().clickable { id = a.id }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AssetIcon(a)
                Column(Modifier.weight(1f)) {
                    Text(a.symbol, color = Ink, fontWeight = FontWeight.SemiBold)
                    Text(a.name, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(row.dailyMoney("priceUsd"), color = Ink)
                    val change = row.optDouble("change24h")
                    if (change.isFinite()) Text(pct(change), color = if (change >= 0) Mint else Coral, fontSize = 13.sp)
                }
            }
            HorizontalDivider(color = Line)
        }
        if (page > 1 || body?.optBoolean("more") == true) item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { page-- }, enabled = page > 1) { Text("Previous") }
                TextButton(onClick = { page++ }, enabled = body?.optBoolean("more") == true) { Text("Next") }
            }
        }
    }
}

@Composable
private fun Comparison(app: Atlas, id: String, directory: () -> Unit) {
    var result by remember(id) { mutableStateOf<JSONObject?>(null) }
    var holdings by remember(id) { mutableStateOf<JSONObject?>(null) }
    var error by remember(id) { mutableStateOf(false) }
    var holdingsError by remember(id) { mutableStateOf(false) }
    var sort by rememberSaveable(id) { mutableStateOf("Volume") }
    var solanaOnly by rememberSaveable(id) { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(id, refresh) {
        error = false
        result = null
        try { result = app.api("/rwa/compare?id=${enc(id)}") }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = true }
    }
    LaunchedEffect(id, refresh, app.wallet.address,app.wallet.session,app.hideBalances) {
        holdings = null
        holdingsError = false
        if(app.hideBalances)return@LaunchedEffect
        try { holdings = app.api("/rwa/exposure?id=${enc(id)}") }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { holdingsError = true }
    }
    val data = result
    val exposure = holdings
    val links = androidx.compose.ui.platform.LocalUriHandler.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = directory) { Text("‹  All assets") }
                TextButton(onClick = { refresh++ }) { Text("Refresh") }
            }
        }
        if (error) item { Caption("Market unavailable") }
        else if (data == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        else {
            val asset = Asset.from(data.getJSONObject("asset"))
            val ref = data.optJSONObject("ref")
            val calendar = data.optJSONObject("calendar")
            val event = calendar?.optJSONObject("event")

            val products = data.getJSONArray("products").objects()
            val eligible = products.filter { !solanaOnly || it.getJSONObject("asset").optString("address").isNotBlank() }
            val comparable = eligible.count { freshGap(it,ref) }
            val canSortGap = comparable > 0 && ref?.optBoolean("stale") == false
            val order = if (sort == "Closest gap" && !canSortGap) "Volume" else sort
            val ranked = when (order) {
                "Closest gap" -> eligible.sortedBy { if(freshGap(it,ref))abs(it.optDouble("gap")) else Double.POSITIVE_INFINITY }
                "Issuer" -> eligible.sortedBy { it.getString("issuer").lowercase() }
                else -> eligible.sortedByDescending { it.optDouble("volume", -1.0) }
            }
            val rules = data.optJSONArray("rules")?.objects().orEmpty()
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssetIcon(asset, 36)
                    Heading("${asset.name}  ·  ${asset.symbol}")
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WatchButton(app, asset)
                    TextButton(onClick = { app.go("asset", asset) }) { Text("Research") }
                }
            }
            item {
                AtlasCard {
                    Caption("CoinGecko · Tokenized aggregate · ${quoteTime(data)}")
                    Heading(data.dailyMoney("priceUsd"))
                    HorizontalDivider(color = Line)
                    if (ref == null) Caption("Independent quote unavailable")
                    else {
                        Caption(listOf(ref.getString("market"), ref.optString("session")).filter { it.isNotBlank() }.joinToString("  ·  "))
                        Heading("${ref.dailyMoney("priceUsd")} / ${ref.getString("unit")}")
                        val time = marketClock.format(Instant.ofEpochMilli(ref.getLong("at")))
                        Caption("${ref.getString("source")}  ·  $time")
                        if (ref.optBoolean("stale")) Text("Stale reference", color = Coral, fontSize = 13.sp)
                    }
                    RwaSpread(app, id, data, ref, rules, "") { refresh++ }
                    if (data.optString("kind") == "stock") {
                        HorizontalDivider(color = Line)
                        val source=calendar?.text("source").orEmpty()
                        if(event!=null){
                            val label=if(event.optBoolean("estimated",true))"Estimated earnings date" else "Scheduled earnings"
                            Caption(listOf(label,source).filter{it.isNotBlank()}.joinToString(" · "))
                            Text(earningsDateLabel(asset,event),color=Ink)
                            event.num("epsEstimate")?.let { eps ->
                                Caption("Estimated EPS · $eps · "+calendar?.text("epsSource").orEmpty().ifBlank{source})
                            }
                        }else Caption("Stock earnings")
                        Caption(calendar?.text("coverage").orEmpty().ifBlank{"Earnings unavailable"})
                        calendar?.text("url")?.takeIf{it.startsWith("https://")}?.let{url->
                            TextButton({runCatching{links.openUri(url)}.onFailure{app.message("Source unavailable")}}){
                                Text(if(event!=null)"View source ↗" else "Investor relations ↗")
                            }
                        }
                    }
                }
            }
            item {
                AtlasCard {
                    Caption("Your exposure")
                    if (app.hideBalances) Caption("Balances hidden")
                    else if (holdingsError) Caption("Portfolio unavailable")
                    else if (exposure == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else {
                        Heading(exposure.dailyMoney("usd"))
                        if (exposure.optBoolean("partial")) Caption("Partial valuation")
                        else if (!exposure.isNull("weight")) Caption("${"%.2f".format(exposure.getDouble("weight"))}% of portfolio")
                        exposure.getJSONArray("breakdown").objects().forEach {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(it.getString("issuer"), Modifier.weight(1f), color = Muted)
                                Text(if (it.optInt("priced") == 0) "—" else it.dailyMoney("usd"), color = Ink)
                            }
                        }
                    }
                }
            }
            item {
                Heading("Issuer tokens  ·  ${eligible.size}")
                if (products.isNotEmpty()) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Volume", "Closest gap", "Issuer").forEach { label ->
                            FilterChip(order == label, { sort = label }, { Text(label) },
                                enabled = label != "Closest gap" || canSortGap)
                        }
                        FilterChip(solanaOnly, { solanaOnly = !solanaOnly }, { Text("Solana") })
                    }
                    Caption(if (eligible.isEmpty()) "No Solana tokens" else "$comparable of ${eligible.size} with reference gaps")
                }
            }
            items(ranked, key = { it.getJSONObject("asset").getString("id") }) { row ->
                val token = Asset.from(row.getJSONObject("asset"))
                AtlasCard(onClick = { app.go("asset", token) }) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        AssetIcon(token, 28)
                        Text(token.symbol, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, color = Mint)
                        Text(row.dailyMoney("priceUsd"), color = Ink, fontWeight = FontWeight.SemiBold)
                    }
                    Text(row.getString("issuer"), color = Ink)
                    RwaSpread(app, id, row, ref, rules, token.id) { refresh++ }
                    val networks = row.getJSONArray("networks")
                    val volume = money(row.optDouble("volume"))
                    val oi = row.optDouble("perpsOi")
                    Caption("24h volume  $volume" + if (oi.isFinite()) "   ·   OI  ${money(oi)}" else "")
                    if (networks.length() > 0) {
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            Caption((0 until networks.length()).joinToString("  ·  ") { networks.getString(it) })
                        }
                    }
                    if (token.address.isNotEmpty()) Caption("Solana  ·  ${token.address.take(6)}…${token.address.takeLast(6)}")
                    if (!row.isNull("updated")) Caption("CoinGecko · ${quoteTime(row)}")
                }
            }
            item { RwaHistory(app, id, data.optString("kind")) }
        }
    }
}
