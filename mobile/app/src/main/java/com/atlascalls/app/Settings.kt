package com.atlascalls.app

import android.content.*
import android.net.Uri
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.work.WorkManager
import kotlinx.coroutines.*
import org.json.JSONObject

private var themeMode by mutableStateOf("")
@Composable internal fun AtlasTheme(activity:ComponentActivity,content:@Composable ()->Unit){
    val system=isSystemInDarkTheme()
    val mode=themeMode.ifEmpty{activity.getSharedPreferences("appearance",0).getString("mode","System")!!}
    val light=mode=="Light"||mode=="System"&&!system
    if(lightPalette!=light)lightPalette=light
    SideEffect{
        val controller=WindowCompat.getInsetsController(activity.window,activity.window.decorView)
        controller.isAppearanceLightStatusBars=light
        controller.isAppearanceLightNavigationBars=light
    }
    MaterialTheme(colorScheme=AtlasColors,content=content)
}
@Composable fun SettingsScreen(app:Atlas){
    val c=app.activity
    val p=remember{c.getSharedPreferences("appearance",0)}
    val scope=rememberCoroutineScope()
    var confirm by remember{mutableStateOf(false)}
    var action by remember{mutableStateOf("")}
    var release by remember{mutableStateOf("")}
    var newer by remember{mutableStateOf(false)}
    var privacy by remember{mutableStateOf(p.getBoolean("secure",false))}
    var busy by remember{mutableStateOf(false)}
    val output=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")){uri->
        if(uri!=null)scope.launch{
            busy=true
            try{
                val data=request("/installation/export",JSONObject())
                check(data.optString("scope")=="installation")
                withContext(Dispatchers.IO){checkNotNull(c.contentResolver.openOutputStream(uri,"wt")).bufferedWriter().use{it.write(data.toString(2))}}
                action="Export saved"
            }catch(e:CancellationException){throw e}catch(_:Exception){action="Export unavailable"}finally{busy=false}
        }
    }
    fun checkUpdate(){scope.launch{
        release="Checking…"
        val res=attempt{request("/health")}
        val v=res?.text("release").orEmpty()
        fun code(s:String)=s.split(".").take(3).fold(0L){n,x->n*1000+(x.toIntOrNull()?:0)}
        newer=code(v)>code(BuildConfig.VERSION_NAME)
        release=when{v.isBlank()->"Check unavailable";newer->"Version $v available";else->"Up to date"}
    }}
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
        Heading("Appearance")
        AtlasCard{
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                for(m in listOf("System","Light","Dark")){
                    FilterChip(themeMode.ifEmpty{p.getString("mode","System")!!}==m,{
                        p.edit().putString("mode",m).apply()
                        themeMode=m
                    },{Text(m)})
                }
            }
            Caption("Default chart range")
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                var period by remember{mutableStateOf(p.getString("period","7"))}
                listOf("1" to "1D","7" to "1W","30" to "1M","90" to "3M").forEach{(d,name)->
                    FilterChip(period==d,{p.edit().putString("period",d).apply();period=d},{Text(name)})
                }
            }
        }
        Heading("Portfolio")
        AtlasCard{
            Caption("Portfolio total")
            var currency by remember{mutableStateOf(p.getString("currency","USD"))}
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                for(code in listOf("USD","INR","EUR","GBP")){
                    FilterChip(currency==code,{currency=code;p.edit().putString("currency",code).apply()},{Text(code)})
                }
            }
            Row(verticalAlignment=Alignment.CenterVertically){
                var cache by remember{mutableStateOf(p.getBoolean("cache",true))}
                Text("Save offline snapshot",Modifier.weight(1f))
                Switch(cache,{cache=it;p.edit().putBoolean("cache",it).apply();if(!it)clearPortfolioCache(c)})
            }
        }
        Heading("Account")
        AtlasCard{
            if(app.wallet.address.isNotBlank()){
                Text(app.wallet.address)
                TextButton({app.wallet.disconnect()}){Text("Disconnect wallet")}
            }else TextButton({scope.launch{try{app.wallet.connect()}catch(e:Exception){app.message(e.message?:"Connection unavailable")}}}){Text("Connect wallet")}
            TextButton({app.tab("alerts");app.alertPage=2}){Text("Notification settings")}
        }
        Heading("Privacy")
        AtlasCard{
            Row(verticalAlignment=Alignment.CenterVertically){
                Text("Hide portfolio balances",Modifier.weight(1f))
                Switch(app.hideBalances,{app.hideBalances=it;p.edit().putBoolean("hide",it).apply();scope.launch(Dispatchers.IO){Widgets.restore(c)}})
            }
            Row(verticalAlignment=Alignment.CenterVertically){
                Text("Block screenshots",Modifier.weight(1f))
                Switch(privacy,{privacy=it;p.edit().putBoolean("secure",it).apply()
                    if(it)c.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else c.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)})
            }
            TextButton({output.launch("Atlas-data.json")},enabled=!busy){Text("Export device records")}
            TextButton({confirm=true},enabled=!busy){Text("Erase device data",color=Coral)}
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(action.isNotBlank())Caption(action)
        }
        Heading("About Atlas Calls")
        AtlasCard{
            Text("Version ${BuildConfig.VERSION_NAME} · Build ${BuildConfig.VERSION_CODE}")
            Caption("Decision history, wallet monitoring, news and appearance controls")
            if(release.isNotBlank())Caption(release)
            TextButton({if(newer)runCatching{c.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://atlascalls.xyz/")))}.onFailure{app.message("Browser unavailable")} else checkUpdate()}){
                Text(if(newer)"Download update" else "Check for updates")
            }
            TextButton({runCatching{c.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://atlascalls.xyz/privacy.html")))}.onFailure{app.message("Browser unavailable")}}){Text("Privacy and data use")}
        }
    }
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("Erase this installation?")},
        text={Text("Deletes installation records, alerts, linked addresses, offline receipts, order tracking and settings. On-chain transactions are unaffected. Wallet-owned calls and public records remain. This cannot be undone.")},
        confirmButton={TextButton({
            confirm=false
            scope.launch{
                busy=true
                try{
                    check(request("/installation/erase",JSONObject().put("confirm","ERASE")).optBoolean("ok"))
                    resetInstallation(c)
                }catch(e:CancellationException){throw e}catch(_:Exception){action="Erasure could not be confirmed"}finally{busy=false}
            }
        }){Text("Erase",color=Coral)}},dismissButton={TextButton({confirm=false}){Text("Cancel")}})
}
private fun resetInstallation(c:ComponentActivity){
    val manager=c.getSystemService(android.app.ActivityManager::class.java)
    if(!manager.clearApplicationUserData())error("System could not reset this app")
}
