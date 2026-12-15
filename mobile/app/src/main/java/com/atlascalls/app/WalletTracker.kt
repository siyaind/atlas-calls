package com.atlascalls.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import org.json.JSONObject

internal val walletChains=linkedMapOf("eth" to "Ethereum","base" to "Base","arbitrum" to "Arbitrum","bsc" to "BNB Chain","polygon_pos" to "Polygon","optimism" to "Optimism","avax" to "Avalanche")
internal fun publicAddress(value:String):Boolean {
    if(value.startsWith("0x"))return value.matches(Regex("0x[a-fA-F0-9]{40}"))
    if(value.length !in 32..44)return false
    val alphabet="123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
    var num=java.math.BigInteger.ZERO
    for(c in value){
        val digit=alphabet.indexOf(c)
        if(digit<0)return false
        num=num.multiply(java.math.BigInteger.valueOf(58L)).add(java.math.BigInteger.valueOf(digit.toLong()))
    }
    return value.takeWhile{it=='1'}.length+(num.bitLength()+7)/8==32
}
private fun String.shortAddress()=take(6)+"…"+takeLast(5)
private fun JSONObject.ref()=getString("network")+":"+getString("address")
private fun JSONObject.chainName()=walletChains[optString("network")]?:optString("network").replaceFirstChar{it.uppercase()}

@Composable internal fun TrackEntry(app:Atlas,address:String=""){
    Surface(onClick={app.trackWallet(address)},color=Mint.copy(alpha=.09f),shape=RoundedCornerShape(17.dp)){
        Row(Modifier.fillMaxWidth().padding(15.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(13.dp)){
            Canvas(Modifier.size(25.dp)){
                val stroke=androidx.compose.ui.graphics.drawscope.Stroke(1.8.dp.toPx())
                drawRoundRect(Mint,topLeft=androidx.compose.ui.geometry.Offset(0f,size.height*.2f),size=androidx.compose.ui.geometry.Size(size.width,size.height*.7f),cornerRadius=androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()),style=stroke)
                drawLine(Mint,androidx.compose.ui.geometry.Offset(2f,size.height*.27f),androidx.compose.ui.geometry.Offset(size.width*.76f,0f),1.7.dp.toPx())
                drawCircle(Mint,2.dp.toPx(),androidx.compose.ui.geometry.Offset(size.width*.76f,size.height*.55f))
            }
            Column(Modifier.weight(1f)){
                Text("Track wallet",fontWeight=FontWeight.SemiBold,color=Mint)
                Caption(if(address.isEmpty())"Balances, trades & profit or loss" else address.shortAddress())
            }
            Text("›",fontSize=26.sp,color=Mint)
        }
    }
}

@Composable fun WalletTracker(app:Atlas){
    var address by remember{mutableStateOf(app.trackerAddress)}
    var chain by remember{mutableStateOf("eth")}
    val evm=address.startsWith("0x")
    val network=if(evm)chain else "solana"
    val valid=remember(address){publicAddress(address)}
    var list by remember { mutableStateOf(emptyList<JSONObject>()) }
    var selected by remember {mutableStateOf(app.trackerSelection)}
    var busy by remember {mutableStateOf(false)}
    var error by remember {mutableStateOf("")}
    var deleting by remember {mutableStateOf<JSONObject?>(null)}
    var refresh by remember {mutableIntStateOf(0)}
    val scope=rememberCoroutineScope()
    val focus=LocalFocusManager.current
    val scroll=rememberLazyListState()
    fun select(key:String){
        selected=key
        app.trackerSelection=key
    }
    fun change(body:JSONObject?){
        if(busy)return
        busy=true;error=""
        scope.launch {
            try {
                val result=if(body==null)request("/intelligence/wallets",JSONObject()) else request("/intelligence/watch",body)
                list=result.getJSONArray("wallets").objects()
                if(body!=null&&!body.optBoolean("active"))Widgets.walletRemoved(app.activity,body.walletKey())
                if(body?.optBoolean("active")==true){
                    select(body.ref())
                    address="";app.trackerAddress=""
                    focus.clearFocus()
                }else if(list.none{it.ref()==selected}){
                    if(selected.isNotBlank()&&body==null){
                        error="Wallet is no longer tracked"
                        select("")
                    }else select(list.firstOrNull()?.ref().orEmpty())
                }
                deleting=null
                refresh++
                scroll.scrollToItem(0)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){error=e.message?:"Unable to load wallets";deleting=null}
            finally{busy=false}
        }
    }
    LaunchedEffect(Unit){change(null)}
    val current=list.find{it.ref()==selected}
    LazyColumn(state=scroll,modifier=Modifier.fillMaxSize(),contentPadding=PaddingValues(18.dp,10.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
        item {
            OutlinedTextField(address,{address=it.trim().take(100);app.trackerAddress=address;error=""},enabled=!busy,
                label={Text("Public wallet address")},placeholder={Text("Solana or 0x address")},
                singleLine=true,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(15.dp),
                isError=address.isNotBlank()&&!valid,
                trailingIcon={if(address.isNotEmpty())TextButton({address="";app.trackerAddress=""},enabled=!busy){Text("Clear")}})
            if(address.isNotBlank()&&!valid)Text("Invalid public address",color=Coral,fontSize=13.sp)
            if(evm)Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                walletChains.forEach{(key,name)->FilterChip(selected=chain==key,onClick={chain=key},label={Text(name)},enabled=!busy)}
            }
            Spacer(Modifier.height(10.dp))
            Action(if(valid)"Track on "+(walletChains[network]?:"Solana") else "Track wallet",valid&&!busy){
                change(JSONObject().put("address",address).put("network",network).put("active",true))
            }
            if(error.isNotBlank()){
                Text(error,color=Coral)
                TextButton({change(null)},enabled=!busy){Text("Reload wallets")}
            }
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if(list.isEmpty()&&!busy&&error.isBlank())item{Caption("No tracked wallets")}
        if(list.isNotEmpty())item{
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text("Tracking · "+list.size,Modifier.weight(1f),fontWeight=FontWeight.Bold)
                TextButton({change(null)},enabled=!busy){Text("Refresh")}
            }
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                list.forEach{w->FilterChip(selected=w.ref()==selected,onClick={select(w.ref())},label={Text(w.chainName()+" · "+w.getString("address").shortAddress())})}
            }
        }
        if(current!=null)item{
            key(current.ref(),refresh){
                WalletActivity(app,current){deleting=current}
            }
        }
    }
    deleting?.let{row->
        AlertDialog(onDismissRequest={deleting=null},title={Text("Stop tracking?")},text={Text(row.chainName()+" · "+row.getString("address"))},
            confirmButton={TextButton({change(JSONObject(row.toString()).put("active",false))},enabled=!busy){Text("Stop tracking",color=Coral)}},
            dismissButton={TextButton({deleting=null}){Text("Cancel")}})
    }
}

@Composable private fun WalletActivity(app:Atlas,row:JSONObject,remove:()->Unit){
    var report by remember{mutableStateOf<JSONObject?>(null)}
    var failed by remember{mutableStateOf(false)}
    var retry by remember{mutableIntStateOf(0)}
    var trades by remember{mutableStateOf(app.tradesFirst)}
    LaunchedEffect(retry){
        failed=false
        try{report=request("/intelligence/wallet",row)}
        catch(e:CancellationException){throw e}
        catch(_:Exception){failed=true}
    }
    Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
        AtlasCard {
            Caption(row.chainName()+" · CoinGecko · Read only")
            SelectionContainer { Text(row.getString("address"),fontSize=13.sp) }
            if(failed)TextButton({retry++}){Text("Activity unavailable · Retry")}
            else if(report==null)Loading()
            report?.let{r->
                HorizontalDivider(color=Line)
                Caption(if(r.optBoolean("partial"))"Partial balance · USD" else "Wallet balance · USD")
                Heading(when{app.hideBalances->"••••";r.list("holdings").isEmpty()->"—";else->r.dailyMoney("totalUsd")})
                if(!app.hideBalances)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                    Box(Modifier.weight(1f)){Datum("Realized P&L",usd(r.optDouble("realized")))}
                    Box(Modifier.weight(1f)){Datum("Unrealized P&L",usd(r.optDouble("unrealized")))}
                }
            }
            TextButton(remove,contentPadding=PaddingValues(0.dp)){Text("Stop tracking",color=Muted,fontSize=13.sp)}
        }
        report?.let{r->
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                FilterChip(!trades,{trades=false},{Text("Holdings")})
                FilterChip(trades,{trades=true},{Text("Recent trades")})
            }
            if(trades){
                Caption("Up to 10 recent swaps · Transfers excluded")
                val uri=androidx.compose.ui.platform.LocalUriHandler.current
                val rows=r.optJSONArray("trades")?.objects().orEmpty()
                if(rows.isEmpty())Caption(if(r.optBoolean("tradesAvailable"))"No recent trades" else "Trade history unavailable")
                rows.forEach{t->
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f)){
                            Text(swapTitle(t,!app.hideBalances))
                            t.text("dex").takeIf{it.isNotBlank()}?.let{Caption(it)}
                            t.optString("time").takeIf{it.isNotBlank()}?.let{Caption(it.replace("T"," ").take(19)+" UTC")}
                            val hash=t.text("hash")
                            if(hash.matches(Regex("[A-Za-z0-9]{32,100}"))){
                                val explorer=when(row.text("network")){
                                    "solana"->"solscan.io"
                                    "base"->"basescan.org"
                                    "bsc"->"bscscan.com"
                                    "arbitrum"->"arbiscan.io"
                                    "avax"->"snowtrace.io"
                                    "optimism"->"optimistic.etherscan.io"
                                    "polygon_pos"->"polygonscan.com"
                                    "eth"->"etherscan.io"
                                    else->null
                                }
                                if(explorer!=null)TextButton({runCatching{uri.openUri("https://$explorer/tx/$hash")}.onFailure{app.message("Explorer unavailable")}},contentPadding=PaddingValues(0.dp)){
                                    Text("Transaction ↗")
                                }
                            }
                        }
                        if(!app.hideBalances)Text(t.dailyMoney("value"))
                    }
                    HorizontalDivider(color=Line)
                }
            }else{
                val holdings=r.optJSONArray("holdings")?.objects().orEmpty()
                if(holdings.isEmpty())Caption(if(r.optBoolean("balancesAvailable"))"No holdings" else "Balances unavailable")
                var shown by remember {mutableIntStateOf(15)}
                holdings.take(shown).forEach{p->
                    val asset=Asset.from(p.getJSONObject("asset"))
                    AssetLine(asset,detail=if(app.hideBalances)"••••" else decimalLabel(p.optDouble("quantity"),true),tail={if(!app.hideBalances)Text(p.dailyMoney("valueUsd"))}){app.go("asset",asset)}
                }
                if(holdings.size>shown)TextButton({shown+=15}){Text("Show more · "+(holdings.size-shown)+" remaining")}
            }
        }
    }
}
