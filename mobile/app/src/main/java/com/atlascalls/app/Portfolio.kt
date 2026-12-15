package com.atlascalls.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.math.BigDecimal
import java.math.MathContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import android.content.Context
import java.security.MessageDigest
import java.text.NumberFormat
import java.util.Locale

internal fun decimalLabel(number: Double, compact: Boolean = false): String {
    if (!number.isFinite()) return "—"
    val decimal = BigDecimal.valueOf(number)
    return (if (compact) decimal.round(MathContext(7)) else decimal).stripTrailingZeros().toPlainString()
}

private val observedClock = DateTimeFormatter.ofPattern("MMM d, HH:mm z").withZone(ZoneId.systemDefault())

private fun signedValue(n: Double) = when {
    n > 0 -> "+" + money(n)
    n < 0 -> "−" + money(abs(n))
    else -> money(n)
}

@Composable
internal fun PortfolioChange(app: Atlas, change: JSONObject) {
    val market = change.optDouble("marketUsd")
    val balances = change.optDouble("balanceUsd")
    if (!market.isFinite() || !balances.isFinite()) return
    val since = observedClock.format(Instant.ofEpochMilli(change.getLong("since")))
    val drivers = change.optJSONArray("drivers")?.objects().orEmpty()
    AtlasCard {
        Caption("Value change since $since")
        Heading(signedValue(market + balances))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Caption("Price movement")
                Text(signedValue(market), color = when { market > 0 -> Mint; market < 0 -> Coral; else -> Ink })
            }
            Column(Modifier.weight(1f)) {
                Caption("Balance changes")
                Text(signedValue(balances), color = Ink)
            }
        }
        if (drivers.isNotEmpty()) {
            HorizontalDivider(color = Line)
            Caption("Largest price effects")
            drivers.take(3).forEach { driver ->
                val asset = Asset.from(driver.getJSONObject("asset"))
                val impact = driver.getDouble("marketUsd")
                Row(Modifier.fillMaxWidth().clickable { app.go("asset", asset) }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AssetIcon(asset, 24)
                    Text(asset.symbol, Modifier.weight(1f), color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(signedValue(impact), color = if (impact > 0) Mint else Coral)
                }
            }
        }
    }
}

@Composable
private fun Allocation(rows: List<JSONObject>, total: Double) {
    val allocationColors = if(lightPalette)
        listOf(Mint, Color(0xFF414E9B), Color(0xFF884A06), Color(0xFF176483), Muted)
    else listOf(Mint, Color(0xFFA6B2FF), Color(0xFFFFC773), Color(0xFF81C6EB), Muted)
    if (!total.isFinite() || total <= 0.0) return
    val groups = rows.filter { it.optDouble("valueUsd") > 0 }
        .groupBy { Asset.from(it.getJSONObject("asset")).dailyKey() }.values
        .map { parts -> Asset.from(parts.first().getJSONObject("asset")).symbol.uppercase() to parts.sumOf { it.getDouble("valueUsd") } }
        .sortedByDescending { it.second }
    val segments = if (groups.size <= 4) groups else groups.take(4) + ("Other" to groups.drop(4).sumOf { it.second })
    Row(Modifier.fillMaxWidth().height(9.dp).clip(CircleShape), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        segments.forEachIndexed { index, (_, value) ->
            val fraction = (value / total).toFloat()
            if (fraction > 0) Box(Modifier.fillMaxHeight().weight(fraction).background(allocationColors[index]))
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        segments.take(3).forEachIndexed { index, (symbol, value) ->
            Text("$symbol ${(100 * value / total).toInt()}%", color = allocationColors[index], fontSize = 12.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
    }
}

internal fun clearPortfolioCache(context:Context){
    context.getSharedPreferences("portfolio_cache",0).edit().clear().apply()
}

private fun portfolioOwner(app:Atlas):String{
    val id=app.activity.getSharedPreferences("installation",0).getString("id",null)?:return ""
    val address=app.wallet.address.takeIf{app.wallet.session.isNotBlank()}.orEmpty()
    return MessageDigest.getInstance("SHA-256").digest("$id|$address".toByteArray()).joinToString(""){"%02x".format(it)}
}

@Composable
fun PortfolioScreen(app: Atlas) {
    val owner=remember(app.wallet.address,app.wallet.session){portfolioOwner(app)}
    key(owner){PortfolioContent(app,owner)}
}

@Composable private fun PortfolioContent(app:Atlas,owner:String) {
    val settings=app.activity.getSharedPreferences("appearance",0)
    val cache=app.activity.getSharedPreferences("portfolio_cache",0)
    val currency=settings.getString("currency","USD")?.takeIf{it in setOf("INR","EUR","GBP")}?:"USD"
    var data by remember { mutableStateOf<JSONObject?>(null) }
    var cachedAt by remember{mutableLongStateOf(0L)}
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var dialog by remember { mutableStateOf("") }
    var manual by remember { mutableStateOf(app.asset) }
    var amount by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var evmMode by remember { mutableStateOf(false) }
    var network by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(revision, app.wallet.address, app.wallet.session,currency) {
        loading = true
        failed = false
        data = null
        cachedAt=0
        val enabled=owner.isNotEmpty()&&settings.getBoolean("cache",true)
        if(!enabled||cache.getString("owner",null)!=owner)clearPortfolioCache(app.activity)
        if(enabled&&cache.getString("owner",null)==owner){
            val at=cache.getLong("at",0)
            val cached=runCatching{JSONObject(cache.getString("snapshot",null)?:error("No snapshot"))}.getOrNull()
            if(at>0&&cached!=null&&cached.list("positions").isNotEmpty()){
                data=cached
                cachedAt=at
            }
        }
        try {
            val fresh=app.api("/portfolio?currency=$currency")
            if(owner!=portfolioOwner(app))return@LaunchedEffect
            data=fresh
            cachedAt=0
            if(enabled&&settings.getBoolean("cache",true)&&fresh.text("warning").isEmpty()){
                if(fresh.list("positions").isEmpty())clearPortfolioCache(app.activity)
                else if(fresh.optInt("unpriced")==0&&fresh.num("totalUsd")!=null){
                    val snapshot=JSONObject().put("positions",fresh.getJSONArray("positions"))
                        .put("totalUsd",fresh.getDouble("totalUsd")).put("conversion",fresh.optJSONObject("conversion"))
                    cache.edit().putString("owner",owner).putLong("at",System.currentTimeMillis())
                        .putString("snapshot",snapshot.toString()).apply()
                }
            }
        }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally { loading = false }
    }
    fun save(path: String, body: JSONObject) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                app.api(path, body)
                clearPortfolioCache(app.activity)
                dialog = ""
                revision++
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { app.message(e.message ?: "Could not save") }
            finally { saving = false }
        }
    }
    val rows = data?.optJSONArray("positions")?.objects().orEmpty().sortedByDescending { it.optDouble("valueUsd", -1.0) }
    val hidden=app.hideBalances
    val hasValue=rows.any{it.num("valueUsd")!=null}
    val watch = data?.optString("watch").orEmpty()
    val wallet = data?.optString("wallet").orEmpty()
    val evm = data?.optString("evm").orEmpty()
    fun chain(row:JSONObject)=row.optString("network","Manual")
    val chains=rows.map { chain(it) }.distinct()
    val active=network.takeIf { it in chains }.orEmpty()
    val filtered=if(active.isEmpty())rows else rows.filter { chain(it)==active }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { TrackEntry(app) }
        item {
            AtlasCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    Caption("CoinGecko  ·  USD")
                    TextButton(onClick={
                        app.hideBalances=!hidden
                        app.activity.getSharedPreferences("appearance",0).edit().putBoolean("hide",!hidden).apply()
                        Widgets.restore(app.activity)
                    }){Text(if(hidden)"Show" else "Hide")}
                    TextButton(enabled = !loading, onClick = { revision++ }) { Text(if (failed) "Retry" else "Refresh") }
                }
                Text(when{hidden->"••••";!hasValue->"—";else->data?.dailyMoney("totalUsd")?:"—"}, color = Ink, fontSize = 34.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Mint)
                if(!hidden&&hasValue&&currency!="USD"){
                    val fx=data?.optJSONObject("conversion")?.takeIf{it.text("currency")==currency}
                    val amount=fx?.num("amount")
                    val at=fx?.optLong("fetchedAt")?:0L
                    if(amount!=null&&at>0){
                        val local=NumberFormat.getNumberInstance(Locale.getDefault()).apply{minimumFractionDigits=2;maximumFractionDigits=2}
                        Text("≈ $currency "+local.format(amount),color=Ink,fontWeight=FontWeight.SemiBold)
                        Caption("CoinGecko FX · fetched "+observedClock.format(Instant.ofEpochMilli(at)))
                    }else if(!loading)Caption("$currency conversion unavailable")
                }
                if(cachedAt>0)Text((if(failed)"Offline snapshot · " else "Saved · ")+
                    observedClock.format(Instant.ofEpochMilli(cachedAt)),color=Coral)
                else if (failed) Text("Portfolio unavailable", color = Coral)
                val unpriced = data?.optInt("unpriced") ?: 0
                if (unpriced > 0) Caption("$unpriced unpriced · excluded")
                data?.optString("warning")?.takeIf { it.isNotBlank() }?.let { Text(it, color = Coral) }
                if(!hidden&&hasValue)Allocation(rows, data?.optDouble("totalUsd") ?: 0.0)
                if (wallet.isNotEmpty()) {
                    val type = if (watch.isNotEmpty()) "Saved Solana" else "Connected · session only"
                    Caption("$type  ·  ${wallet.take(6)}…${wallet.takeLast(6)}")
                    if(watch.isBlank())TextButton({app.tab("alerts");app.alertPage=2}){Text("Include in background alerts")}
                    else if(app.wallet.address.isNotBlank()&&app.wallet.address!=watch)Caption("Connected wallet excluded")
                }
                if (evm.isNotEmpty()) Caption("EVM  ·  ${evm.take(6)}…${evm.takeLast(6)}")
            }
        }
        if(cachedAt==0L)item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { evmMode = watch.isEmpty() && evm.isNotEmpty(); address = if(evmMode) evm else watch; dialog = "wallet" }, modifier = Modifier.weight(1f)) {
                    Text("Wallet balances",fontSize=13.sp)
                }
                OutlinedButton(onClick = { manual = app.asset; amount = ""; dialog = "add" }, modifier = Modifier.weight(1f)) {
                    Text("Set holding")
                }
            }
        }
        if(!hidden)data?.optJSONObject("change")?.let { change -> item { PortfolioChange(app, change) } }
        if (!hidden&&rows.isNotEmpty()&&cachedAt==0L) item {
            data?.let { PortfolioHistory(app,it) }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Heading("Holdings")
                TextButton(onClick = { app.go("finance") }) { Text("Risk & yield") }
            }
            if (data!=null && rows.isEmpty()&&data?.text("warning").isNullOrEmpty()) Caption("No holdings")
        }
        if (chains.size>1) item {
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                (listOf("")+chains).forEach { id ->
                    FilterChip(active==id,{network=id},{Text(if(id=="") "All" else id.uppercase())})
                }
            }
            if(active.isNotEmpty()&&!hidden){
                val values=filtered.map{it.optDouble("valueUsd")}.filter{it.isFinite()}
                Caption("Priced holdings  ·  "+if(values.isEmpty())"—" else usd(values.sum()))
            }
        }
        items(filtered) { row ->
            val a = Asset.from(row.getJSONObject("asset"))
            val isManual = row.optString("source") == "manual"
            Row(Modifier.fillMaxWidth().clickable { app.go("asset", a) }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AssetIcon(a, 38)
                Column(Modifier.weight(1f)) {
                    Text(a.symbol.uppercase(), color = Ink, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Caption((if(hidden)"••••" else decimalLabel(row.optDouble("quantity"), true)) + if (isManual) "  ·  Manual" else "  ·  " + chain(row).uppercase())
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(if(hidden)"••••" else row.dailyMoney("valueUsd"), color = Ink, fontWeight = FontWeight.SemiBold)
                    Caption(row.dailyMoney("priceUsd"))
                }
                if (isManual&&!hidden&&cachedAt==0L) TextButton(onClick = {
                    manual = a
                    amount = decimalLabel(row.optDouble("quantity"))
                    dialog = "edit"
                }) { Text("Edit") }
            }
            HorizontalDivider(color = Line)
        }
    }
    if (dialog.isNotEmpty()) {
        val isWallet = dialog == "wallet"
        val qty = amount.toDoubleOrNull()
        AlertDialog(
            onDismissRequest = { if (!saving) dialog = "" },
            title = { Text(when (dialog) { "wallet" -> "Portfolio balance source"; "edit" -> "Edit holding"; else -> "Set holding" }) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (isWallet) {
                        Caption("Saved addresses remain in portfolio alerts and widgets after disconnecting.")
                        if(!evmMode&&app.wallet.address.isNotEmpty())TextButton({address=app.wallet.address}){Text("Use connected wallet")}
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            FilterChip(!evmMode,{evmMode=false;address=watch},{Text("Solana")},enabled=!saving)
                            FilterChip(evmMode,{evmMode=true;address=evm},{Text("EVM")},enabled=!saving)
                        }
                        OutlinedTextField(value = address, onValueChange = { address = it.trim().take(64) },
                            label = { Text(if(evmMode)"EVM address" else "Solana public address") }, modifier = Modifier.fillMaxWidth())
                        if ((if(evmMode)evm else watch).isNotBlank()) TextButton(enabled = !saving, onClick = {
                            save("/portfolio/wallet", JSONObject().put("family",if(evmMode)"evm" else "solana").put("address", ""))
                        }) { Text("Stop watching", color = Coral) }
                    } else {
                        if (dialog == "edit") Text(manual.name)
                        else DailyAssetPicker(app, manual) { manual = it }
                        OutlinedTextField(value = amount, onValueChange = { amount = it.replace(',', '.').take(48) },
                            singleLine = true, label = { Text("Quantity · ${manual.symbol.uppercase()}") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                        if (dialog == "edit") TextButton(enabled = !saving, onClick = {
                            save("/portfolio/manual", JSONObject().put("asset", manual.json()).put("quantity", JSONObject.NULL))
                        }) { Text("Remove holding", color = Coral) }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !saving && if (isWallet) (if(evmMode)address.matches(Regex("0x[a-fA-F0-9]{40}")) else address.length in 32..44) else qty != null && qty > 0 && qty <= 1e30,
                    onClick = {
                        if (isWallet) save("/portfolio/wallet", JSONObject().put("family",if(evmMode)"evm" else "solana").put("address", address))
                        else save("/portfolio/manual", JSONObject().put("asset", manual.json()).put("quantity", qty))
                    }) { Text("Save") }
            },
            dismissButton = { TextButton(enabled = !saving, onClick = { dialog = "" }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun PortfolioHistory(app:Atlas,portfolio:JSONObject){
    var period by remember { mutableIntStateOf(0) }
    var report by remember(period,portfolio){ mutableStateOf<JSONObject?>(null) }
    var failed by remember(period,portfolio){ mutableStateOf(false) }
    LaunchedEffect(period,portfolio) {
        if(period>0)try{
            report=app.api("/portfolio/history?days="+period)
        }catch(e:CancellationException){throw e}catch(_:Exception){failed=true}
    }
    AtlasCard {
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            listOf(0,7,30,90).forEach { n ->
                FilterChip(period==n,{period=n},{Text(if(n==0)"Value" else n.toString()+"D")})
            }
        }
        val points=if(period==0)portfolio.optJSONArray("history") else report?.optJSONArray("values")
        val rows=points?.objects().orEmpty()
        val values=rows.map {it.optDouble("usd")}
        Caption(if(period==0)"Observed balance" else "Current holdings · backtest")
        if(failed)Caption("History unavailable")
        else if(points==null)LinearProgressIndicator(Modifier.fillMaxWidth(),color=Mint)
        else if(values.size<2)Caption(if(period==0)"${values.size} snapshots" else "No complete history")
        else {
            val delta=values.last()-values.first()
            val tint=if(delta<0)Coral else Mint
            val percent=if(values.first()>0) pct(delta*100/values.first()) else ""
            Text(usd(delta)+"  "+percent,color=tint,fontWeight=FontWeight.SemiBold)
            Box(Modifier.fillMaxWidth().height(104.dp)){Chart(values,tint)}
            val format=java.text.SimpleDateFormat(if(period==0)"MMM d HH:mm" else "MMM d",java.util.Locale.getDefault())
            if(period>0)format.timeZone=java.util.TimeZone.getTimeZone("UTC")
            Caption(format.format(java.util.Date(rows.first().getLong("at")))+"  –  "+format.format(java.util.Date(rows.last().getLong("at"))))
            if(period>0)report?.let {
                Caption("${it.optInt("covered")} of ${it.optInt("total")} positions · ${it.optDouble("coveragePct").toInt()}% of priced value")
            }
        }
    }
}
