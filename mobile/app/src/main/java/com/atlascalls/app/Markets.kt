package com.atlascalls.app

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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

internal fun JSONObject.dailyMoney(field: String): String =
    optDouble(field).takeIf { it.isFinite() }?.let { usd(it) } ?: "—"

internal fun Asset.dailyKey() = if (type == "token") "$network:$address" else "$type:$id"

private suspend fun watched(app: Atlas) = app.api("/watchlist?only=assets")
    .getJSONArray("assets").objects().map { Asset.from(it).dailyKey() }.toSet()

private suspend fun setWatch(app: Atlas, asset: Asset, selected: Boolean) {
    app.api("/watchlist", JSONObject().put("asset", asset.json()).put("watched", selected))
}

@Composable
fun WatchButton(app: Atlas, asset: Asset) {
    val scope = rememberCoroutineScope()
    val key = asset.dailyKey()
    var selected by remember(key) { mutableStateOf<Boolean?>(null) }
    var busy by remember(key) { mutableStateOf(false) }
    var retry by remember(key) { mutableIntStateOf(0) }
    var failed by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key, retry) {
        failed = false
        try { selected = asset.dailyKey() in watched(app) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    OutlinedButton(enabled = !busy && (selected != null || failed), onClick = {
        if (failed) retry++ else scope.launch {
            busy = true
            try {
                val value = selected != true
                setWatch(app, asset, value)
                selected = value
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { app.message(e.message ?: "Watchlist unavailable") }
            finally { busy = false }
        }
    }) { Text(if (failed) "Retry watchlist" else if (selected == true) "★ Watching" else "☆ Watch") }
}

@Composable
fun MarketsScreen(app: Atlas) {
    var view by rememberSaveable { mutableStateOf("top") }
    var page by rememberSaveable { mutableIntStateOf(1) }
    LaunchedEffect(app.openWatchlist){if(app.openWatchlist){view="saved";page=1;app.openWatchlist=false}}
    var data by remember { mutableStateOf<JSONObject?>(null) }
    var ids by remember { mutableStateOf(emptySet<String>()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(view, page, retry) {
        error = false
        data = null
        try {
            if (view == "saved") {
                val saved = app.api("/watchlist")
                ids = saved.getJSONArray("assets").objects().map { Asset.from(it).dailyKey() }.toSet()
                data = saved
            } else {
                data = app.api(if(view=="personal") "/personal" else "/markets?view=$view&page=$page")
                ids = watched(app)
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = true }
    }
    val rows = data?.optJSONArray("items")?.objects().orEmpty()
    val state = androidx.compose.foundation.lazy.rememberLazyListState()
    var anchor by rememberSaveable{mutableStateOf("")}
    LaunchedEffect(view,page) { if(anchor!="$view-$page"){state.scrollToItem(0);anchor="$view-$page"} }
    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { app.search() }, modifier = Modifier.weight(1f)) { Text("Search assets") }
                OutlinedButton(onClick = { app.go("rwa") }) { Text("RWA") }
                OutlinedButton(onClick = { app.scan() }) { Text("Scan") }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text("Megafilter",Modifier.weight(1f),fontWeight=FontWeight.SemiBold)
                TextButton({app.megafilter("coins")}){Text("Coins  ›")}
                TextButton({app.megafilter("pools")}){Text("Pools  ›")}
            }
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("top" to "Top", "personal" to "For you", "saved" to "Watchlist", "trending" to "Trending",
                    "volume" to "Volume", "solana" to "Solana").forEach { (key, name) ->
                    FilterChip(selected = view == key, onClick = { view = key; page = 1 }, label = { Text(name) })
                }
            }
        }
        if (error) item { TextButton(onClick = { retry++ }) { Text("Retry sync") } }
        else if (data == null) item { LinearProgressIndicator(Modifier.fillMaxWidth(), color = Mint) }
        else if (rows.isEmpty()) item { Caption(if (view == "saved") "No watched assets" else "No markets found") }
        if (rows.isNotEmpty()) item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Caption("Asset")
                Caption("Price  ·  24h")
            }
        }
        items(rows) { row ->
            val a = Asset.from(row.getJSONObject("asset"))
            val marked = a.dailyKey() in ids
            val change = row.optDouble("change24h")
            Row(Modifier.fillMaxWidth().clickable { app.go("asset", a) }.padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                AssetIcon(a)
                Column(Modifier.weight(1f)) {
                    Text(a.symbol.uppercase(), color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.SemiBold)
                    Text(row.optString("reason",a.name), color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(row.dailyMoney("priceUsd"), color = Ink, fontWeight = FontWeight.SemiBold)
                    if (change.isFinite()) Text(pct(change), color = if (change < 0) Coral else Mint, fontSize = 13.sp)
                }
                IconButton(modifier = Modifier.semantics {
                    contentDescription = if (marked) "Remove ${a.symbol} from watchlist" else "Watch ${a.symbol}"
                }, enabled = !busy, onClick = {
                    scope.launch {
                        busy = true
                        try {
                            setWatch(app, a, !marked)
                            ids = if (marked) ids - a.dailyKey() else ids + a.dailyKey()
                            if (view == "saved" || view == "personal") retry++
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { app.message(e.message ?: "Watchlist unavailable") }
                        finally { busy = false }
                    }
                }) { Text(if (marked) "★" else "☆", color = if (marked) Mint else Muted, fontSize = 22.sp) }
            }
            HorizontalDivider(color = Line)
        }
        if (page > 1 || data?.optBoolean("more") == true) item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { page-- }, enabled = page > 1) { Text("Previous") }
                Caption("Page $page")
                TextButton(onClick = { page++ }, enabled = data?.optBoolean("more") == true && page < 1000) { Text("Next") }
            }
        }
    }
}

@Composable
internal fun DailyAssetPicker(app: Atlas, current: Asset, choose: (Asset) -> Unit) {
    var query by remember { mutableStateOf("") }
    var open by rememberSaveable { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(enabled=open){ open=false }
    var status by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(emptyList<Asset>()) }
    LaunchedEffect(query, open) {
        if (!open) return@LaunchedEffect
        results = emptyList()
        status = "Loading…"
        try {
            val url = if (query.isBlank()) "/watchlist?only=assets" else {
                delay(320)
                "/search?q=${enc(query.trim())}"
            }
            results = app.api(url).getJSONArray("assets").objects().map { Asset.from(it) }
            status = if (results.isEmpty() && query.isNotBlank()) "No matches" else ""
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { status = "Search unavailable" }
    }
    OutlinedButton(onClick = { open = !open }, modifier = Modifier.fillMaxWidth()) {
        AssetIcon(current, 24)
        Spacer(Modifier.width(8.dp))
        Text("${current.symbol.uppercase()}  ·  ${current.name}  ▾", maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (open) {
        OutlinedTextField(value = query, onValueChange = { query = it.take(120) }, label = { Text("Name, ticker or mint") },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        if (status.isNotEmpty()) Caption(status)
        if (results.isNotEmpty()) LazyColumn(Modifier.heightIn(max = 180.dp)) {
            items(results) { a ->
                Row(Modifier.fillMaxWidth().clickable { choose(a); open = false; query = "" }.padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssetIcon(a, 32)
                    Column(Modifier.weight(1f)) {
                        Text("${a.symbol.uppercase()}  ·  ${a.name}", color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Caption(if (a.type == "token") "${a.network} · ${a.address.take(6)}…${a.address.takeLast(6)}" else "${a.type} · ${a.id}")
                    }
                }
            }
        }
    }
}
