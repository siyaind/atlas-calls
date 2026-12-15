package com.atlascalls.app

import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private fun JSONObject.metric(key:String,suffix:String=""):String =
    optDouble(key).takeIf { it.isFinite() }?.let { String.format(Locale.US,"%.1f",it)+suffix } ?: "—"

@Composable
private fun CallerRow(p:JSONObject,account:String,busy:Boolean,detail:Boolean,
                      open:()->Unit,follow:()->Unit) {
    val wallet=p.getString("wallet")
    val rank=if (p.isNull("rank")) "Unranked" else "#"+p.getInt("rank")
    val since=DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(p.getLong("since")))
    AtlasCard(onClick=if(detail)null else open) {
        Row(verticalAlignment=Alignment.CenterVertically){
            Column(Modifier.weight(1f)) {
                Text(p.getString("name"),color=Ink,fontWeight=FontWeight.SemiBold,
                    maxLines=1,overflow=TextOverflow.Ellipsis)
                Caption(if(detail) wallet else wallet.take(5)+"…"+wallet.takeLast(4))
            }
            if(wallet!=account && account.isNotBlank()) {
                TextButton(onClick=follow,enabled=!busy) {
                    Text(if(p.getBoolean("following")) "Unfollow" else "Follow")
                }
            }
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
            Text(rank+"  ·  "+p.metric("reputation"),color=Mint,fontWeight=FontWeight.Bold)
            Caption("All calls · "+p.metric("accuracy","%")+"  ·  "+p.getInt("scored")+" scored")
        }
        val shared=p.optInt("sharedMarkets")
        if(shared>0) Caption("Shared markets · $shared")
        if(detail){
            HorizontalDivider(color=Line)
            Caption("Public since $since  ·  ${p.getInt("count")} signed")
            Caption("Downside  ${p.metric("downsidePp"," pp")}  ·  ${p.getInt("pending")} pending")
            Caption("${p.getInt("wins")} correct  ·  ${p.getInt("tied")} tied  ·  ${p.getInt("unavailable")} unpriced")
            Caption("Follow  ${p.getJSONObject("follow").metric("accuracy","%")}     Pass  ${p.getJSONObject("pass").metric("accuracy","%")}")
        }
    }
}

@Composable
internal fun PublicCallers(app:Atlas) {
    val account=app.wallet.address
    key(account) {
        val scope=rememberCoroutineScope()
        var current by remember { mutableStateOf("") }
        var mode by remember { mutableStateOf("Leaderboard") }
        var busy by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf("") }
        var data by remember { mutableStateOf<JSONObject?>(null) }
        var dialog by remember { mutableStateOf("") }
        var name by remember { mutableStateOf("") }
        val me=data?.optJSONObject("mine")
        val selected=data?.optJSONObject("selected")
        fun load(caller:String=current,mutation:String="",body:JSONObject=JSONObject()) {
            if (busy) return
            busy=true
            message=""
            scope.launch {
                try {
                    if(mutation.isNotBlank()) app.api("/community/$mutation",body)
                    val result=app.api("/community/public?caller="+enc(caller))
                    current=result.optJSONObject("selected")?.getString("wallet").orEmpty()
                    if(caller.isNotEmpty() && current.isEmpty()) message="Profile unavailable"
                    data=result
                }catch(e:CancellationException){ throw e }
                catch(e:Exception){
                    message=e.message?:"Network unavailable"
                    data=null
                    current=""
                }finally{busy=false}
            }
        }
        fun toggle(p:JSONObject) = load(mutation="follow",body=JSONObject()
            .put("caller",p.getString("wallet")).put("enabled",!p.getBoolean("following")))
        LaunchedEffect(account){load()}
        BackHandler(enabled=current.isNotBlank()&&!busy) { load("") }
        val board=data?.optJSONArray("board")?.objects().orEmpty()
        val names=board.associate { it.getString("wallet") to it.getString("name") }
        val rows=when {
            selected!=null -> selected.getJSONArray("calls").objects()
            mode=="Leaderboard" -> board
            mode=="For you" -> data?.getJSONArray("recommended")?.objects().orEmpty()
            mode=="Following" -> data?.getJSONArray("following")?.objects().orEmpty()
            else -> data?.getJSONArray("feed")?.objects().orEmpty()
        }
        key(current,mode) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding=PaddingValues(18.dp),
                verticalArrangement=Arrangement.spacedBy(12.dp)) {
                item {
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        if(selected!=null) TextButton(onClick={load("")},enabled=!busy){Text("Back")}
                        else Heading("Callers")
                        Spacer(Modifier.weight(1f))
                        if(selected==null && account.isNotBlank() && data!=null) {
                            TextButton(onClick={name=me?.getString("name").orEmpty();dialog="profile"},enabled=!busy) {
                                Text(if(me==null)"Go public" else "Edit profile")
                            }
                        }
                        TextButton(onClick={load()},enabled=!busy){Text("Refresh")}
                    }
                }
                if(message.isNotEmpty()) item { Text(message,color=Coral) }
                if(busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                if(selected!=null){
                    item { CallerRow(selected,account,busy,true,{}, {toggle(selected)}) }
                    item { Heading("Signed history") }
                }else{
                    if(account.isBlank()) item {
                        Action("Connect wallet",!busy){
                            busy=true
                            scope.launch {
                                try { app.wallet.connect() }
                                catch(e:CancellationException){throw e}
                                catch(_:Exception){message="Wallet unavailable"}
                                finally {busy=false}
                            }
                        }
                    }
                    item {
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            val tabs=if(account.isBlank())listOf("Leaderboard","Activity") else
                                listOf("Leaderboard","Activity","Following","For you")
                            tabs.forEach { tab ->
                                FilterChip(selected=mode==tab,enabled=!busy,onClick={mode=tab},label={Text(tab)})
                            }
                        }
                    }
                    if(mode=="Leaderboard") item { Caption("Rank · 1h vs SOL · SOL vs USD") }
                    if(mode=="Following") {
                        val people=board.filter{it.getBoolean("following")}
                        if(people.isNotEmpty())item {
                            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                people.forEach { p ->
                                    OutlinedButton(enabled=!busy,onClick={load(p.getString("wallet"))}) { Text(p.getString("name")) }
                                }
                            }
                        }
                    }
                }
                if(data!=null && rows.isEmpty() && !busy) item {
                    Caption(when{
                        selected!=null -> "No public calls"
                        mode=="For you" -> "No caller matches"
                        mode=="Leaderboard" -> "No public profiles"
                        else -> "No recent activity"
                    })
                    if(selected==null) {
                        TextButton(onClick={app.tab("calls")}){Text("Open my calls")}
                    }
                }
                items(rows,key={it.optString("id").ifBlank{it.getString("wallet")}}){ row ->
                    val address=row.getString("wallet")
                    if(row.has("decision")){
                        Column {
                            if(selected==null) TextButton(enabled=!busy,onClick={load(address)}) {
                                Text(names[address]?:address)
                            }
                            SignedRecord(row)
                        }
                    }else CallerRow(row,account,busy,false,{if(!busy)load(address)},{toggle(row)})
                }
            }
        }
        if(dialog.isNotEmpty()){
            val removing=dialog=="hide"
            AlertDialog(onDismissRequest={dialog=""},title={
                Text(when { removing -> "Hide profile and all public calls?"
                    me==null -> "Publish wallet and future signed calls?"
                    else -> "Public profile" })
            },text={
                if(!removing) Column {
                    OutlinedTextField(name,{name=it.take(30)},label={Text("Display name")},singleLine=true)
                    if(me!=null) TextButton(onClick={dialog="hide"}){Text("Make private",color=Coral)}
                }
            },dismissButton={ TextButton(onClick={dialog=""}){Text("Cancel")} },
            confirmButton={
                TextButton(enabled=removing||name.isNotBlank(),onClick={
                    dialog=""
                    load("", "profile",JSONObject().put("enabled",!removing).put("name",name.trim()))
                }) { Text(if(removing)"Hide" else if(me==null)"Publish" else "Save") }
            })
        }
    }
}
