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
import android.net.Uri
import android.content.Context
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@Composable fun SearchScreen(app:Atlas){
    var query by remember {mutableStateOf(app.query)}
    var hits by remember{mutableStateOf<List<Asset>>(emptyList())}
    var status by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var offset by remember {mutableIntStateOf(0)}
    var more by remember {mutableStateOf(false)}
    LaunchedEffect(query,offset){
        app.query=query
        val term=query.trim()
        if(offset==0)hits=emptyList()
        status="";more=false
        if(term.isEmpty()){busy=false;return@LaunchedEffect}
        busy=true
        delay(380)
        try{
            val result=app.api("/search?q="+enc(term)+"&offset="+offset)
            ensureActive()
            more=result.optBoolean("more")
            hits=hits+result.getJSONArray("assets").objects().map{Asset.from(it)}
            if(hits.isEmpty())status="No matches"
        }catch(e:CancellationException){throw e}catch(e:Exception){status=e.message?:"Unavailable"}
        busy=false
    }
    LazyColumn(Modifier.fillMaxSize().imePadding(),contentPadding=PaddingValues(18.dp,10.dp)){
        item{
            OutlinedTextField(query,{offset=0;query=it.take(155)},singleLine=true,placeholder={Text("Name, ticker or contract")},modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(16.dp),
                trailingIcon={IconButton({app.scan()}){ScanGlyph()}})
            Spacer(Modifier.height(12.dp))
            if(query.isBlank())Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                listOf("SOL","BTC","ETH","Gold","NVDA","BONK").forEach{v->AssistChip(onClick={query=v},label={Text(v)})}
            }

        }
        items(hits){Found(app,it)}
        item {
            if(busy) Loading() else if(status.isNotEmpty())Caption(status)
            else if(more) TextButton({offset=hits.size},Modifier.fillMaxWidth()){Text("More results")}
        }
    }
}

@Composable private fun Found(app:Atlas,a:Asset){
    val tag=when(a.type){"rwa"->"RWA";"token"->a.network;else->"Coin"}
    val info=if(a.address.isNotEmpty())a.name+" · "+a.address.take(5)+"…"+a.address.takeLast(5) else a.name
    AssetLine(a,detail=info,tail={Text(tag,color=Mint,fontSize=12.sp)}){app.go("asset",a)}
    HorizontalDivider(color=Line)
}

private suspend fun recognize(context:Context,uri:Uri,pdfInput:Boolean):String = withContext(Dispatchers.IO){
    if(pdfInput){
        val fd=requireNotNull(context.contentResolver.openFileDescriptor(uri,"r"))
        return@withContext fd.use {
            require(it.statSize<=32L*1024*1024)
            android.graphics.pdf.PdfRenderer(it).use { pdf ->
                val buffer=StringBuilder()
                for(i in 0 until minOf(pdf.pageCount,8)){
                    ensureActive()
                    pdf.openPage(i).use { page ->
                        val scale=1800f/maxOf(page.width,page.height,1)
                        val bitmap=android.graphics.Bitmap.createBitmap((page.width*scale).toInt().coerceIn(1,1800),(page.height*scale).toInt().coerceIn(1,1800),android.graphics.Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(android.graphics.Color.WHITE)
                        page.render(bitmap,null,null,android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        buffer.appendLine(readImage(InputImage.fromBitmap(bitmap,0)))
                        bitmap.recycle()
                    }
                    if(buffer.length>=12000)break
                }
                buffer.toString()
            }
        }
    }
    val options=BitmapFactory.Options().apply{inJustDecodeBounds=true}
    context.contentResolver.openInputStream(uri)?.use{ BitmapFactory.decodeStream(it,null,options) }
    require(options.outWidth>0&&options.outHeight>0&&options.outWidth.toLong()*options.outHeight<32_000_000){"Unsupported image"}
    readImage(InputImage.fromFilePath(context,uri))
}
private suspend fun readImage(image:InputImage):String {
    val reader=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    try{
        return suspendCancellableCoroutine<String>{ continuation->
            reader.process(image).addOnSuccessListener{ if(continuation.isActive)continuation.resume(it.text) }
             .addOnFailureListener{ if(continuation.isActive)continuation.resumeWithException(it) }
        }
    }finally{reader.close()}
}
@Composable fun ScanScreen(app:Atlas){
    val ctx=app.activity
    val target=remember {File(ctx.cacheDir,"captures/page.jpg").also{it.parentFile?.mkdirs()}}
    val cameraUri=remember{FileProvider.getUriForFile(ctx,"com.atlascalls.app.camera",target)}
    var counter by remember{mutableIntStateOf(0)}
    val camera=rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()){saved->
        if(saved){app.scanPdf=false;app.scanText="";app.scanUri=cameraUri;counter++}
    }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null){app.scanPdf=false;app.scanText="";app.scanUri=uri;counter++}
    }
    var showText by remember { mutableStateOf(false) }
    var entered by remember { mutableStateOf("") }
    var source by remember { mutableStateOf("") }
    var pdf by remember { mutableStateOf(false) }
    var found by remember{mutableStateOf<List<Asset>>(emptyList())}
    var state by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    LaunchedEffect(counter,app.scanUri,app.scanText,app.scanConfirmed,app.scanPdf){
        if(app.scanUri==null && app.scanText.isBlank())return@LaunchedEffect
        busy=true;state="";found=emptyList();source=""
        pdf=false
        try{
            val uri=app.scanUri
            val input=app.scanText.trim()
            val sharedLink=Regex("https://[^\\s]+").find(input)?.value
            if(uri==null&&sharedLink!=null&&!app.scanConfirmed){
                entered=sharedLink
                showText=true
                busy=false
                return@LaunchedEffect
            }
            val text=when {
                uri!=null -> {
                    pdf=app.scanPdf||ctx.contentResolver.getType(uri)=="application/pdf"
                    recognize(ctx,uri,pdf)
                }
                input.startsWith("https://") && !input.any{it.isWhitespace()} -> app.api("/article",JSONObject().put("url",input)).getString("text")
                else -> input
            }.take(12000)
            source=text
            if(text.isBlank())state="No text detected" else {
                val rows=app.api("/scan",JSONObject().put("text",text)).getJSONArray("assets")
                ensureActive()
                found=rows.objects().map{Asset.from(it)}
                state=if(found.isEmpty())"No assets found" else "Matches · "+found.size
            }
        }catch(e:CancellationException){throw e}catch(e:Exception){state=if(e is SecurityException)"Image access unavailable" else "Scan unavailable"}
        busy=false
    }
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(18.dp,10.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
        item{
            Box(Modifier.fillMaxWidth().height(178.dp).clip(RoundedCornerShape(22.dp)).background(Brush.linearGradient(listOf(Color(0xFF173C30),Panel))),contentAlignment=Alignment.Center){
                val uri=app.scanUri
                if(pdf) Heading("PDF")
                else if(source.isNotBlank() && uri==null)Text(source.take(340),color=Ink,maxLines=5,overflow=TextOverflow.Ellipsis,modifier=Modifier.padding(18.dp))
                else if(uri!=null)key(counter){
                    AsyncImage(coil.request.ImageRequest.Builder(ctx).data(uri).memoryCachePolicy(coil.request.CachePolicy.DISABLED).diskCachePolicy(coil.request.CachePolicy.DISABLED).build(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Fit)
                }else Box(Modifier.size(68.dp).background(Mint.copy(.1f),CircleShape),contentAlignment=Alignment.Center){ScanGlyph()}
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                Button({runCatching{ camera.launch(cameraUri) }.onFailure{app.message("Camera unavailable")}},modifier=Modifier.weight(1f)){Text("Camera")}
                OutlinedButton({picker.launch(arrayOf("image/*","application/pdf"))},modifier=Modifier.weight(1f),contentPadding=PaddingValues(4.dp)){Text("Files")}
                OutlinedButton({entered="";showText=true},modifier=Modifier.weight(1f)){Text("Link")}
            }
            Spacer(Modifier.height(8.dp))
            if(busy)Loading()else if(state.isNotBlank())Heading(state)
        }
        if(source.isNotBlank()&&!busy)item { key(source){ ArticleBrief(app,source) } }
        items(found){Found(app,it)}
    }
    if(showText)AlertDialog(onDismissRequest={showText=false},title={Text("Link or text")},text={
        OutlinedTextField(entered,{entered=it.take(12000)},modifier=Modifier.fillMaxWidth(),maxLines=6)
    },confirmButton={TextButton(enabled=entered.isNotBlank(),onClick={
        app.scanConfirmed=true;app.scanUri=null;app.scanText=entered.trim();counter++;showText=false
    }){Text("Scan")}},dismissButton={TextButton({showText=false}){Text("Cancel")}})
}

@Composable private fun ArticleBrief(app:Atlas, source:String){
    var open by remember{mutableStateOf(false)}
    var pending by remember{mutableStateOf(false)}
    var answer by remember{mutableStateOf("")}
    var mode by remember{mutableStateOf("")}
    var question by remember{mutableStateOf("")}
    val scope=rememberCoroutineScope()
    fun fetch(generate:Boolean){
        pending=true
        scope.launch{
            try{
                val d=app.api("/brief",JSONObject().put("text",source).put("generate",generate).put("question",question))
                mode=d.getString("mode");answer=d.getString("answer")
            }catch(e:CancellationException){throw e}catch(_:Exception){mode="Summary unavailable";answer=""}
            finally{pending=false}
        }
    }
    TextButton({open=!open;if(open&&answer.isBlank()&&!pending)fetch(false)}){Text(if(open)"Hide brief" else "Read brief")}
    if(open) AtlasCard {
        if(pending) Loading() else {Caption(mode);Text(answer)}
        OutlinedTextField(question,{question=it.take(300)},placeholder={Text("Ask about this page")},modifier=Modifier.fillMaxWidth())
        Row{
            TextButton(enabled=!pending,onClick={fetch(false)}){Text("Key passages")}
            TextButton(enabled=!pending,onClick={fetch(true)}){Text("Send to AI")}
        }
    }
}
