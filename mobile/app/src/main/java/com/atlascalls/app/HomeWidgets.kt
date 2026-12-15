package com.atlascalls.app

import android.app.PendingIntent
import android.appwidget.*
import android.content.*
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import androidx.work.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal enum class WidgetKind(val provider:Class<out AtlasProvider>,val title:Int,val empty:String){
    News(NewsProvider::class.java,R.string.widget_news,"No recent headlines"),
    Levels(LevelsProvider::class.java,R.string.widget_levels,"No levels in range"),
    Portfolio(PortfolioProvider::class.java,R.string.widget_portfolio,"No saved holdings"),
    Moves(MovesProvider::class.java,R.string.widget_moves,"No recent swaps"),
    Events(EventsProvider::class.java,R.string.widget_events,"No upcoming events"),
    Futures(FuturesProvider::class.java,R.string.widget_futures,"No reported perpetuals"),
    Matches(MatchesProvider::class.java,R.string.widget_matches,"No matches")
}
class NewsProvider:AtlasProvider()
class LevelsProvider:AtlasProvider()
class PortfolioProvider:AtlasProvider()
class MovesProvider:AtlasProvider()
class EventsProvider:AtlasProvider()
class FuturesProvider:AtlasProvider()
class MatchesProvider:AtlasProvider()

abstract class AtlasProvider:AppWidgetProvider(){
    override fun onUpdate(context:Context,manager:AppWidgetManager,ids:IntArray){
        ids.forEach{Widgets.schedule(context,it)}
    }
    override fun onAppWidgetOptionsChanged(context:Context,manager:AppWidgetManager,id:Int,opts:Bundle){
        Widgets.draw(context,id)
    }
    override fun onDeleted(context:Context,ids:IntArray){ids.forEach{Widgets.remove(context,it)}}
    override fun onReceive(context:Context,intent:Intent){
        if(intent.action==Widgets.REFRESH){
            val id=intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,-1)
            if(Widgets.kind(context,id)?.provider==javaClass)Widgets.refresh(context,id)
        }else super.onReceive(context,intent)
    }
}

internal object Widgets{
    const val REFRESH="com.atlascalls.app.widget.REFRESH"
    const val OPEN="com.atlascalls.app.widget.OPEN"
    private val rowIds=intArrayOf(R.id.widget_row0,R.id.widget_row1,R.id.widget_row2)
    private val lines=intArrayOf(R.id.widget_line0,R.id.widget_line1,R.id.widget_line2)
    private val hints=intArrayOf(R.id.widget_hint0,R.id.widget_hint1,R.id.widget_hint2)
    private val lock=Any()
    private fun prefs(ctx:Context)=ctx.getSharedPreferences("atlas_widgets",Context.MODE_PRIVATE)
    private fun read(ctx:Context,key:String)=prefs(ctx).getString(key,null)?.let{runCatching{JSONObject(it)}.getOrNull()}
    fun config(ctx:Context,id:Int)=read(ctx,"config$id")
    fun data(ctx:Context,id:Int):JSONObject?{
        val d=read(ctx,"data$id")?:return null
        if(ctx.getSharedPreferences("appearance",0).getBoolean("hide",false)){
            when(kind(ctx,id)){
                WidgetKind.Portfolio->d.list("items").forEach{row->
                    if(row.asset()==null)row.put("title","Portfolio · ••••")
                    else row.put("hint","Holding")
                }
                WidgetKind.Moves->d.list("items").forEach{row->row.put("title",row.text("title").substringBefore(" · ")) }
                else->Unit
            }
        }
        return d
    }
    fun kind(ctx:Context,id:Int):WidgetKind?{
        if(id<=0)return null
        val provider=AppWidgetManager.getInstance(ctx).getAppWidgetInfo(id)?.provider?:return null
        return WidgetKind.entries.find{provider==ComponentName(ctx,it.provider)}
    }
    // A force stop can discard the launcher's RemoteViews without removing saved
    // widget IDs. Restore their click targets and cached rows on the next app start.
    fun restore(ctx:Context){
        val manager=AppWidgetManager.getInstance(ctx)
        for(kind in WidgetKind.entries){
            val ids=manager.getAppWidgetIds(ComponentName(ctx,kind.provider))
            for(id in ids){
                synchronized(lock){
                    if(config(ctx,id)!=null&&data(ctx,id)==null)refresh(ctx,id) else draw(ctx,id)
                }
            }
        }
    }
    fun save(ctx:Context,id:Int,config:JSONObject){
        val baseline=config.remove("baseline") as? JSONObject
        synchronized(lock){
            config.put("generation",java.util.UUID.randomUUID().toString())
            prefs(ctx).edit().putString("config$id",config.toString()).putString("data$id",baseline?.toString()).remove("failed$id").apply()
        }
        schedule(ctx,id,true,baseline==null)
    }
    fun remove(ctx:Context,id:Int){
        synchronized(lock){prefs(ctx).edit().remove("config$id").remove("data$id").remove("failed$id").apply()}
        WorkManager.getInstance(ctx).cancelAllWorkByTag("atlas.widget.$id")
    }
    fun walletRemoved(ctx:Context,key:String){
        val ids=AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx,MovesProvider::class.java))
        for(id in ids){
            val c=config(ctx,id)?:continue
            if(c.text("wallet").isBlank()||c.text("wallet")==key)save(ctx,id,c)
        }
    }
    fun schedule(ctx:Context,id:Int,replace:Boolean=false,immediate:Boolean=true){
        val c=config(ctx,id)
        if(c==null){draw(ctx,id);return}
        val work=PeriodicWorkRequestBuilder<WidgetWorker>(c.optLong("interval",30).coerceAtLeast(15),TimeUnit.MINUTES)
            .setInitialDelay(c.optLong("interval",30),TimeUnit.MINUTES)
            .setInputData(workDataOf("widget" to id)).addTag("atlas.widget.$id").build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("atlas.widget.periodic.$id",ExistingPeriodicWorkPolicy.UPDATE,work)
        if(immediate)refresh(ctx,id,replace) else draw(ctx,id)
    }
    fun refresh(ctx:Context,id:Int,replace:Boolean=false){
        draw(ctx,id,true)
        val work=OneTimeWorkRequestBuilder<WidgetWorker>().setInputData(workDataOf("widget" to id))
            .addTag("atlas.widget.$id").build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("atlas.widget.once.$id",if(replace)ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,work)
    }
    fun publish(ctx:Context,id:Int,c:JSONObject,d:JSONObject?){
        synchronized(lock){
            if(config(ctx,id)?.text("generation")!=c.text("generation"))return
            val editor=prefs(ctx).edit().putBoolean("failed$id",d==null)
            if(d!=null)editor.putString("data$id",d.toString())
            editor.apply()
        }
        draw(ctx,id)
    }
    fun failed(ctx:Context,id:Int)=prefs(ctx).getBoolean("failed$id",false)
    internal fun visible(d:JSONObject?,now:Long)=d?.list("items").orEmpty().filter{
        !it.has("event")||it.optLong("event")>now
    }
    fun draw(ctx:Context,id:Int,loading:Boolean=false){
        val kind=kind(ctx,id)?:return
        val config=config(ctx,id)
        val manager=AppWidgetManager.getInstance(ctx)
        val flags=PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val d=data(ctx,id)
        fun action(type:String,index:Int=-1):PendingIntent{
            val intent=when(type){
                "refresh"->Intent(ctx,kind.provider).setAction(REFRESH)
                "settings"->Intent(ctx,WidgetSetup::class.java)
                else->Intent(ctx,MainActivity::class.java).setAction(OPEN)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }.setData(Uri.parse("atlas-widget://$type/$id/$index"))
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,id).putExtra("index",index).putExtra("snapshot",d?.optLong("at")?:0L)
            return if(type=="refresh")PendingIntent.getBroadcast(ctx,id,intent,flags)
            else PendingIntent.getActivity(ctx,id,intent,flags)
        }
        val opts=manager.getAppWidgetOptions(id)
        val scale=ctx.resources.configuration.fontScale.coerceAtLeast(1f)
        val now=System.currentTimeMillis()
        val at=d?.optLong("at")?:0
        val stale=failed(ctx,id)||(at>0 && now-at>2*(config?.optLong("interval",30)?:30)*60000)
        val rows=visible(d,now)
        val status=listOfNotNull(when{
            loading->"Updating…"
            stale->"Stale"
            rows.isNotEmpty()->d?.text("note")
            else->null
        },if(at>0)stamp(at) else null).filter{it.isNotBlank()}
        fun layout(height:Int):RemoteViews{
            val view=RemoteViews(ctx.packageName,R.layout.atlas_widget)
            view.setTextViewText(R.id.widget_title,config?.text("label").orEmpty().ifBlank{ctx.getString(kind.title)})
            view.setOnClickPendingIntent(R.id.widget_settings,action("settings"))
            view.setOnClickPendingIntent(R.id.widget_refresh,action(if(config==null)"settings" else "refresh"))
            view.setOnClickPendingIntent(R.id.widget_root,action(if(config==null)"settings" else "open"))
            val space=(height-67)/scale
            val count=(space/if(kind==WidgetKind.News)62 else 42).toInt().coerceIn(1,3)
            val available=space/minOf(rows.size.coerceAtLeast(1),count)
            val maxLines=((available-19)/19).toInt().coerceIn(1,if(kind==WidgetKind.News)3 else 2)
            for(i in 0..2){
                val row=rows.getOrNull(i)
                val shown=i<count&&(i==0||row!=null)
                view.setViewVisibility(rowIds[i],if(shown)View.VISIBLE else View.GONE)
                if(!shown)continue
                val text=row?.text("title")?:when{
                    config==null->"Choose settings"
                    d!=null->kind.empty
                    stale->"Data unavailable"
                    else->"Updating…"
                }
                val hint=if(row!=null)absoluteEventHint(row) else d?.text("note").orEmpty()
                view.setTextViewText(lines[i],text)
                view.setInt(lines[i],"setMaxLines",maxLines)
                view.setTextViewText(hints[i],hint)
                view.setViewVisibility(hints[i],if(hint.isEmpty())View.GONE else View.VISIBLE)
                view.setOnClickPendingIntent(rowIds[i],when{
                    config==null->action("settings")
                    row==null->action("open")
                    else->action("open",d!!.list("items").indexOf(row))
                })
            }
            val credit=kind!=WidgetKind.Events
            val info=if(loading||stale)status else status.reversed()
            val footer=if(credit&&at>0)info.toMutableList().apply{add(if(stale||loading)size else 1,"CoinGecko API")} else info
            view.setTextViewText(R.id.widget_stamp,footer.joinToString(" · "))
            if(credit&&at>0)view.setOnClickPendingIntent(R.id.widget_stamp,PendingIntent.getActivity(ctx,0,
                Intent(Intent.ACTION_VIEW,Uri.parse("https://www.coingecko.com/en/api")),PendingIntent.FLAG_IMMUTABLE))
            return view
        }
        // A launcher can report both heights while the phone is upright. Let the host
        // select the right layout on rotation without another request to a provider.
        val small=opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT,120)
        val tall=opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT,small).coerceAtLeast(small)
        manager.updateAppWidget(id,if(small==tall)layout(small) else RemoteViews(layout(small),layout(tall)))
    }
}

class WidgetWorker(ctx:Context,params:WorkerParameters):CoroutineWorker(ctx,params){
    companion object{private val slots=Array(16){Mutex()}}
    override suspend fun doWork():Result{
        val id=inputData.getInt("widget",-1)
        if(id<=0)return Result.failure()
        return slots[id%slots.size].withLock{
            val ctx=applicationContext
            val kind=Widgets.kind(ctx,id)?:return@withLock Result.success()
            val config=Widgets.config(ctx,id)?:return@withLock Result.success()
            val previous=Widgets.data(ctx,id)
            val report=try{widgetFeed(kind,config,previous)}
                catch(e:CancellationException){throw e}
                catch(_:Exception){null}
            Widgets.publish(ctx,id,config,report)
            if(kind==WidgetKind.Matches&&report!=null&&previous!=null&&Widgets.config(ctx,id)?.toString()==config.toString()){
                val old=previous.list("items").map{it.text("key")}.toSet()
                Inbox.accept(ctx,report.list("items").filter{it.optLong("newAt")>0&&it.text("key") !in old}.map{
                    notice("match:"+it.text("key")+it.optLong("newAt"),"matches",it.text("title"),it.text("hint")).put("asset",it.optJSONObject("asset"))
                })
            }
            Result.success()
        }
    }
}
