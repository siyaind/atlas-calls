package com.atlascalls.app

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Bundle
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import kotlinx.coroutines.runBlocking

@RunWith(AndroidJUnit4::class)
class HomeWidgetsTest {
    private val test=InstrumentationRegistry.getInstrumentation()
    private val ctx=test.targetContext
    private val manager=AppWidgetManager.getInstance(ctx)

    @Test fun localApiAndOfficialCalendars(){
        if(InstrumentationRegistry.getArguments().getString("widgetLive")!="true")return
        runBlocking{
            for(k in WidgetKind.entries){
                val c=JSONObject().put("scope","single").put("asset",Solana.json()).put("filters",JSONObject().put("volumeMin","1m"))
                val data=widgetFeed(k,c,null)
                val items=data.list("items")
                android.util.Log.i("WidgetCheck",k.name+" · "+items.size+" · "+data.text("note"))
                if(k in setOf(WidgetKind.Futures, WidgetKind.Matches, WidgetKind.Events))assertTrue(k.name,items.isNotEmpty())
            }
        }
    }

    @Test fun launcherProvidersAndConfigurationAreRegistered(){
        val installed=manager.installedProviders.associateBy{it.provider}
        for(kind in WidgetKind.entries){
            val info=installed.getValue(ComponentName(ctx,kind.provider))
            assertEquals(ComponentName(ctx,WidgetSetup::class.java),info.configure)
            assertEquals(R.layout.atlas_widget,info.initialLayout)
            assertEquals(0,info.updatePeriodMillis)
        }
    }

    // Dedicated emulator only. The test package hosts private IDs rather than touching the launcher layout.
    @Test fun hostRendersAllProvidersAndKeepsIndependentSnapshots(){
        if(InstrumentationRegistry.getArguments().getString("widgetHost")!="true")return
        val host=AppWidgetHost(ctx,91317)
        val ids=mutableListOf<Int>()
        try{
            val options=Bundle().apply{
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT,110)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT,224)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH,320)
            }
            for((i,kind) in (WidgetKind.entries+WidgetKind.Moves).withIndex()){
                val id=host.allocateAppWidgetId()
                ids+=id
                assertTrue("Bind on test emulator",manager.bindAppWidgetIdIfAllowed(id,ComponentName(ctx,kind.provider),options))
                assertEquals(kind,Widgets.kind(ctx,id))
                // Binding posts APPWIDGET_UPDATE asynchronously. Let the unconfigured placeholder
                // render before injecting the fixture, or the initial worker races the stale test.
                val deadline=android.os.SystemClock.uptimeMillis()+15000
                var initial=""
                while(initial!="Choose settings"&&android.os.SystemClock.uptimeMillis()<deadline){
                    test.runOnMainSync{
                        val v=host.createView(ctx,id,manager.getAppWidgetInfo(id))
                        initial=v.findViewById<TextView>(R.id.widget_line0)?.text?.toString().orEmpty()
                    }
                    if(initial!="Choose settings")android.os.SystemClock.sleep(120)
                }
                assertEquals(kind.name,"Choose settings",initial)
                val cfg=JSONObject().put("generation","g"+i).put("interval",30)
                ctx.getSharedPreferences("atlas_widgets",0).edit().putString("config"+id,cfg.toString()).commit()
                val d=snapshot(listOf(feedRow("Row "+i,"Hint"),feedRow("Another","More")),"Checked")
                Widgets.publish(ctx,id,cfg,d)
                Widgets.publish(ctx,id,cfg,null)
                assertTrue(Widgets.failed(ctx,id))
                assertEquals("Row "+i,Widgets.data(ctx,id)!!.list("items").first().getString("title"))
                if(i==0){
                    manager.updateAppWidget(id,android.widget.RemoteViews(ctx.packageName,R.layout.atlas_widget))
                    Widgets.restore(ctx)
                }
                test.runOnMainSync{
                    val view=host.createView(ctx,id,manager.getAppWidgetInfo(id))
                    assertEquals("Row "+i,view.findViewById<TextView>(R.id.widget_line0).text.toString())
                    if(ctx.resources.configuration.orientation==android.content.res.Configuration.ORIENTATION_PORTRAIT){
                        assertEquals("Another",view.findViewById<TextView>(R.id.widget_line1).text.toString())
                    }
                    val status=view.findViewById<TextView>(R.id.widget_stamp).text.toString()
                    assertTrue(kind.name+" status was "+status,status.contains("Stale"))
                }
            }
            assertEquals("Row 2",Widgets.data(ctx,ids[2])!!.list("items").first().getString("title"))
            val old=Widgets.config(ctx,ids.first())!!
            Widgets.remove(ctx,ids.first())
            Widgets.publish(ctx,ids.first(),old,snapshot(emptyList(),"Stale write"))
            assertNull(Widgets.data(ctx,ids.first()))
        }finally{
            ids.forEach{Widgets.remove(ctx,it);host.deleteAppWidgetId(it)}
            host.deleteHost()
        }
    }
}
