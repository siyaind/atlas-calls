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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import coil.compose.AsyncImage
import androidx.compose.ui.platform.LocalContext
import coil.request.ImageRequest

internal var lightPalette by mutableStateOf(false)
val Ink get()=if(lightPalette)Color(0xFF132824) else Color(0xFFF2F7F6)
val Muted get()=if(lightPalette)Color(0xFF506461) else Color(0xFF9DAFAB)
val Mint get()=if(lightPalette)Color(0xFF00694F) else Color(0xFF80F1C5)
val Coral get()=if(lightPalette)Color(0xFFB33036) else Color(0xFFFF8D85)
val Panel get()=if(lightPalette)Color(0xFFEAF1EF) else Color(0xFF162022)
val Night get()=if(lightPalette)Color(0xFFFAFCFB) else Color(0xFF0B1113)
val Line get()=if(lightPalette)Color(0xFFCDDCD6) else Color(0xFF283536)
val AtlasColors get()=if(lightPalette)lightColorScheme(
 primary=Mint,onPrimary=Night,background=Night,surface=Night,onBackground=Ink,onSurface=Ink,
 secondary=Mint,secondaryContainer=Color(0xFFC9F1E2),onSecondaryContainer=Mint,
 surfaceContainer=Panel,surfaceVariant=Panel,onSurfaceVariant=Muted,outline=Color(0xFF657873),outlineVariant=Line,error=Coral)
 else darkColorScheme(
 primary=Mint,onPrimary=Night, background=Night,surface=Night, onBackground=Ink,onSurface=Ink,
 secondary=Mint, secondaryContainer=Color(0xFF214439),onSecondaryContainer=Mint,
 surfaceContainer=Panel,surfaceVariant=Panel,onSurfaceVariant=Muted,outline=Color(0xFF516461),outlineVariant=Line,error=Coral)
@Composable fun AtlasCard(modifier:Modifier=Modifier,onClick:(()->Unit)?=null,content:@Composable ColumnScope.()->Unit){
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Panel)
        .then(if(onClick!=null) Modifier.clickable(onClick=onClick) else Modifier)
        .padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp),content=content)
}
@Composable fun Heading(text:String){Text(text,color=Ink,fontSize=20.sp,letterSpacing=(-0.55).sp,fontWeight=FontWeight.Bold)}
@Composable fun Caption(text:String){Text(text,color=Muted,fontSize=13.sp,lineHeight=18.sp)}
@Composable fun Action(text:String,enabled:Boolean=true,onClick:()->Unit){
    Button(enabled=enabled,onClick=onClick,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp),shape=RoundedCornerShape(15.dp)){Text(text,fontWeight=FontWeight.Bold)}
}
@Composable fun Chart(points:List<Double>,color:Color=Mint){
    val data=points.filter { it.isFinite() }
    Canvas(Modifier.fillMaxSize()){
        if(data.size<2)return@Canvas
        val low=data.min();val high=data.max()
        val line=Path()
        data.forEachIndexed { i,v->
            val x=size.width*i/data.lastIndex
            val y=if(low==high)size.height/2 else (size.height*(.93-.86*(v-low)/(high-low))).toFloat()
            if(i==0)line.moveTo(x,y)else line.lineTo(x,y)
        }
        drawPath(line,color,style=Stroke(if(size.width>450f)2.dp.toPx() else 1.5.dp.toPx(),cap=StrokeCap.Round,join=StrokeJoin.Round))
        line.lineTo(size.width,size.height);line.lineTo(0f,size.height);line.close()
        drawPath(line,Brush.verticalGradient(listOf(color.copy(.22f),color.copy(.005f))))
    }
}
@Composable fun AssetIcon(a:Asset,size:Int=40){
    Box(Modifier.size(size.dp).clip(CircleShape).background(Mint.copy(.11f)),contentAlignment=Alignment.Center){
        val source = remember(a) { a.logoUrl() }
        var loaded by remember(source) { mutableStateOf(false) }
        if (!loaded) Text(a.symbol.ifBlank { a.name }.take(2), maxLines=1,
            fontSize=minOf(13, size / 2).sp, color=Mint, fontWeight=FontWeight.Bold)
        if (source != null) key(source) {
            val context = LocalContext.current
            var retryDirect by remember { mutableStateOf(false) }
            val request = remember(context, retryDirect) {
                val target = if (retryDirect) source else "$serviceBase/icon?url=" + enc(source)
                ImageRequest.Builder(context).data(target)
                    .memoryCacheKey("atlas-logo:$source").diskCacheKey("atlas-logo:$source").build()
            }
            AsyncImage(request, null, Modifier.fillMaxSize(),
                onSuccess = { loaded = true }, onError = { loaded = false; retryDirect = true })
        }
    }
}
@Composable fun AssetLine(a:Asset,detail:String=a.name,tail:@Composable ()->Unit={},tap:()->Unit){
    Row(Modifier.fillMaxWidth().clickable(onClick=tap).padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(11.dp)){
        AssetIcon(a)
        Column(Modifier.weight(1f)){
            Text(a.symbol.take(22),fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(detail,color=Muted,fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        tail()
    }
}
@Composable fun Loading(){Box(Modifier.fillMaxWidth().padding(28.dp),contentAlignment=Alignment.Center){CircularProgressIndicator(Modifier.size(24.dp),strokeWidth=2.dp)}}
@Composable fun Load(path:String,app:Atlas,revision:Int=0,content:@Composable (JSONObject)->Unit){
    var retry by remember { mutableIntStateOf(0) }
    var error by remember(path){mutableStateOf("")}
    var data by remember(path){mutableStateOf<JSONObject?>(null)}
    LaunchedEffect(path,retry,app.wallet.address,revision){
        error=""
        try{if(revision>0)data=null;data=app.api(path)}catch(e:CancellationException){throw e}catch(e:Exception){error=e.message?:"Unavailable"}
    }
    if(error.isNotEmpty())Column(Modifier.padding(20.dp)){Caption(error);TextButton({retry++}){Text("Retry")}}
    else data?.let{content(it)}?:Loading()
}
fun JSONArray?.doubles():List<Double> = if(this==null)emptyList()else (0 until length()).map{optDouble(it)}.filter{it.isFinite()}
