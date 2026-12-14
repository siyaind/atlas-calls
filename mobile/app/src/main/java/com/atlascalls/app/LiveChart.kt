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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.roundToInt

@Composable fun LiveChart(d: JSONObject, query: String) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val base = remember(d){d.optJSONArray("points").doubles()}
    val stamps = remember(d){d.optJSONArray("times")?.let { a -> List(a.length()){a.optLong(it)} }.orEmpty()}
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
                    if(item.optLong("at") >= (update?.optLong("at")?:0) && item.optDouble("price")>0) update=item
                    stale=false
                    delay(if(item.optBoolean("stream"))800L else 15000L)
                }catch(e:CancellationException){throw e}catch(_:Exception){stale=true;delay(15000)}
            }
        }
    }
    val quote=update
    val latest=quote?.optDouble("price")?:d.optDouble("price")
    val points=if(latest.isFinite()&&base.isNotEmpty())base+latest else base
    val selected=cursor in points.indices
    val price=if(selected) points[cursor] else latest
    val change=if(selected && points.first()>0)100*(price/points.first()-1) else quote?.optDouble("change")?.takeIf{it.isFinite()}?:d.optDouble("change")
    val stamp=if(selected)stamps.getOrNull(cursor)?:quote?.optLong("at") else quote?.optLong("at")
    val clock=remember {SimpleDateFormat("MMM d · HH:mm:ss", Locale.getDefault())}
    val live=!stale && quote?.optBoolean("stream")==true && System.currentTimeMillis()-quote.optLong("at")<60000
    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
        Text(usd(price),fontSize=30.sp,fontWeight=FontWeight.SemiBold,letterSpacing=(-1).sp,modifier=Modifier.weight(1f,false),maxLines=1,overflow=TextOverflow.Ellipsis)
        if(change.isFinite())Text(pct(change)+if(selected)"  range" else "  24h",color=if(change<0)Coral else Mint,fontSize=14.sp)
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
        Text(if(selected)"Selected" else if(live)"●  Live" else "Snapshot",color=if(live&&!selected)Mint else Muted,fontSize=12.sp)
        if(stamp!=null && stamp>0L) Text(clock.format(Date(stamp)),color=Muted,fontSize=12.sp)
    }
    if(points.size>1) {
        val color=if(points.first()>points.last())Coral else Mint
        Box(Modifier.fillMaxWidth().height(158.dp).pointerInput(points.size){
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
            if(selected)Canvas(Modifier.fillMaxSize()){
                val low=points.min();val high=points.max()
                val x=size.width*cursor.coerceIn(points.indices)/points.lastIndex
                val y=if(high==low)size.height/2 else (size.height*(.93-.86*(price-low)/(high-low))).toFloat()
                drawLine(Muted,Offset(x,0f),Offset(x,size.height),1.dp.toPx())
                drawCircle(Night,7.dp.toPx(),Offset(x,y))
                drawCircle(color,4.dp.toPx(),Offset(x,y))
            }
        }
    }
}
