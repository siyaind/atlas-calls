package com.atlascalls.app

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import org.json.JSONObject

internal fun openWidget(app:Atlas,intent:Intent){
    val id=intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,-1)
    val kind=Widgets.kind(app.activity,id)?:return
    val d=Widgets.data(app.activity,id)
    val item=d?.list("items")?.getOrNull(intent.getIntExtra("index",-1))
    app.tab("today")
    app.widgetId=id
    app.go("widgets")
    if(item!=null&&intent.getLongExtra("snapshot",0)==d.optLong("at"))openItem(app,kind,item)
}
private fun openItem(app:Atlas,kind:WidgetKind,item:JSONObject){
    val a=item.asset()
    if(kind==WidgetKind.Moves){
        app.trackerRequest++
        app.trackerSelection=item.text("wallet")
        app.trackerAddress=""
        app.tradesFirst=true
        app.go("tracker")
    }else if(kind==WidgetKind.Portfolio&&a==null)app.go("portfolio")
    else if(kind==WidgetKind.Futures&&a!=null)app.analysis(a,"perps")
    else if(kind==WidgetKind.News||kind==WidgetKind.Events){
        val url=Uri.parse(item.text("link"))
        if(url.scheme=="https"&&!url.host.isNullOrBlank()){
            runCatching{app.activity.startActivity(Intent(Intent.ACTION_VIEW,url).addCategory(Intent.CATEGORY_BROWSABLE))}
                .onFailure{app.message("Link unavailable")}
        }else if(a!=null)app.go("asset",a)
    }else if(a!=null)app.go("asset",a)
}
@Composable internal fun WidgetShortcut(app:Atlas){
    TextButton({app.widgetId=-1;app.go("widgets")},modifier=Modifier.fillMaxWidth()){
        Text("Home screen widgets",color=Mint)
        Spacer(Modifier.weight(1f))
        Text("›",color=Mint,fontSize=20.sp)
    }
}
@Composable internal fun WidgetGallery(app:Atlas){
    val ctx=app.activity
    val manager=AppWidgetManager.getInstance(ctx)
    val id=app.widgetId
    var tick by remember{mutableIntStateOf(0)}
    DisposableEffect(app){
        val prefs=ctx.getSharedPreferences("atlas_widgets",Context.MODE_PRIVATE)
        val listener=SharedPreferences.OnSharedPreferenceChangeListener{_,_->tick++}
        val resume=LifecycleEventObserver{_,event->if(event==Lifecycle.Event.ON_RESUME)tick++}
        prefs.registerOnSharedPreferenceChangeListener(listener)
        ctx.lifecycle.addObserver(resume)
        onDispose{prefs.unregisterOnSharedPreferenceChangeListener(listener);ctx.lifecycle.removeObserver(resume)}
    }
    fun setup(widget:Int){ctx.startActivity(Intent(ctx,WidgetSetup::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,widget))}
    val kind=remember(id,tick){Widgets.kind(ctx,id)}
    val d=remember(id,tick,app.hideBalances){Widgets.data(ctx,id)}
    val config=remember(id,tick){Widgets.config(ctx,id)}
    val all=remember(tick){WidgetKind.entries.associateWith{manager.getAppWidgetIds(ComponentName(ctx,it.provider)).toList()}}
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
        if(kind!=null){
            item{
                Heading(config?.text("label").orEmpty().ifEmpty{ctx.getString(kind.title)})
                if(d!=null)Caption(stamp(d.optLong("at"))+" · "+d.text("note"))
                if(Widgets.failed(ctx,id))Text("Update unavailable",color=Coral)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                    TextButton({app.widgetId=-1}){Text("All widgets")}
                    TextButton({setup(id)}){Text("Configure")}
                    if(config!=null)TextButton({Widgets.refresh(ctx,id)}){Text("Refresh")}
                }
            }
            val rows=Widgets.visible(d,System.currentTimeMillis())
            if(rows.isEmpty()&&d!=null)item{Caption(kind.empty)}
            items(rows){row->
                AtlasCard(onClick={openItem(app,kind,row)}){
                    Text(row.text("title"),fontWeight=FontWeight.SemiBold)
                      Caption(absoluteEventHint(row))
                      if(kind==WidgetKind.Events){
                          row.text("detail").takeIf{it.isNotBlank()}?.let{Caption(it)}
                          if(row.text("link").startsWith("https://"))Caption("View source ↗")
                      }
                    if(kind==WidgetKind.News)row.asset()?.let{a->
                        TextButton({app.go("asset",a)}){Text(a.symbol+" analysis")}
                    }
                }
            }
            item{
                when(kind){
                    WidgetKind.Moves->Action("Track wallet"){app.trackWallet()}
                    WidgetKind.Levels->Action("Price alerts"){app.tab("alerts");app.alertPage=1}
                    WidgetKind.Portfolio->Action("Portfolio"){app.go("portfolio")}
                    WidgetKind.News->Action("Markets"){app.tab("markets")}
                    WidgetKind.Futures->Action("Derivatives"){app.analysis(config?.asset()?:Solana,"perps")}
                    WidgetKind.Matches->if(config!=null)Action("Megafilter"){
                        app.megafilter(config.text("mode"))
                        val f=config.optJSONObject("filters")?:JSONObject()
                        app.discoveryFilters=f.keys().asSequence().associateWith{f.getString(it)}+("sort" to config.text("sort").ifBlank{"volume"})
                        app.discoverySignals=config.optJSONObject("signals")?.toString()
                    }
                    else->Unit
                }
            }
        }else{
            items(WidgetKind.entries.toList()){k->
                AtlasCard{
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Box(Modifier.weight(1f)){Heading(ctx.getString(k.title))}
                        if(manager.isRequestPinAppWidgetSupported)TextButton({
                            val sent=runCatching{manager.requestPinAppWidget(ComponentName(ctx,k.provider),null,null)}.getOrDefault(false)
                            if(!sent)app.message("Pinning unavailable")
                        }){Text("+ Add")}
                    }
                    val desc=ctx.resources.getIdentifier("detail_"+k.name.lowercase(),"string",ctx.packageName)
                    if(desc!=0)Caption(ctx.getString(desc))
                    all[k].orEmpty().forEachIndexed{index,widget->
                        val c=Widgets.config(ctx,widget)
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                            TextButton({if(c==null)setup(widget) else app.widgetId=widget},Modifier.weight(1f)){
                                Text(c?.text("label").orEmpty().ifEmpty{if(c==null)"Choose settings" else "Widget "+(index+1)})
                            }
                            TextButton({setup(widget)}){Text("Edit")}
                        }
                    }
                }
            }
        }
    }
}
