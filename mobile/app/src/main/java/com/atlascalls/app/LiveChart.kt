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

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.roundToInt

@Composable fun LiveChart(d: JSONObject, query: String, days:String="1", onZoneCross:()->Unit={}, onPrice:(Double)->Unit = {}) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val base = remember(d){d.optJSONArray("points").doubles()}
    val stamps = remember(d){d.optJSONArray("times")?.let { a -> List(a.length()){a.optLong(it)} }.orEmpty()}
    val initialStamp=remember(d){
        runCatching{java.time.Instant.parse(d.optString("updated")).toEpochMilli()}.getOrNull()
            ?:d.optLong("updated").takeIf{it>0}?.let{if(it<10_000_000_000)it*1000L else it}
    }
    var update by remember(d){ mutableStateOf<JSONObject?>(null) }
    var cursor by remember(d){ mutableIntStateOf(-1) }
    var stale by remember(d){ mutableStateOf(false) }
    LaunchedEffect(d,lifecycle){
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED){
            stale = true
            while(isActive){
                try {
                    val item=request("/ticks?"+query+"&after="+(update?.optLong("at")?:0))
                    ensureActive()
                    if(item.optLong("at") >= (update?.optLong("at")?:initialStamp?:0L) && item.optDouble("price")>0) update=item
                    stale=false
                    delay(if(item.optBoolean("stream"))800L else 15000L)
                }catch(e:CancellationException){throw e}catch(_:Exception){stale=true;delay(15000)}
            }
        }
    }
    val quote=update
    val latest=quote?.optDouble("price")?:d.optDouble("price")
    LaunchedEffect(latest){onPrice(latest)}
    val points=if(latest.isFinite()&&base.isNotEmpty())base+latest else base
    val selected=cursor in points.indices
    val price=if(selected) points[cursor] else latest
    val change=if(points.size>1&&points.first()>0)100*(price/points.first()-1) else Double.NaN
    val fullSpan=stamps.size==base.size&&stamps.size>1&&stamps.last()-stamps.first()>=(days.toIntOrNull()?:1)*86_400_000L*.90
    val period=when{
        selected->"from start"
        !fullSpan->"available range"
        days=="1"->"24h"
        else->days+"D"
    }
    val tickAt=quote?.optLong("at")?.takeIf{it>0}?:initialStamp
    val stamp=if(selected&&cursor<base.size)stamps.getOrNull(cursor) else tickAt
    val clock=remember {SimpleDateFormat("MMM d · HH:mm:ss z", Locale.getDefault())}
    val live=!stale && quote?.optBoolean("stream")==true && System.currentTimeMillis()-quote.optLong("at")<60000
    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
        Text(usd(price),fontSize=30.sp,fontWeight=FontWeight.SemiBold,letterSpacing=(-1).sp,modifier=Modifier.weight(1f,false),maxLines=1,overflow=TextOverflow.Ellipsis)
        if(change.isFinite())Text(pct(change)+"  "+period,color=if(change<0)Coral else Mint,fontSize=14.sp)
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
        Text(if(selected)"Selected" else if(live)"●  Live" else if(stale)"Last quote" else "Snapshot",color=if(live&&!selected)Mint else Muted,fontSize=12.sp)
        if(stamp!=null && stamp>0L) Text(clock.format(Date(stamp)),color=Muted,fontSize=12.sp)
    }
    val analysis=d.optJSONObject("analysis")
    val levels=listOf("support" to Mint,"resistance" to Coral).mapNotNull{(side,tint)->
        val z=analysis?.optJSONObject(side)?:return@mapNotNull null
        if(!z.optDouble("low").isFinite()||!z.optDouble("high").isFinite())return@mapNotNull null
        Triple(side,z,tint)
    }
    val zones=levels.filter{(side,z,_)->if(side=="support")latest>z.optDouble("high") else latest<z.optDouble("low")}
    val crossed=latest.isFinite()&&zones.size<levels.size
    var invalidated by remember(d){mutableStateOf(false)}
    LaunchedEffect(d,crossed){
        if(crossed&&!invalidated){
            invalidated=true
            onZoneCross()
        }
    }
    if(points.size>1) {
        val color=if(points.first()>points.last())Coral else Mint
        val low=points.min()
        val high=points.max()
        Box(Modifier.fillMaxWidth().height(148.dp).semantics{
            contentDescription="Price chart, "+period+". Started at "+usd(points.first())+
                ", low "+usd(low)+", high "+usd(high)+", latest "+usd(latest)
        }.pointerInput(points.size){
            awaitEachGesture {
                val down=awaitFirstDown(requireUnconsumed=false)
                fun pick(x:Float){cursor=(x/size.width.coerceAtLeast(1)*points.lastIndex).roundToInt().coerceIn(points.indices)}
                pick(down.position.x)
                try{
                    while(true){
                        val move=awaitPointerEvent().changes.firstOrNull{it.id==down.id}?:break
                        if(!move.pressed || move.isConsumed)break
                        pick(move.position.x)
                    }
                }finally{cursor=-1}
            }
        }){
            Chart(points,color)
            if(!invalidated&&zones.isNotEmpty())Canvas(Modifier.fillMaxSize()){
                if(high>low)for((_,z,tint) in zones){
                    fun y(p:Double)=(size.height*(.93-.86*(p-low)/(high-low))).toFloat()
                    val top=y(z.getDouble("high"))
                    val bottom=y(z.getDouble("low"))
                    drawRect(tint.copy(.13f),Offset(0f,top),androidx.compose.ui.geometry.Size(size.width,(bottom-top).coerceAtLeast(2.dp.toPx())))
                    val mid=(top+bottom)/2
                    drawLine(tint,Offset(0f,mid),Offset(size.width,mid),1.dp.toPx(),pathEffect=PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(),4.dp.toPx())))
                }
            }
            if(selected)Canvas(Modifier.fillMaxSize()){
                val x=size.width*cursor.coerceIn(points.indices)/points.lastIndex
                val y=if(high==low)size.height/2 else (size.height*(.93-.86*(price-low)/(high-low))).toFloat()
                drawLine(Muted,Offset(x,0f),Offset(x,size.height),1.dp.toPx())
                drawCircle(Night,7.dp.toPx(),Offset(x,y))
                drawCircle(color,4.dp.toPx(),Offset(x,y))
            }
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
            Caption("Low "+usd(low))
            Caption("High "+usd(high))
        }
    }
    if(!selected&&days!="1"){
        val daily=quote?.optDouble("change")?.takeIf{it.isFinite()}?:d.optDouble("change")
        if(daily.isFinite())Caption("24h change · "+pct(daily))
    }
    if(!invalidated&&zones.isNotEmpty())Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
        zones.forEach{(side,z,tint)->
            Column(Modifier.weight(1f)){
                Text((if(side=="support")"Support" else "Resistance")+" · "+z.optInt("touches")+" tests",color=tint,fontSize=12.sp)
                Text(z.optString("label"),fontWeight=FontWeight.SemiBold,fontSize=14.sp)
            }
        }
    }
}
