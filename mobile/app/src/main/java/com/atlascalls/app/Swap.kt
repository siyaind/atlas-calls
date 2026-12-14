package com.atlascalls.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Locale

private const val nativeSol = "So11111111111111111111111111111111111111112"
private const val usdcSol = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
private fun shortMint(s: String) = if (s.length > 12) s.take(5) + "…" + s.takeLast(5) else s

@Composable
private fun MintButton(label: String, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, shape = RoundedCornerShape(24.dp),
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = Mint.copy(alpha = .12f), contentColor = Mint)) {
        Text(label, fontWeight = FontWeight.SemiBold)
        Text("  ▾")
    }
}

@Composable
private fun SwapLine(name: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Caption(name)
        Spacer(Modifier.weight(1f))
        Text(value, color = Ink, fontSize = 14.sp)
    }
}

@Composable
fun SwapScreen(app: Atlas) {
    val asset = app.asset
    val wallet = app.wallet.address
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    var assetMint by remember(asset) { mutableStateOf(when {
        asset.id == "solana" -> nativeSol
        asset.id == "usd-coin" -> usdcSol
        asset.network == "solana" -> asset.address
        else -> ""
    }) }
    var pay by remember(asset) { mutableStateOf(if (assetMint == nativeSol) usdcSol else nativeSol) }
    var receive by remember(asset) { mutableStateOf(assetMint) }
    var amount by remember(asset) { mutableStateOf("") }
    var bps by remember { mutableIntStateOf(50) }
    var adaptive by remember { mutableStateOf(false) }
    var tab by remember { mutableIntStateOf(0) }
    var plan by remember { mutableStateOf<JSONObject?>(null) }
    var privateRelay by remember { mutableStateOf(false) }
    var split by remember { mutableStateOf(false) }
    val scroll=rememberScrollState()
    var selecting by remember { mutableStateOf("") }
    val names=remember { mutableStateMapOf<String,String>() }
    var mintInput by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf("") }
    var receipt by remember { mutableStateOf<JSONObject?>(null) }
    var quote by remember(wallet, pay, receive, amount, bps, adaptive, plan, split, privateRelay) { mutableStateOf<JSONObject?>(null) }
    var review by remember(quote) { mutableStateOf(false) }
    var insight by remember(quote) { mutableStateOf("") }
    var seconds by remember(quote) { mutableIntStateOf(0) }

    fun label(m: String): String = when (m) {
        "" -> "Select"
        nativeSol -> "SOL"
        usdcSol -> "USDC"
        assetMint -> asset.symbol.take(10).uppercase().ifBlank { shortMint(m) }
        else -> names[m] ?: shortMint(m)
    }
    fun runTask(title: String, task: suspend () -> Unit) {
        if (busy.isNotEmpty()) return
        busy = title
        error = ""
        scope.launch {
            try { task() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message?.take(120) ?: "Request failed" }
            finally { busy = "" }
        }
    }
    fun choose(mint: String) {
        if (selecting == "Pay") pay = mint else receive = mint
        selecting = ""
        mintInput = ""
        error = ""
    }

    LaunchedEffect(asset) {
        if (assetMint.isEmpty() && asset.id.isNotBlank() && asset.type == "coin") {
            try {
                val m = app.api("/swap/mint?id=" + enc(asset.id)).getString("mint")
                assetMint = m
                if (receive.isBlank() && m != pay) receive = m
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { if (receive.isEmpty()) error = "Solana mint unavailable" }
        }
    }
    LaunchedEffect(quote) {
        val deadline = quote?.optLong("expires") ?: return@LaunchedEffect
        do {
            seconds = ((deadline - System.currentTimeMillis()).coerceAtLeast(0) / 1000L).toInt()
            if (seconds == 0) review = false else delay(500)
        } while (seconds > 0)
    }

    val q = quote
    val feeSide=label(if(q?.optBoolean("feeOnOutput")==true)receive else pay)
    val routes = q?.optJSONArray("routes")?.objects().orEmpty()
    val best = routes.firstOrNull()
    val idle = busy.isEmpty()
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SwapChips(listOf("Swap","Orders","Bridge"),tab,idle){
            if(tab!=it){tab=it; error=""; plan=null; quote=null}
        }
        if(tab==2){
            BridgeScreen(app)
            return@Column
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("SOLANA MAINNET", color = Mint, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Spacer(Modifier.weight(1f))
            Caption("Atlas fee  0.10%")
        }
        plan?.let { saved ->
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                val t=saved.getString("target")
                Caption(if(t.isEmpty())"Recurring order" else "Limit · "+t+" "+label(receive))
                Spacer(Modifier.weight(1f))
                TextButton({plan=null;error=""},enabled=idle){Text("Clear")}
            }
        }
        AtlasCard {
            Caption("You pay")
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = amount, onValueChange = {
                    if (it.length <= 38 && it.matches(Regex("[0-9]*[.]?[0-9]*"))) amount = it
                }, placeholder = { Text("0.00") }, modifier = Modifier.weight(1f), singleLine = true,
                    textStyle = MaterialTheme.typography.titleLarge.copy(color = Ink), enabled = idle && plan==null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                Spacer(Modifier.width(10.dp))
                MintButton(label(pay)) { if (idle && plan==null) selecting = "Pay" }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = idle && plan==null && receive.isNotEmpty(), onClick = {
                    val old = pay
                    pay = receive
                    receive = old
                    amount = ""
                    error = ""
                }) { Text("⇅  Reverse", color = Mint) }
                Spacer(Modifier.weight(1f))
                Caption("Exact input")
            }
            Caption("Estimated receive")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(best?.getString("output") ?: "—", modifier = Modifier.weight(1f), color = Ink,
                    fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                MintButton(label(receive)) { if (idle && plan==null) selecting = "Receive" }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Caption("Slippage")
                Spacer(Modifier.weight(1f))
                for (v in listOf(10, 50, 100)) {
                    FilterChip(selected = bps == v, onClick = { bps = v }, enabled = idle && plan==null,
                        label = { Text("${v / 100.0}%") })
                }
            }
        }
        if(tab==1){
            SwapOrders(app,pay,receive,amount,bps,::label){saved->
                pay=saved.getString("inputMint")
                receive=saved.getString("outputMint")
                amount=saved.getString("amount")
                bps=saved.getInt("slippageBps")
                plan=saved
                tab=0
                error=""
                scope.launch{scroll.scrollTo(0)}
            }
            return@Column
        }
        SwapChips(listOf("Best quote","Adaptive"),if(adaptive)1 else 0,idle){adaptive=it==1}
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            FilterChip(split,{split=!split},{Text("50/50 split")},enabled=idle)
            FilterChip(privateRelay,{privateRelay=!privateRelay},{Text("Jito MEV")},enabled=idle)
        }
        if (error.isNotEmpty()) Text(error, color = Coral)
        if (q != null && best != null) {
            AtlasCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Heading("Route comparison")
                    Spacer(Modifier.weight(1f))
                    Caption(if (seconds > 0) "${seconds}s" else "Expired")
                }
                if (adaptive) Caption(q.getString("model"))
                if (split && routes.none{it.optBoolean("split")})Caption("Independent split unavailable")
                routes.forEach { r ->
                    val top = r === best
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(r.getString("provider"), color = if (top) Mint else Ink, fontWeight = FontWeight.Medium)
                            Caption(if (r.optBoolean("split")) (if(r.getBoolean("verified"))"50/50 · Simulated" else "50/50 · Quote only") else if (r.has("forecast")) "Model " + r.getString("forecast") else if (r.getBoolean("verified")) "Simulated" else "Quote only")
                        }
                        Text(r.getString("output") + " " + label(receive), color = Ink)
                    }
                }
                if (q.has("tradeoff")) Caption(q.getString("tradeoff")+" "+label(receive)+" below top quote")
                if (!q.isNull("edge") && q.getString("edge") != "0") {
                    Text("+${q.getString("edge")} ${label(receive)} vs next quote", color = Mint, fontSize = 14.sp)
                }
                HorizontalDivider(color = Line)
                SwapLine("Minimum", best.getString("minimum") + " " + label(receive))
                SwapLine("Price impact", if (best.isNull("impact")) "Unknown" else
                    String.format(Locale.US,"%.3f%%", best.getDouble("impact")))
                SwapLine(if(q.optBoolean("feeOnOutput"))"Fee · quoted output" else "Fee · included", q.getString("fee") + " " + feeSide)
                if (q.has("gasSOL")) {
                    SwapLine("Network fee", q.getString("gasSOL") + " SOL")
                    SwapLine("Account deposit", q.getString("rentSOL") + " SOL")
                }
                if (q.optString("reason").isNotBlank()) Caption(q.getString("reason"))
                if (insight.isNotEmpty()) Text(insight, color = Ink, fontSize = 14.sp)
                else TextButton(enabled = idle && seconds > 0, onClick = {
                    runTask("Analyzing") {
                        insight = app.api("/swap/insight", JSONObject().put("token",q.getString("token"))).getString("text")
                    }
                }) { Text("Route analysis", color = Mint) }
            }
            if (q.has("transaction")) Action("Review swap", enabled = idle && seconds > 0) { review = true }
        }
        Action(if (!idle) busy + "…" else if (q == null) "Compare routes" else "Refresh quotes",
            enabled = idle && amount.isNotBlank() && pay.isNotBlank() && receive.isNotBlank() && pay != receive) {
            runTask("Comparing") {
                quote = null
                quote = app.api("/swap/quote", JSONObject().put("inputMint",pay).put("outputMint",receive)
                    .put("amount", if (amount.startsWith(".")) "0$amount" else amount)
                    .put("slippageBps",bps).put("adaptive", adaptive).put("plan",plan?.getString("id"))
                    .put("split",split).put("privateRelay",privateRelay))
            }
        }
        if (wallet.isBlank()) TextButton(enabled = idle, onClick = {
            runTask("Connecting") { app.wallet.connect() }
        }) { Text("Connect wallet", color = Mint) }
        receipt?.let { result ->
            AtlasCard {
                Heading(result.getString("status"))
                TextButton(onClick = {
                    uriHandler.openUri("https://explorer.solana.com/tx/" + result.getString("signature"))
                }) { Text("View transaction ↗", color = Mint) }
            }
        }
    }
    if (selecting.isNotEmpty()) {
        var matches by remember(mintInput){mutableStateOf<List<JSONObject>>(emptyList())}
        var searching by remember(mintInput){mutableStateOf(false)}
        var failure by remember(mintInput){mutableStateOf("")}
        LaunchedEffect(mintInput){
            if(mintInput.trim().isEmpty())return@LaunchedEffect
            searching=true
            delay(360)
            try{
                matches=app.api("/swap/assets?q="+enc(mintInput.trim())).getJSONArray("items").objects()
                if(matches.isEmpty())failure="No markets"
            }catch(e:CancellationException){throw e}catch(_:Exception){failure="Search unavailable"}
            searching=false
        }
        AlertDialog(onDismissRequest = { selecting = ""; mintInput = "" },
            title = { Text("$selecting token") }, text = {
                Column(Modifier.heightIn(max=365.dp),verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value=mintInput,onValueChange={mintInput=it.take(64)},singleLine=true,label={Text("Symbol, name or mint")})
                    if(searching)LinearProgressIndicator(Modifier.fillMaxWidth())
                    if(failure.isNotBlank())Caption(failure)
                    Column(Modifier.verticalScroll(rememberScrollState())){
                        if(mintInput.isBlank())listOf(nativeSol,usdcSol,assetMint).filter { it.isNotBlank() }.distinct().forEach { m ->
                            TextButton(onClick = { choose(m) }) {Text(label(m)+"    "+shortMint(m))}
                        }
                        matches.forEach { row ->
                            val mint=row.getString("mint")
                            val symbol=row.getString("symbol")
                            val verified=row.optBoolean("verified")
                            TextButton(onClick={
                                if(verified&&symbol.isNotBlank())names[mint]=symbol.take(10)
                                choose(mint)
                            }){
                                Column(Modifier.fillMaxWidth()){
                                    Text(symbol+" · "+row.optString("name"),maxLines=1,color=Ink)
                                    Caption(shortMint(mint)+if(verified)" · Jupiter verified" else " · Unverified")
                                }
                            }
                        }
                    }
                }
            }, confirmButton = {
                if(mintInput.trim().matches(Regex("[1-9A-HJ-NP-Za-km-z]{32,44}")))TextButton(onClick = { choose(mintInput.trim()) }) { Text("Use mint") }
            }, dismissButton = { TextButton(onClick = { selecting = ""; mintInput = "" }) { Text("Cancel") } })
    }
    if (review && q != null && best != null && q.has("transaction")) {
        AlertDialog(onDismissRequest = { review = false }, title = { Text("Mainnet swap") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Pay $amount ${label(pay)}")
                Text(pay, fontSize = 12.sp)
                Text("Receive at least ${best.getString("minimum")} ${label(receive)}")
                Text(receive, fontSize = 12.sp)
                Text("Via ${best.getString("provider")}  ·  ${bps/100.0}% slippage")
                Text(if(q.getBoolean("privateRelay"))"Jito MEV relay" else "Standard RPC")
                Text("Atlas 0.10% included · "+q.getString("fee")+" "+feeSide)
                if(q.optBoolean("feeOnOutput"))Caption("Fixed at 0.10% of quoted output")
                Text(q.getString("feeWallet"), fontSize = 12.sp)
                Text("Network ${q.getString("gasSOL")} SOL · Deposit ${q.getString("rentSOL")} SOL")
            }
        }, confirmButton = {
            TextButton(enabled = idle && seconds > 0, onClick = {
                review = false
                runTask("Awaiting wallet") {
                    val tx = app.wallet.signTransaction(q.getString("transaction"))
                    check(wallet == app.wallet.address && System.currentTimeMillis() < q.getLong("expires")) { "Quote expired" }
                    busy = "Submitting"
                    quote = null
                    receipt = app.api("/swap/submit",JSONObject().put("token",q.getString("token")).put("signed",tx))
                    plan=null
                }
            }) { Text("Sign and submit") }
        }, dismissButton = { TextButton(onClick = { review = false }) { Text("Cancel") } })
    }
}
