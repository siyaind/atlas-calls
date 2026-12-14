package com.atlascalls.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import org.json.*
import android.os.Bundle
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.semantics.*
import com.solanamobile.seekerconnect.compose.SeekerConnectDialogs

class MainActivity : ComponentActivity() {
    private lateinit var atlas:Atlas
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), navigationBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        atlas=Atlas(this)
        accept(intent)
        setContent { MaterialTheme(colorScheme=AtlasColors){ AtlasShell(atlas) } }
    }
    override fun onNewIntent(intent:Intent){super.onNewIntent(intent);accept(intent)}
    private fun accept(i:Intent){
        if(i.action==Intent.ACTION_SEND){
            if(i.type=="text/plain") atlas.scan(i.getStringExtra(Intent.EXTRA_TEXT).orEmpty().take(12000))
            else if(i.type?.startsWith("image/")==true || i.type=="application/pdf"){
                @Suppress("DEPRECATION") val uri=i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                if(uri?.scheme=="content" && uri.authority!="com.atlascalls.app.camera")atlas.scan(uri=uri,pdf=i.type=="application/pdf")
            }
        }else if(i.getStringExtra("route")=="alerts")atlas.tab("alerts")
    }
}
private val names=mapOf("today" to "Atlas Calls","asset" to "Overview","search" to "Search","scan" to "Scan to Know","intelligence" to "Intelligence","rwa" to "Real-world assets","swap" to "Smart Swap","call" to "New call","community" to "Circles","finance" to "Risk & yield")
private val tabs=listOf("today" to Icons.Default.Home,"markets" to Icons.AutoMirrored.Filled.List,"calls" to Icons.Default.Star,"portfolio" to Icons.Default.AccountBox,"alerts" to Icons.Default.Notifications)
@Composable private fun AtlasShell(app:Atlas){
    BackHandler(app.canBack){app.back()}
    val scope=rememberCoroutineScope()
    val link=LocalUriHandler.current
    var showWallet by remember{mutableStateOf(false)}
    val top=app.route
    Scaffold(containerColor=Night,topBar={
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal=10.dp).height(60.dp),verticalAlignment=Alignment.CenterVertically){
            if(app.canBack) IconButton({app.back()}){Icon(Icons.AutoMirrored.Filled.ArrowBack,"Back")}
            else Image(painterResource(R.drawable.atlas_logo),null,Modifier.padding(horizontal=6.dp).size(32.dp).clip(RoundedCornerShape(10.dp)))
            Text(names[top]?:top.replaceFirstChar{it.uppercase()},modifier=Modifier.weight(1f),fontWeight=FontWeight.Bold,fontSize=20.sp,letterSpacing=(-.6).sp,maxLines=1,overflow=TextOverflow.Ellipsis)
            if(top !in setOf("search","today"))IconButton({app.search()}){Icon(Icons.Default.Search,"Search",tint=Ink)}
            if(top !in setOf("scan","search","today","rwa","finance","intelligence","community"))IconButton({app.scan()}){ScanGlyph()}
            val address=app.wallet.address
            Surface(color=Mint.copy(.12f),shape=CircleShape,onClick={
                if(address.isNotBlank())showWallet=true
                else scope.launch{try{app.wallet.connect()}catch(e:Exception){app.message(e.message?:"Wallet unavailable")}}
            },enabled=!app.wallet.busy){
                Text(if(app.wallet.busy)"…" else if(address.isEmpty())"Connect" else address.take(3)+"…"+address.takeLast(3),fontSize=12.sp,color=Mint,fontWeight=FontWeight.Bold,modifier=Modifier.padding(horizontal=11.dp,vertical=9.dp))
            }
        }
    },bottomBar={
        Column(Modifier.fillMaxWidth().navigationBarsPadding().background(Night),horizontalAlignment=Alignment.CenterHorizontally){
            Text("Data by CoinGecko API",fontSize=10.sp,color=Muted,modifier=Modifier.clickable{link.openUri("https://www.coingecko.com/en/api")}.padding(3.dp))
            HorizontalDivider(color=Line)
            Row(Modifier.fillMaxWidth()){
                tabs.forEach{ (r,icon)->
                    val tint=if(top==r)Mint else Muted
                    Column(Modifier.weight(1f).clickable{app.tab(r)}.padding(vertical=10.dp),horizontalAlignment=Alignment.CenterHorizontally){
                        Icon(icon,null,tint=tint,modifier=Modifier.size(22.dp))
                        Text(r.replaceFirstChar{it.uppercase()},fontSize=11.sp,lineHeight=17.sp,color=tint,fontWeight=FontWeight.Medium)
                    }
                }
            }
        }
    }){insets->
        Box(Modifier.fillMaxSize().padding(insets).imePadding()){
            key(top,app.asset){
                when(top){
                    "today"->TodayScreen(app)
                    "markets"->MarketsScreen(app)
                    "calls"->CallsScreen(app)
                    "call"->CallScreen(app)
                    "portfolio"->PortfolioScreen(app)
                    "alerts"->AlertsScreen(app)
                    "swap"->SwapScreen(app)
                    "asset"->AssetScreen(app)
                    "scan"->ScanScreen(app)
                    "search"->SearchScreen(app)
                    "intelligence"->IntelligenceScreen(app)
                    "rwa"->RwaScreen(app)
                    "community"->CommunityScreen(app)
                    "finance"->FinanceScreen(app)
                }
            }
        }
    }
    if(showWallet)AlertDialog(onDismissRequest={showWallet=false},title={Text("Connected wallet")},text={Text(app.wallet.address)},confirmButton={TextButton({showWallet=false;app.wallet.disconnect()}){Text("Disconnect")}},dismissButton={TextButton({showWallet=false}){Text("Done")}})
    SeekerConnectDialogs(app.wallet.dialogs)
}
@Composable fun ScanGlyph(){
    Canvas(Modifier.size(21.dp).semantics{contentDescription="Scan to Know"}){
        val w=size.width
        for(i in listOf(0,1))for(j in listOf(0,1)){
            val corner=androidx.compose.ui.geometry.Offset(w*i,w*j)
            drawLine(Ink,corner,corner+androidx.compose.ui.geometry.Offset(w*.28f*(1-2*i),0f),2.dp.toPx())
            drawLine(Ink,corner,corner+androidx.compose.ui.geometry.Offset(0f,w*.28f*(1-2*j)),2.dp.toPx())
        }
        drawLine(Mint,androidx.compose.ui.geometry.Offset(0f,w/2),androidx.compose.ui.geometry.Offset(w,w/2),2.dp.toPx())
    }
}
