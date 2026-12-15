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
import org.json.JSONArray
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import java.math.BigInteger
import java.util.Locale

internal fun shortMint(s: String) = if (s.length > 12) s.take(5) + "…" + s.takeLast(5) else s

private val mintPattern = Regex("[1-9A-HJ-NP-Za-km-z]{32,44}")

// An explicitly selected contract must never be replaced by a matching ticker or listing.
internal fun initialSwapMint(asset: Asset): String = when {
    asset.address.isNotBlank() -> asset.address.takeIf {
        asset.network == "solana" && mintPattern.matches(it)
    }.orEmpty()
    asset.type != "coin" || asset.network.isNotBlank() -> ""
    asset.id == "solana" -> nativeSol
    asset.id == "usd-coin" -> usdcSol
    else -> ""
}

private fun normalizedAmount(value: String) = if (value.startsWith(".")) "0$value" else value

// Keep the payer signature available for Explorer if the connection drops after submission.
internal fun swapSignature(bytes: ByteArray): String {
    require(bytes.size > 65 && bytes[0].toInt() == 1) { "Invalid signed swap" }
    val signature = bytes.copyOfRange(1, 65)
    val digits = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
    val radix = BigInteger.valueOf(58L)
    var value = BigInteger(1, signature)
    require(value.signum() > 0) { "Wallet signature missing" }
    val result = StringBuilder()
    while (value.signum() > 0) {
        val (next, digit) = value.divideAndRemainder(radix)
        result.append(digits[digit.toInt()])
        value = next
    }
    return "1".repeat(signature.takeWhile { it == 0.toByte() }.size) + result.reverse().toString()
}

// Store only the displayed receipt, never a signed payload, quote token or session.
// Wallet submissions persist a hash before the handoff and are only matched
// to receipts for the exact reviewed message and payer.
internal fun walletSwapDigest(tx:ByteArray,wallet:String):String{
    require(tx.size in 135..1232 && tx[0].toInt()==1 && (1..64).all{tx[it].toInt()==0}){"Invalid swap"}
    // One unsigned v0 transaction. Its first static key must be the payer.
    require(tx[65].toInt()==-128 && tx[66].toInt()==1 && tx[69].toInt() in 1..127 &&
        walletAddress(tx.copyOfRange(70,102))==wallet){"Swap payer mismatch"}
    return java.security.MessageDigest.getInstance("SHA-256").digest(tx.copyOfRange(65,tx.size))
        .joinToString(""){"%02x".format(Locale.ROOT,it.toInt() and 255)}
}
internal fun returnedSignature(id:ByteArray):String{
    require(id.size==64){"Invalid wallet receipt"}
    return swapSignature(byteArrayOf(1)+id+byteArrayOf(0))
}

private object SwapReceipts {
    private val signaturePattern=Regex("[1-9A-HJ-NP-Za-km-z]{64,88}")
    private val handoffPattern=Regex("wallet-[0-9a-f]{64}")
    private fun validId(id:String)=signaturePattern.matches(id)||handoffPattern.matches(id)
    private val terminal=setOf("Confirmed","Failed")
    fun pending(row:JSONObject)=row.optString("status") !in terminal
    fun needsCheck(row:JSONObject)=pending(row)||row.isNull("networkSOL")||
        (row.optString("status")=="Confirmed"&&row.isNull("received"))

    @Synchronized fun read(c:Context,wallet:String):List<JSONObject>{
        if(wallet.isBlank())return emptyList()
        val raw=c.getSharedPreferences("swap_receipts",Context.MODE_PRIVATE).getString(wallet,"[]")
        return JSONArray(raw?:"[]").objects().filter{validId(it.optString("signature"))}
    }
    @Synchronized fun update(c:Context,wallet:String,rows:List<JSONObject>):List<JSONObject>{
        require(wallet.isNotBlank())
        val byId=read(c,wallet).associateBy{it.getString("signature")}.toMutableMap()
        rows.forEach{row->
            val id=row.getString("signature")
            require(validId(id))
            if(signaturePattern.matches(id)&&handoffPattern.matches(row.optString("resolves"))){
                byId.remove(row.getString("resolves"))
            }
            val old=byId[id]
            if(old==null)byId[id]=row
            else {
                if(pending(old)){
                    old.put("status",row.getString("status"))
                    if(signaturePattern.matches(row.optString("candidate")))old.put("candidate",row.getString("candidate"))
                }
                if(old.getString("status")==row.getString("status")){
                    for(k in listOf("networkSOL","received","depositSOL"))if(!row.isNull(k))old.put(k,row.getString(k))
                }
            }
        }
        val values=byId.values.sortedByDescending{it.optLong("at")}
        val keep=values.filterIndexed{i,r->i<20||pending(r)}
        check(c.getSharedPreferences("swap_receipts",Context.MODE_PRIVATE).edit()
            .putString(wallet,JSONArray(keep).toString()).commit()){"Receipt storage unavailable"}
        return keep
    }
    suspend fun reconcile(c:Context,wallet:String):List<JSONObject>{
        val stored=withContext(Dispatchers.IO){read(c,wallet)}
        var latest=stored
        for(row in stored.filter{handoffPattern.matches(it.getString("signature"))}.take(3)){
            val id=row.getString("signature")
            val digest=id.removePrefix("wallet-")
            val body=JSONObject().put("wallet",wallet).put("digest",digest)
                .put("signature",row.optString("candidate")).put("outputMint",row.getString("outputMint"))
            val resolved=request("/swap/reconcile",body)
            if(resolved.optString("status") !in setOf("Confirmed","Failed"))continue
            check(resolved.optString("digest")==digest && signaturePattern.matches(resolved.optString("signature"))){"Receipt mismatch"}
            val merged=JSONObject(row.toString()).put("resolves",id)
            for(key in listOf("signature","status","received","networkSOL","depositSOL"))
                if(!resolved.isNull(key))merged.put(key,resolved.getString(key))
            latest=withContext(Dispatchers.IO){update(c,wallet,listOf(merged))}
        }
        for(rows in stored.filter{signaturePattern.matches(it.getString("signature"))&&needsCheck(it)}.chunked(5)){
            val ids=rows.map{it.getString("signature")}
            val mints=rows.map{it.getString("outputMint")}
            val body=JSONObject().put("signatures",JSONArray(ids)).put("outputMints",JSONArray(mints))
            val statuses=request("/swap/status",body).getJSONArray("receipts").objects()
            check(statuses.map{it.getString("signature")}==ids){"Receipt mismatch"}
            val changes=statuses.filter{it.optString("status") in setOf("Submitted","Confirmed","Failed")}
            if(changes.isNotEmpty())latest=withContext(Dispatchers.IO){update(c,wallet,changes)}
        }
        return latest
    }
}

private fun validateQuote(q: JSONObject, request: JSONObject, wallet: String) {
    check(q.optString("chain") == "solana-mainnet" &&
        q.optString("inputMint") == request.getString("inputMint") &&
        q.optString("outputMint") == request.getString("outputMint") &&
        q.optString("amount") == request.getString("amount") &&
        q.optInt("slippageBps") == request.getInt("slippageBps") &&
        q.optBoolean("privateRelay") == request.getBoolean("privateRelay") &&
        q.optString("planId") == request.optString("plan") &&
        q.optInt("feeBps") == 10 &&
        q.optString("feeMint") == request.getString(if(q.optBoolean("feeOnOutput")) "outputMint" else "inputMint")
    ) { "Quote changed · refresh required" }
    if (!q.isNull("transaction")) {
        check(wallet.isNotBlank() && q.optString("payer") == wallet &&
            q.optString("reason").isBlank() && q.getJSONArray("routes").getJSONObject(0).getBoolean("verified") &&
            mintPattern.matches(q.optString("feeWallet"))
        ) { "Swap verification failed" }
    }
    check(q.getLong("expires") > System.currentTimeMillis()) { "Quote expired" }
}

@Composable
private fun MintButton(label: String, asset: Asset?, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, shape = RoundedCornerShape(24.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = Mint.copy(alpha = .12f), contentColor = Mint)) {
        if (asset?.logoUrl() != null) {
            AssetIcon(asset, 22)
            Spacer(Modifier.width(6.dp))
        }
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
    val session = app.wallet.session
    var assetMint by remember(asset) { mutableStateOf(initialSwapMint(asset)) }
    var pay by remember(asset) { mutableStateOf(if (assetMint == nativeSol) usdcSol else nativeSol) }
    var receive by remember(asset) { mutableStateOf(assetMint) }
    var amount by remember(asset) { mutableStateOf("") }
    var bps by remember { mutableIntStateOf(50) }
    var adaptive by remember { mutableStateOf(false) }
    var tab by remember { mutableIntStateOf(if(app.swapOrders)1 else 0) }
    var focusedReminder by remember { mutableStateOf(app.swapReminderId) }
    LaunchedEffect(app.swapReminderId){
        if(app.swapReminderId.isNotBlank()){
            focusedReminder=app.swapReminderId
            tab=1
            app.swapReminderId=""
        }
        app.swapOrders=false
    }
    var plan by remember { mutableStateOf<JSONObject?>(null) }
    var privateRelay by remember { mutableStateOf(false) }
    var split by remember { mutableStateOf(false) }
    val scroll=rememberScrollState()
    var selecting by remember { mutableStateOf("") }
    val names=remember { mutableStateMapOf<String,String>() }
    val images=remember { mutableStateMapOf<String,String>() }
    var mintInput by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf("") }
    var receipts by remember(wallet) { mutableStateOf(emptyList<JSONObject>()) }
    var expanded by remember(wallet) { mutableStateOf(false) }
    var refreshReceipts by remember(wallet) { mutableIntStateOf(0) }
    var receiptError by remember(wallet) { mutableStateOf(false) }
    var checking by remember(wallet) { mutableStateOf(false) }
    var readiness by remember(session,pay,receive) { mutableStateOf<JSONObject?>(null) }
    var checkingPair by remember(session,pay,receive) { mutableStateOf(false) }
    val handingOff=busy=="Submitting"||busy=="Awaiting wallet"
    LaunchedEffect(wallet,refreshReceipts,handingOff){
        if(wallet.isBlank()||handingOff)return@LaunchedEffect
        try{
            receipts=withContext(Dispatchers.IO){SwapReceipts.read(app.activity,wallet)}
            for(wait in listOf(0L,5_000L,15_000L,30_000L,60_000L,90_000L)){
                if(receipts.none{SwapReceipts.needsCheck(it)})break
                delay(wait)
                checking=true
                try{
                    receipts=SwapReceipts.reconcile(app.activity,wallet)
                    receiptError=false
                }catch(e:CancellationException){throw e}
                catch(_:Exception){receiptError=true}
                finally{checking=false}
            }
        }catch(e:CancellationException){throw e}
        catch(_:Exception){receiptError=true}
    }
    LaunchedEffect(session,pay,receive){
        adaptive=false
        privateRelay=false
        if(pay.isBlank()||receive.isBlank()||pay==receive)return@LaunchedEffect
        checkingPair=true
        try{
            readiness=app.api("/swap/readiness?inputMint="+enc(pay)+"&outputMint="+enc(receive))
        }catch(e:CancellationException){throw e}
        catch(_:Exception){readiness=null}
        finally{checkingPair=false}
    }
    var quote by remember(session, wallet, pay, receive, amount, bps, adaptive, plan, split, privateRelay) { mutableStateOf<JSONObject?>(null) }
    var review by remember(quote) { mutableStateOf(false) }
    var insight by remember(quote) { mutableStateOf("") }
    var seconds by remember(quote) { mutableIntStateOf(0) }

    fun label(m: String): String = when (m) {
        "" -> "Select"
        nativeSol -> "SOL"
        usdcSol -> "USDC"
        else -> (names[m] ?: asset.symbol.takeIf { m == assetMint })?.uppercase(Locale.US)
            ?.takeIf { it.matches(Regex("[A-Z0-9$._-]{1,12}")) && it !in setOf("SOL","USDC") }
            ?.take(10) ?: shortMint(m)
    }
    fun swapAsset(mint: String): Asset {
        val image = if (mint == nativeSol || mint == usdcSol) "" else images[mint] ?: if (mint == assetMint) asset.image else ""
        return Asset("", label(mint), "", "solana", mint, image, "token")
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
        if (selecting == "Pay") {
            if (pay != mint) amount = ""
            pay = mint
        } else receive = mint
        quote = null
        selecting = ""
        mintInput = ""
        error = ""
    }

    LaunchedEffect(asset) {
        if (assetMint.isEmpty() && asset.id.isNotBlank() && asset.type == "coin" &&
            asset.network.isBlank() && asset.address.isBlank()) {
            try {
                val m = app.api("/swap/mint?id=" + enc(asset.id)).getString("mint")
                assetMint = m
                if (receive.isBlank() && m != pay && mintPattern.matches(m)) receive = m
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
    val unresolved=receipts.find{SwapReceipts.pending(it)&&it.optString("inputMint")==pay&&it.optString("outputMint")==receive}
    val walletDelivery=walletSends(app.wallet.usesAndroid,privateRelay,plan!=null)
    var acknowledged by remember(unresolved,quote){mutableStateOf(false)}
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SwapChips(listOf("Swap","Reminders","Bridge"),tab,idle){
            if(tab!=it){tab=it; error=""; plan=null; quote=null;focusedReminder=""}
        }
        if(tab==2){
            BridgeScreen(app)
            return@Column
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("SOLANA MAINNET", color = Mint, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Spacer(Modifier.weight(1f))
            val outputFee=readiness?.optBoolean("feeOnOutput")?:
                (pay !in listOf(nativeSol,usdcSol) && receive in listOf(nativeSol,usdcSol))
            Caption(if(tab==1)"Reminders only" else "Atlas 0.10% · "+if(outputFee)"Output" else "Input")
        }
        if(tab==0){
            val reason=q?.optString("reason")?:readiness?.optString("reason")
            val status=when {
                receive.isBlank()||pay==receive -> "Select a valid Solana pair"
                q!=null && seconds<=0 -> "Quote expired · Refresh required"
                q!=null && !q.isNull("transaction") -> "Simulation passed · Wallet approval required"
                !reason.isNullOrBlank() -> reason
                wallet.isBlank() -> "Preview only · Wallet required for simulation"
                checkingPair -> "Checking execution…"
                readiness==null -> "Execution status unknown · Quote required"
                else -> "Simulation required before approval"
            }
            Caption(status)
            if(wallet.isBlank())OutlinedButton(enabled=idle,modifier=Modifier.fillMaxWidth(),onClick={
                runTask("Connecting"){app.wallet.connect()}
            }){Text("Connect wallet")}
            if(receipts.isNotEmpty()){
                AtlasCard {
                    val pending=receipts.count{SwapReceipts.pending(it)}
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Box(Modifier.weight(1f)){Caption(if(pending>0)"$pending awaiting confirmation" else "On this device · Recent transactions")}
                        if(receipts.any{SwapReceipts.needsCheck(it)})TextButton({refreshReceipts++},enabled=!checking && idle){Text(if(checking)"Checking…" else "Check status")}
                    }
                    val rows=if(expanded)receipts else receipts.take(1)
                    rows.forEach { result ->
                        val signature=result.getString("signature")
                        val state=result.getString("status")
                        Text(result.optString("pair"),color=Ink,fontWeight=FontWeight.Medium)
                        Caption(state+" · "+DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date(result.getLong("at"))))
                        if(state=="Confirmed")Text(if(result.isNull("received"))"Received amount unavailable"
                            else "Received "+result.getString("received")+" "+result.optString("outputSymbol"),color=Mint)
                        if(expanded){
                            Caption("Route · "+result.optString("route"))
                            Caption("Minimum · "+result.optString("minimum"))
                            if(state!="Failed")Caption((if(state=="Confirmed")"Atlas fee · " else "Quoted Atlas fee · ")+result.optString("fee"))
                            Caption(if(result.isNull("networkSOL"))"Quoted network fee · "+result.optString("quotedGas")+" SOL"
                                else "Network fee · "+result.getString("networkSOL")+" SOL")
                            if(state!="Failed")Caption(if(result.isNull("depositSOL"))"Quoted deposit · "+result.optString("quotedRent")+" SOL"
                                else "Account deposit · "+result.getString("depositSOL")+" SOL")
                        }
                        if(signature.startsWith("wallet-")){
                            val candidate=result.optString("candidate")
                            TextButton(onClick={uriHandler.openUri(if(candidate.isBlank())"https://explorer.solana.com/address/$wallet" else "https://explorer.solana.com/tx/$candidate")}){
                                Text(if(candidate.isBlank())"Wallet activity ↗" else "Check wallet transaction ↗",color=Mint)
                            }
                        }else TextButton(onClick={uriHandler.openUri("https://explorer.solana.com/tx/$signature")}){
                            Text("Explorer · "+shortMint(signature)+" ↗",color=Mint)
                        }
                    }
                    TextButton({expanded=!expanded}){Text(if(expanded)"Collapse" else "Receipt details · "+receipts.size)}
                    if(pending>0)Caption("Check the transaction before retrying. Atlas never resubmits.")
                    if(receiptError)Text("Status check unavailable",color=Coral)
                }
            }else if(receiptError)Caption("Saved receipts unavailable")
        }
        plan?.let { saved ->
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                val t=saved.getString("target")
                Caption(if(t.isEmpty())"Recurring reminder" else "Target · "+t+" "+label(receive))
                Spacer(Modifier.weight(1f))
                TextButton({plan=null;error=""},enabled=idle){Text("Clear")}
            }
        }
        if(tab!=1||focusedReminder.isBlank())AtlasCard {
            Caption("You pay")
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = amount, onValueChange = {
                    if (it.length <= 38 && it.matches(Regex("[0-9]*[.]?[0-9]*"))) amount = it
                }, placeholder = { Text("0.00") }, modifier = Modifier.weight(1f), singleLine = true,
                    textStyle = MaterialTheme.typography.titleLarge.copy(color = Ink), enabled = idle && plan==null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                Spacer(Modifier.width(10.dp))
                MintButton(label(pay), swapAsset(pay)) { if (idle && plan==null) selecting = "Pay" }
            }
            Caption(if (pay == nativeSol) "Native SOL" else "Mint · " + shortMint(pay))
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
                MintButton(label(receive), swapAsset(receive)) { if (idle && plan==null) selecting = "Receive" }
            }
            if (receive.isNotBlank()) Caption(if (receive == nativeSol) "Native SOL" else "Mint · " + shortMint(receive))
            if (pay == receive) Caption("Choose different tokens")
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
            SwapOrders(app,pay,receive,amount,bps,::label,focusedReminder,{focusedReminder=""}){saved->
                focusedReminder=""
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
        val eligible=readiness?.optBoolean("adaptive")==true
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            FilterChip(!adaptive,{adaptive=false},{Text("Best returned quote")},enabled=idle)
            FilterChip(adaptive,{adaptive=true},{Text("Adaptive")},enabled=idle && eligible)
        }
        Caption(when{
            wallet.isBlank() -> "Adaptive ranking requires wallet simulations"
            checkingPair -> "Checking route history…"
            readiness==null -> "Adaptive ranking unavailable"
            !eligible && readiness?.optString("reason").isNullOrBlank() -> "Adaptive learning · More simulations needed"
            !eligible -> "Adaptive ranking unavailable for this pair"
            else -> "Adaptive estimates require comparable sizes and at least two simulated routes"
        })
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            FilterChip(split,{split=!split},{Text("50/50 route")},enabled=idle)
            FilterChip(privateRelay,{privateRelay=!privateRelay},{Text("Jito relay")},enabled=idle && wallet.isNotBlank())
        }
        if (error.isNotEmpty()) Text(error, color = Coral)
        if (q != null && best != null) {
            AtlasCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Heading(if(best.optBoolean("verified"))"Simulated routes" else "Returned quotes")
                    Spacer(Modifier.weight(1f))
                    Caption(if (seconds > 0) "${seconds}s" else "Expired")
                }
                if (adaptive) Caption(q.getString("model"))
                if (split && routes.none{it.optBoolean("split")})Caption("50/50 route unavailable")
                Caption("Net of Atlas fee · "+routes.size+" "+if(routes.size==1)"route" else "routes")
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
                else if(!q.isNull("token"))TextButton(enabled = idle && seconds > 0, onClick = {
                    runTask("Analyzing") {
                        insight = app.api("/swap/insight", JSONObject().put("token",q.getString("token"))).getString("text")
                    }
                }) { Text("Route analysis", color = Mint) }
            }
            if (!q.isNull("transaction")) Action("Review swap", enabled = idle && seconds > 0) { review = true }
        }
        Action(if (!idle) busy + "…" else if (q == null) "Compare routes" else "Refresh quotes",
            enabled = idle && amount.isNotBlank() && pay.isNotBlank() && receive.isNotBlank() && pay != receive) {
            runTask("Comparing") {
                quote = null
                val request = JSONObject().put("inputMint",pay).put("outputMint",receive)
                    .put("amount", normalizedAmount(amount))
                    .put("slippageBps",bps).put("adaptive", adaptive).put("plan",plan?.getString("id"))
                    .put("split",split).put("privateRelay",privateRelay)
                    .put("preview",wallet.isBlank() && plan==null)
                val response = app.api("/swap/quote", request)
                check(session == app.wallet.session && wallet == app.wallet.address) { "Wallet changed · refresh quotes" }
                validateQuote(response, request, wallet)
                quote = response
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
                            TextButton(onClick = { choose(m) }) {
                                AssetIcon(swapAsset(m), 26)
                                Spacer(Modifier.width(8.dp))
                                Text(label(m)+"    "+shortMint(m))
                            }
                        }
                        matches.forEach { row ->
                            val mint=row.getString("mint")
                            val symbol=row.getString("symbol")
                            val verified=row.optBoolean("verified")
                            val candidate = swapAsset(mint).copy(symbol = symbol, image = row.optString("image"))
                            TextButton(onClick={
                                if(verified&&symbol.isNotBlank())names[mint]=symbol.take(10)
                                if (verified && approvedAssetImage(candidate.image)) images[mint] = candidate.image
                                choose(mint)
                            }){
                                AssetIcon(candidate, 28)
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)){
                                    Text(symbol+" · "+row.optString("name"),maxLines=1,color=Ink)
                                    Caption(shortMint(mint)+if(verified)" · Jupiter verified" else " · Unverified")
                                }
                            }
                        }
                    }
                }
            }, confirmButton = {
                if(mintPattern.matches(mintInput.trim()))TextButton(onClick = { choose(mintInput.trim()) }) { Text("Use mint") }
            }, dismissButton = { TextButton(onClick = { selecting = ""; mintInput = "" }) { Text("Cancel") } })
    }
    if (review && q != null && best != null && !q.isNull("transaction")) {
        AlertDialog(onDismissRequest = { review = false }, title = { Text("Solana mainnet") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Caption("Signing wallet · " + shortMint(wallet))
                Text("Pay ${q.getString("amount")} ${label(pay)}")
                Text(if (pay == nativeSol) "Native SOL" else "Mint · $pay", fontSize = 12.sp)
                Text("Receive at least ${best.getString("minimum")} ${label(receive)}")
                Text(if (receive == nativeSol) "Native SOL" else "Mint · $receive", fontSize = 12.sp)
                Text("Via ${best.getString("provider")}  ·  ${bps/100.0}% slippage")
                Text(when{q.getBoolean("privateRelay")->"Jito MEV relay";walletDelivery->"Your wallet signs and sends";else->"Standard RPC"})
                Text("Atlas 0.10% included · "+q.getString("fee")+" "+feeSide)
                if(q.optBoolean("feeOnOutput"))Caption("Fixed at 0.10% of quoted output")
                Text("Fee recipient · " + q.getString("feeWallet"), fontSize = 12.sp)
                Text("Network ${q.getString("gasSOL")} SOL · Deposit ${q.getString("rentSOL")} SOL")
                if(unresolved!=null){
                    Text("An earlier swap on this pair is unresolved. Both could execute.",color=Coral)
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Checkbox(acknowledged,{acknowledged=it})
                        Text("I checked the previous transaction")
                    }
                }
            }
        }, confirmButton = {
            TextButton(enabled = idle && seconds > 0 && (unresolved==null || acknowledged), onClick = {
                review = false
                runTask("Awaiting wallet") {
                    check(quote === q && wallet == app.wallet.address && session == app.wallet.session &&
                        System.currentTimeMillis() < q.getLong("expires")) { "Quote expired" }
                    val row=JSONObject().put("at",System.currentTimeMillis())
                        .put("inputMint",pay).put("outputMint",receive).put("outputSymbol",label(receive))
                        .put("quotedGas",q.getString("gasSOL")).put("quotedRent",q.getString("rentSOL"))
                        .put("pair",q.getString("amount")+" "+label(pay)+" → "+label(receive))
                        .put("route",best.getString("provider"))
                        .put("fee",q.getString("fee")+" "+feeSide)
                        .put("minimum",best.getString("minimum")+" "+label(receive))
                    if(walletDelivery){
                        val bytes=android.util.Base64.decode(q.getString("transaction"),android.util.Base64.DEFAULT)
                        val id="wallet-"+walletSwapDigest(bytes,wallet)
                        row.put("signature",id).put("status","Wallet outcome unknown")
                        // Invalidate the quote before handing it off. Never switch
                        // to a second submission method when the wallet times out.
                        quote=null
                        try {
                            val returned=app.wallet.sendThroughWallet(wallet,bytes,q.getLong("expires")){
                                withContext(Dispatchers.IO){SwapReceipts.update(app.activity,wallet,listOf(row))}
                            }
                            val result=JSONObject(row.toString()).put("candidate",returnedSignature(returned))
                                .put("status","Checking wallet transaction")
                            withContext(Dispatchers.IO+kotlinx.coroutines.NonCancellable){
                                SwapReceipts.update(app.activity,wallet,listOf(result))
                            }
                            amount=""
                        }catch(e:CancellationException){throw e}
                        catch(e:Exception){
                            error=e.message?.take(120)?:"Wallet response unavailable"
                            app.message(error)
                        }finally{
                            refreshReceipts++
                        }
                        expanded=false
                        scroll.scrollTo(0)
                        return@runTask
                    }
                    val tx = try{app.wallet.signTransaction(q.getString("transaction"))}
                        catch(e:Exception){quote=null;throw e}
                    check(quote === q && wallet == app.wallet.address && session == app.wallet.session &&
                        System.currentTimeMillis() < q.getLong("expires")) { "Quote expired" }
                    val expected = swapSignature(android.util.Base64.decode(tx, android.util.Base64.DEFAULT))
                    busy = "Submitting"
                    quote = null
                    plan=null
                    row.put("status","Submission uncertain").put("signature",expected)
                    receipts=withContext(Dispatchers.IO){SwapReceipts.update(app.activity,wallet,listOf(row))}
                    try {
                        check(session==app.wallet.session && wallet==app.wallet.address &&
                            System.currentTimeMillis()<q.getLong("expires")){"Quote expired before submission"}
                        val result = app.api("/swap/submit",JSONObject().put("token",q.getString("token")).put("signed",tx))
                        check(result.getString("signature")==expected &&
                            result.getString("status") in setOf("Confirmed","Failed","Submitted","Submission uncertain")){"Transaction mismatch"}
                        receipts=withContext(Dispatchers.IO){SwapReceipts.update(app.activity,wallet,listOf(result))}
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { app.message("Submission uncertain · Check receipt") }
                    expanded=false
                    amount=""
                    scroll.scrollTo(0)
                }
            }) { Text(if(walletDelivery)"Approve in wallet" else "Sign and submit") }
        }, dismissButton = { TextButton(onClick = { review = false }) { Text("Cancel") } })
    }
}
