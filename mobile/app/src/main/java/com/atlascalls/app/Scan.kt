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

@Composable fun TokenSearch(app:Atlas){
    val cache=app.discoveryState
    var query by app::query
    val restore=cache.searchKey==query.trim()&&cache.searchHits.isNotEmpty()
    var hits by remember{mutableStateOf(if(restore)cache.searchHits else emptyList())}
    var status by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var offset by remember {mutableIntStateOf(0)}
    var more by remember {mutableStateOf(restore&&cache.searchMore)}
    val scroll=remember(query){if(restore)cache.searchScroll else LazyListState().also{cache.searchScroll=it}}
    var retry by remember{mutableIntStateOf(0)}
    val question=looksLikeQuestion(query)
    LaunchedEffect(query,offset,retry){
        val term=query.trim()
        if(offset==0&&retry==0&&restore){
            hits=cache.searchHits;more=cache.searchMore;busy=false;status=""
            return@LaunchedEffect
        }
        cache.searchKey=""
        if(offset==0)hits=emptyList()
        status="";more=false
        if(term.isEmpty()||question){busy=false;return@LaunchedEffect}
        busy=true
        delay(380)
        try{
            val result=app.api("/search?q="+enc(term)+"&offset="+offset)
            ensureActive()
            more=result.optBoolean("more")
            hits=hits+result.getJSONArray("assets").objects().map{Asset.from(it)}
            cache.searchKey=term;cache.searchHits=hits;cache.searchMore=more
            if(hits.isEmpty())status="No matches"
        }catch(e:CancellationException){throw e}catch(e:Exception){status=e.message?:"Unavailable"}
        busy=false
    }
    LazyColumn(Modifier.fillMaxSize().imePadding(),state=scroll,contentPadding=PaddingValues(18.dp,10.dp)){
        item{
            OutlinedTextField(query,{offset=0;query=it.take(240)},maxLines=3,placeholder={Text("Ask or search tokens")},modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(16.dp),
                trailingIcon={IconButton({app.scan()}){ScanGlyph()}})
            Spacer(Modifier.height(12.dp))
            if(query.isBlank())Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                listOf("SOL","BTC","ETH","Gold","NVDA","BONK").forEach{v->AssistChip(onClick={query=v},label={Text(v)})}
            }

        }
        if(question)item { DiscoveryResults(app,JSONObject().put("mode","ask").put("query",query.trim())) }
        if(publicAddress(query.trim())) item { TrackEntry(app,query.trim()) }
        items(hits){Found(app,it)}
        item {
            if(busy) Loading() else if(status.isNotEmpty()){
                Caption(status)
                if(status!="No matches")TextButton({retry++}){Text("Retry")}
            }
            else if(more) TextButton({offset=hits.size},Modifier.fillMaxWidth()){Text("More results")}
        }
    }
}

@Composable private fun Found(app:Atlas,a:Asset){
    val tag=when{
        a.type=="rwa"->"RWA"
        a.type=="token"->a.network
        a.id in setOf("solana","bitcoin","ethereum") -> "Native"
        a.name.contains("bridged",true)->"Bridged"
        a.name.contains("wrapped",true)->"Wrapped"
        else->"Coin"
    }
    val info=if(a.address.isNotEmpty())a.address.take(5)+"…"+a.address.takeLast(5)+" · "+a.name else listOf(a.name,a.id).filter{it.isNotBlank()}.distinctBy{it.lowercase()}.joinToString(" · ")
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
internal data class ScanResult(val source:String,val found:List<Asset>,val ambiguous:Set<String>,val status:String)

@Composable fun ScanScreen(app:Atlas){
    val ctx=app.activity
    val target=remember {File(ctx.cacheDir,"captures/page.jpg").also{it.parentFile?.mkdirs()}}
    val cameraUri=remember{FileProvider.getUriForFile(ctx,"com.atlascalls.app.camera",target)}
    var counter by remember{mutableIntStateOf(0)}
    val camera=rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()){saved->
        if(saved){app.discoveryState.scan=null;app.scanPdf=false;app.scanText="";app.scanUri=cameraUri;counter++}
    }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null){app.discoveryState.scan=null;app.scanPdf=false;app.scanText="";app.scanUri=uri;counter++}
    }
    var showText by remember { mutableStateOf(false) }
    var entered by remember { mutableStateOf("") }
    // Never restore upload permission. Back restores only the most recent
    // completed result, in memory for this activity.
    var approved by remember { mutableStateOf("") }
    val cached=remember { app.discoveryState.scan }
    var source by remember { mutableStateOf(cached?.source.orEmpty()) }
    var pdf by remember { mutableStateOf(false) }
    var found by remember{mutableStateOf(cached?.found.orEmpty())}
    var ambiguous by remember{mutableStateOf(cached?.ambiguous.orEmpty())}
    var state by remember{mutableStateOf(cached?.status.orEmpty())}
    var busy by remember{mutableStateOf(false)}
    LaunchedEffect(counter,app.scanUri,app.scanText,app.scanPdf){
        val input=approved
        approved=""
        if(app.scanUri==null && app.scanText.isBlank() && input.isBlank())return@LaunchedEffect
        busy=true;state="";found=emptyList();source=""
        app.discoveryState.scan=null
        ambiguous=emptySet()
        pdf=false
        try{
            val uri=app.scanUri
            if(uri!=null||input.isBlank()){
                entered=if(uri!=null){
                    pdf=app.scanPdf||ctx.contentResolver.getType(uri)=="application/pdf"
                    recognize(ctx,uri,pdf).take(12000)
                }else app.scanText.trim().take(12000)
                ensureActive()
                if(entered.isBlank())state="No text detected" else showText=true
                busy=false
                return@LaunchedEffect
            }
            val text=when {
                input.startsWith("https://") && !input.any{it.isWhitespace()} -> app.api("/article",JSONObject().put("url",input)).getString("text")
                else -> input
            }.take(12000)
            source=text
            if(text.isBlank())state="No text detected" else {
                val result=app.api("/scan",JSONObject().put("text",text))
                val rows=result.getJSONArray("assets")
                ensureActive()
                val symbols=result.optJSONArray("ambiguousSymbols") ?: JSONArray()
                ambiguous=(0 until symbols.length()).map{symbols.optString(it).uppercase()}.toSet()
                found=rows.objects().map{Asset.from(it)}
                state=if(found.isEmpty())"No assets found" else if(ambiguous.isNotEmpty())"Symbols & contracts · "+found.size else "Matches · "+found.size
            }
            app.discoveryState.scan=ScanResult(source,found,ambiguous,state)
        }catch(e:CancellationException){throw e}catch(e:Exception){state=if(e is SecurityException)"Image access unavailable" else "Scan unavailable"}
        busy=false
    }
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(18.dp,10.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
        item{
            Box(Modifier.fillMaxWidth().height(178.dp).clip(RoundedCornerShape(22.dp)).background(Brush.linearGradient(listOf(Mint.copy(.12f),Panel))),contentAlignment=Alignment.Center){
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
                OutlinedButton({entered="";showText=true},modifier=Modifier.weight(1f),enabled=!busy){Text("Paste")}
            }
            Spacer(Modifier.height(8.dp))
            if(busy)Loading()else if(state.isNotBlank())Heading(state)
        }
        if(source.isNotBlank()&&!busy)item { key(source){ ArticleBrief(app,source) } }
        items(found){asset->
            if(asset.symbol in ambiguous && asset.address.isBlank()){
                // A ticker alone does not establish the token or its logo.
                AssetLine(asset.copy(image="",id=""),detail="Multiple assets",tail={
                    Text("Compare ›",color=Mint,fontSize=12.sp)
                }){app.search();app.query=asset.symbol}
                HorizontalDivider(color=Line)
            }else Found(app,asset)
        }
    }
    fun dismissReview(){
        if(app.scanUri==cameraUri)target.delete()
        app.scanUri=null;app.scanText="";entered="";showText=false
    }
    if(showText)AlertDialog(onDismissRequest={dismissReview()},title={Text("Review before sending")},text={
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            val link=entered.trim().startsWith("https://")&&!entered.trim().any{it.isWhitespace()}
            Caption(if(link)"Atlas will open this link and scan the article." else "Only this text goes to Atlas. Remove private details first.")
            OutlinedTextField(entered,{entered=it.take(12000)},modifier=Modifier.fillMaxWidth(),maxLines=8,label={Text("Link or text")})
            Caption(entered.length.toString()+" / 12,000")
        }
    },confirmButton={TextButton(enabled=entered.isNotBlank(),onClick={
        approved=entered.trim()
        dismissReview()
        counter++
    }){Text("Send to Atlas")}},dismissButton={TextButton({dismissReview()}){Text("Cancel")}})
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
