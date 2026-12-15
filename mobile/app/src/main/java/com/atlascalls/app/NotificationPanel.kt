package com.atlascalls.app

import android.Manifest
import android.app.NotificationManager
import android.content.*
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch
import java.time.*
import java.time.format.DateTimeFormatter
import org.json.JSONObject
import org.json.JSONArray

@Composable private fun rememberChanges(c:Context,only:String?=null):Int{
    var value by remember{mutableIntStateOf(0)}
    DisposableEffect(c,only){
        val p=preferences(c)
        val listener=SharedPreferences.OnSharedPreferenceChangeListener{_,k->if(only==null||only==k)value++}
        p.registerOnSharedPreferenceChangeListener(listener)
        onDispose{p.unregisterOnSharedPreferenceChangeListener(listener)}
    }
    return value
}
@Composable internal fun rememberInbox(c:Context)=remember(rememberChanges(c,"rows")){Inbox.rows(c)}

@Composable fun AlertsScreen(app:Atlas){
    Column(Modifier.fillMaxSize()){
        TabRow(selectedTabIndex=app.alertPage,containerColor=Night,contentColor=Mint){
            listOf("Inbox","Price rules","Settings").forEachIndexed{i,title->
                Tab(selected=app.alertPage==i,onClick={app.alertPage=i},unselectedContentColor=Muted,text={Text(title,maxLines=1)})
            }
        }
        Box(Modifier.weight(1f)){
            when(app.alertPage){
                1->PriceRulesScreen(app)
                2->DeliverySettings(app)
                else->InboxList(app)
            }
        }
    }
}

@Composable private fun InboxList(app:Atlas){
    val c=LocalContext.current
    val rows=rememberInbox(c).map{it.masked(app.hideBalances)}
    var filter by remember{mutableStateOf("All")}
    var clear by remember{mutableStateOf(false)}
    val p=preferences(c)
    val revision=rememberChanges(c)
    val updated=remember(revision){p.getLong("lastComplete",0)}
    val missing=remember(revision){p.getString("missing","").orEmpty()}
    val stale=updated>0&&System.currentTimeMillis()-updated>3600000L
    LaunchedEffect(Unit){if(System.currentTimeMillis()-p.getLong("attempted",0)>60000)refreshInbox(c)}
    val visible=rows.filter{when(filter){"All"->true;"Unread"->!it.optBoolean("read");else->it.text("kind")==filter}}
    val today=LocalDate.now()
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(horizontal=16.dp,vertical=10.dp)){
        item{
            Row(verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f)){
                    val count=rows.count{!it.optBoolean("read")}
                    Text(if(count==0)"Inbox" else "$count unread",fontWeight=FontWeight.Bold,fontSize=19.sp)
                }
                if(rows.any{!it.optBoolean("read")})TextButton({Inbox.update(c)}){Text("Read all")}
                IconButton({refreshInbox(c)}){Icon(Icons.Default.Refresh,"Refresh")}
                if(rows.isNotEmpty())IconButton({clear=true}){Icon(Icons.Default.Delete,"Clear inbox",tint=Muted)}
            }
            Caption(if(updated>0)"Last full check · "+stamp(updated) else "No full check yet")
            if(missing.isNotBlank()||stale)TextButton({app.alertPage=2}){
                Text(if(missing.isNotBlank())"Unavailable · $missing" else "Checks delayed",color=Coral)
            }
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                (listOf("All","Unread")+(rows.map{it.text("kind")}+filter).distinct().filter{it in topics}).forEach{k->
                    FilterChip(filter==k,{filter=k},label={Text(topics[k]?:k)})
                }
            }
        }
        if(visible.isEmpty())item{
            Box(Modifier.fillMaxWidth().padding(vertical=56.dp),contentAlignment=Alignment.Center){
                Column(horizontalAlignment=Alignment.CenterHorizontally){
                    Caption(if(filter=="Unread")"No unread messages" else "No notifications")
                    if(rows.isEmpty())TextButton({app.alertPage=1}){Text("Price alerts")}
                }
            }
        }
        visible.groupBy{Instant.ofEpochMilli(it.optLong("at")).atZone(ZoneId.systemDefault()).toLocalDate()}.forEach{(day,group)->
            item{Text(when(day){today->"Today";today.minusDays(1)->"Yesterday";else->day.format(DateTimeFormatter.ofPattern("MMM d, yyyy"))},
                color=Muted,fontSize=13.sp,modifier=Modifier.padding(vertical=10.dp))}
            items(group,key={it.text("id")}){r->
                val read=r.optBoolean("read")
                Row(Modifier.fillMaxWidth().clickable{Inbox.open(app,r.text("id"))}.padding(vertical=12.dp)){
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(5.dp)){
                        Text((if(read)"" else "●  ")+topics[r.text("kind")]+"  ·  "+stamp(r.optLong("at")).takeLast(5),color=if(read)Muted else Mint,fontSize=12.sp)
                        Text(r.text("title"),fontWeight=if(read)FontWeight.Medium else FontWeight.Bold,color=Ink)
                        Text(r.text("body"),fontSize=14.sp,lineHeight=20.sp,color=Muted)
                    }
                    IconButton({Inbox.update(c,r.text("id"),true)}){Icon(Icons.Default.Close,"Dismiss",Modifier.size(17.dp),tint=Muted)}
                }
                HorizontalDivider(color=Line)
            }
        }
    }
    if(clear)AlertDialog(onDismissRequest={clear=false},title={Text("Clear inbox?")},
        confirmButton={TextButton({Inbox.update(c,remove=true);filter="All";clear=false}){Text("Clear",color=Coral)}},
        dismissButton={TextButton({clear=false}){Text("Cancel")}})
}

@Composable private fun Toggle(label:String,on:Boolean,change:(Boolean)->Unit){
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Text(label,Modifier.weight(1f),fontSize=15.sp)
        Switch(on,change)
    }
}
@Composable private fun SelectSetting(label:String,value:String,options:List<String>,pick:(String)->Unit){
    var open by remember{mutableStateOf(false)}
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Text(label,Modifier.weight(1f),fontSize=15.sp)
        Box{
            TextButton({open=true}){Text(value,color=if(value=="Off")Muted else Mint);Icon(Icons.Default.ArrowDropDown,null)}
            DropdownMenu(expanded=open,onDismissRequest={open=false},modifier=Modifier.heightIn(max=300.dp)){
                options.forEach{v->DropdownMenuItem(text={Text(v)},onClick={open=false;pick(v)})}
            }
        }
    }
}
@Composable private fun DeliverySettings(app:Atlas){
    val c=LocalContext.current
    val p=preferences(c)
    val revision=rememberChanges(c)
    val manager=c.getSystemService(NotificationManager::class.java)
    var pushAvailable by remember{mutableStateOf<Boolean?>(null)}
    var coverage by remember{mutableStateOf<JSONObject?>(null)}
    var reload by remember{mutableIntStateOf(0)}
    var confirm by remember{mutableStateOf(false)}
    var priorities by remember{mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    val wallet=app.wallet.address
    LaunchedEffect(reload){
        pushAvailable=attempt{request("/notifications/config").optBoolean("enabled")}
        coverage=attempt{request("/notifications/coverage")}
    }
    var allowed by remember{mutableStateOf(manager.areNotificationsEnabled())}
    LifecycleResumeEffect(Unit){allowed=manager.areNotificationsEnabled();onPauseOrDispose{}}
    fun save(edit:SharedPreferences.Editor.()->Unit){
        p.edit().apply(edit).apply()
        refreshInbox(c)
    }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ok->
        allowed=ok
        if(ok)save{putBoolean("enabled",true)}
    }
    fun system(){c.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,c.packageName))}
    val hours=(0..23).map{it.toString().padStart(2,'0')+":00"}
    var editing by remember{mutableStateOf("")}
    val enabled=remember(revision,allowed){p.getBoolean("enabled",true)&&allowed}
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
        AtlasCard{
            Toggle("Phone notifications",enabled){v->
                if(v&&!allowed){
                    if(Build.VERSION.SDK_INT>=33&&!p.getBoolean("asked",false)){
                        p.edit().putBoolean("asked",true).apply()
                        permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }else system()
                }else save{putBoolean("enabled",v)}
            }
            val linked=pushAvailable==true&&p.getBoolean("registered",false)&&p.pushOn()
            if(enabled&&pushAvailable==true){
                Toggle("Server push",p.pushOn()){value->save{putBoolean("push",value)}}
                if(p.pushOn()&&!linked)TextButton({refreshInbox(c)}){Text("Registration pending · Retry")}
            }
            Caption(if(!enabled)"Inbox only" else if(linked)"Push registered · Server checks every 5 min or longer" else "Background checks · 15 min or longer")
            p.getString("missing","")?.takeIf{it.isNotBlank()}?.let{Text("Unavailable · $it",color=Coral,fontSize=13.sp)}
            TextButton({system()}){Text("Android settings")}
        }
        Heading("Monitoring coverage")
        AtlasCard{
            fun short(a:String)=a.take(4)+"…"+a.takeLast(4)
            val data=coverage
            if(data!=null){
                val watch=data.list("watch")
                Text("Watchlist · ${watch.size} of ${data.optInt("total")}",fontWeight=FontWeight.SemiBold)
                Caption("Up to 5 listed coins · "+watch.joinToString{it.text("symbol").uppercase()}.ifEmpty{"None"})
                val wallets=data.list("wallets")
                Text("Tracked wallets · ${wallets.size} of ${data.optInt("tracked")}",fontWeight=FontWeight.SemiBold)
                Caption("Up to 4 wallets · 10 recent swaps each · Transfers excluded")
                wallets.forEach{Caption(it.text("network")+" · "+short(it.text("address")))}
                if(data.list("coins").isNotEmpty()||data.list("addresses").isNotEmpty())
                    TextButton({priorities=true}){Text("Pin monitoring priorities")}
                Text("Portfolio alerts",fontWeight=FontWeight.SemiBold)
                val solana=data.text("solana")
                Caption("Manual holdings · ${data.optInt("manual")}")
                if(solana.isNotEmpty())Caption("Solana · "+short(solana))
                data.text("evm").takeIf{it.isNotEmpty()}?.let{Caption("EVM · "+short(it))}
                if(wallet.isNotBlank()&&wallet!=solana){
                    Text("Signed-in wallet excluded",color=Coral,fontSize=13.sp)
                    TextButton({confirm=true}){Text("Include "+short(wallet))}
                }else if(solana.isBlank()&&data.text("evm").isBlank()&&data.optInt("manual")==0){
                    TextButton({app.go("portfolio")}){Text("Add holdings")}
                }
            }else Caption("Coverage unavailable")
            TextButton({reload++;refreshInbox(c)}){Text("Refresh coverage")}
        }
        Heading("Subscriptions")
        AtlasCard{
            topics.filterKeys{it!="liquidation"}.forEach{(k,label)->
                val mode=p.mode(k)
                val delivered=enabled&&manager.getNotificationChannel(when(k){"price"->"atlas_price_rules";"call"->"paper_reviews";else->"atlas_$k"})?.importance!=NotificationManager.IMPORTANCE_NONE
                val display=if(!delivered&&mode!="Off")"Inbox" else mode
                SelectSetting(label,display,if(delivered)listOf("Alert","Digest","Off") else listOf("Inbox","Off")){
                    save{putString(k,if(it=="Inbox")"Alert" else it)}
                }
                val at=p.getLong("success."+k,0)
                if(mode!="Off"&&at>0)Caption("Checked · "+stamp(at))
            }
            Caption("Liquidations · live chart only")
        }
        Heading("Schedule")
        AtlasCard{
            Toggle("Quiet hours",p.getBoolean("quiet",false)){save{putBoolean("quiet",it)}}
            @Composable fun hour(k:String,label:String,initial:Int){
                SelectSetting(label,hours[p.getInt(k,initial)],hours){save{putInt(k,hours.indexOf(it))}}
            }
            if(p.getBoolean("quiet",false)){hour("start","From",22);hour("end","Until",7)}
            hour("digestHour","Daily digest",8)
            if(p.mode("morning")!="Off")hour("morningHour","Watchlist briefing",8)
            if(p.mode("evening")!="Off")hour("eveningHour","Portfolio close",19)
            if(p.mode("calendar")!="Off")SelectSetting("Calendar lead","${p.getInt("lead",60)} min",listOf("30 min","60 min","120 min","240 min")){
                save{putInt("lead",it.substringBefore(" ").toInt())}
            }
        }
        Heading("Thresholds")
        AtlasCard{
            thresholds.forEach{(k,t)->
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Text(t.label,Modifier.weight(1f),fontSize=14.sp)
                    TextButton({editing=k}){Text(decimalLabel(p.threshold(k)))}
                }
            }
        }
    }
    if(priorities)coverage?.let{data->
        PriorityDialog(data,{priorities=false}){saved->coverage=saved;priorities=false;refreshInbox(c)}
    }
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("Include wallet balances?")},text={
        Text("Use this public address for the portfolio, alerts and widgets after disconnecting. This replaces any saved Solana balance source.")
    },confirmButton={TextButton({
        confirm=false
        scope.launch{
            val response=attempt{app.api("/portfolio/wallet",JSONObject().put("family","solana").put("address",wallet))}
            if(response?.optBoolean("ok")==true){clearPortfolioCache(c);reload++;refreshInbox(c)}else app.message("Could not include wallet")
        }
    }){Text("Include")}},dismissButton={TextButton({confirm=false}){Text("Cancel")}})
    thresholds[editing]?.let{t->
        var value by remember(editing){mutableStateOf(decimalLabel(p.threshold(editing)))}
        val valid=value.toDoubleOrNull()?.let{it in t.min..t.max}==true
        AlertDialog(onDismissRequest={editing=""},title={Text(t.label)},text={
            OutlinedTextField(value,{value=it},singleLine=true,isError=!valid,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal))
        },confirmButton={TextButton({save{putString(editing,value)};editing=""},enabled=valid){Text("Save")}},
            dismissButton={TextButton({editing=""}){Text("Cancel")}})
    }
}

@Composable private fun PriorityDialog(data:JSONObject,dismiss:()->Unit,saved:(JSONObject)->Unit){
    val coins=data.list("coins")
    val wallets=data.list("addresses")
    fun key(row:JSONObject)=row.text("network")+":"+row.text("address")
    var coinIds by remember(data){mutableStateOf(coins.filter{it.optBoolean("pinned")}.map{it.text("id")}.toSet())}
    var walletIds by remember(data){mutableStateOf(wallets.filter{it.optBoolean("pinned")}.map(::key).toSet())}
    var busy by remember{mutableStateOf(false)}
    var failed by remember{mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    AlertDialog(onDismissRequest={if(!busy)dismiss()},title={Text("Monitoring priorities")},text={
        LazyColumn(Modifier.heightIn(max=420.dp)){
            item{Caption("Pinned first, then recent additions")}
            if(coins.isNotEmpty())item{Text("Listed coins · ${coinIds.size}/5",fontWeight=FontWeight.Bold)}
            items(coins){row->
                val id=row.text("id")
                val checked=id in coinIds
                Row(verticalAlignment=Alignment.CenterVertically){
                    Checkbox(checked,{coinIds=if(it)coinIds+id else coinIds-id},enabled=!busy&&(checked||coinIds.size<5))
                    Text(row.text("symbol").uppercase()+" · "+row.text("name"))
                }
            }
            if(wallets.isNotEmpty())item{Text("Wallets · ${walletIds.size}/4",fontWeight=FontWeight.Bold)}
            items(wallets){row->
                val id=key(row)
                val checked=id in walletIds
                val address=row.text("address")
                Row(verticalAlignment=Alignment.CenterVertically){
                    Checkbox(checked,{walletIds=if(it)walletIds+id else walletIds-id},enabled=!busy&&(checked||walletIds.size<4))
                    Text(row.text("network")+" · "+address.take(6)+"…"+address.takeLast(6))
                }
            }
            if(failed)item{Text("Could not save priorities",color=Coral)}
        }
    },confirmButton={TextButton({
        busy=true
        scope.launch{
            val result=attempt{request("/notifications/priority",JSONObject().put("coins",JSONArray(coinIds.toList())).put("wallets",JSONArray(walletIds.toList())))}
            busy=false
            if(result!=null)saved(result)else failed=true
        }
    },enabled=!busy){Text("Save")}},dismissButton={TextButton(dismiss,enabled=!busy){Text("Cancel")}})
}
