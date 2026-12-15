package com.atlascalls.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.URI

private data class Headline(
    val title:String,val source:String,val url:String,val published:Long,val asset:Asset
)
private data class NewsBatch(val at:Long,val stories:List<Headline>)
private data class NewsResult(val batches:List<NewsBatch>,val requested:Int,val scope:Int)

// Only public stories are cached, never a wallet, watchlist or audience.
private val newsCache=linkedMapOf<String,NewsBatch>()
private suspend fun fetchHeadlines(asset:Asset,refresh:Boolean):NewsBatch {
    newsCache[asset.id]?.let{
        if(!refresh&&System.currentTimeMillis()-it.at in 0L..299999L)return it
    }
    val body=JSONObject().put("asset",asset.json()).put("widget",true)
    val data=request("/intelligence/pulse",body)
    currentCoroutineContext().ensureActive()
    val now=System.currentTimeMillis()
    val articles=data.list("headlines").mapNotNull{story->
        val title=story.text("title").replace(Regex("""\s+""")," ").take(300)
        val url=story.text("url")
        val uri=runCatching{URI(url)}.getOrNull()?:return@mapNotNull null
        val published=readTime(story.text("date"))
        if(title.isBlank()||uri.scheme!="https"||uri.host.isNullOrBlank()||uri.userInfo!=null||
            published<=0||published>now)return@mapNotNull null
        Headline(title,story.text("source").ifBlank{uri.host},url,published,asset)
    }
    val batch=NewsBatch(now,articles)
    newsCache[asset.id]=batch
    while(newsCache.size>12)newsCache.remove(newsCache.keys.first())
    return batch
}

@Composable internal fun NewsScreen(app:Atlas){
    val open=LocalUriHandler.current
    val choices=remember{
        (listOfNotNull(app.asset.takeIf{it.type=="coin"&&it.id.isNotBlank()})+
            listOf(Solana,Asset("bitcoin","BTC","Bitcoin"),Asset("ethereum","ETH","Ethereum"))).distinctBy{it.id}
    }
    var selected by remember{mutableStateOf<Asset?>(choices.first())}
    var days by remember{mutableIntStateOf(1)}
    var retry by remember(selected){mutableIntStateOf(0)}
    var busy by remember(selected){mutableStateOf(true)}
    var failed by remember(selected){mutableStateOf(false)}
    var data by remember(selected){mutableStateOf<NewsResult?>(null)}
    LaunchedEffect(selected,retry){
        busy=true;failed=false
        try{
            val coins=selected?.let{listOf(it)}?:app.api("/watchlist?only=assets").list("assets")
                .map(Asset::from).filter{it.type=="coin"&&it.id.isNotEmpty()}.distinctBy{it.id}
            val chosen=coins.take(5)
            val loaded=coroutineScope{
                chosen.map{coin->async{attempt{fetchHeadlines(coin,retry>0)}}}.awaitAll().filterNotNull()
            }
            ensureActive()
            if(chosen.isNotEmpty()&&loaded.isEmpty())failed=true
            else data=NewsResult(loaded,chosen.size,coins.size)
        }catch(e:CancellationException){throw e}
        catch(_:Exception){failed=true}
        finally{busy=false}
    }
    val result=data
    val stories=remember(result,days){
        val now=System.currentTimeMillis()
        result?.batches.orEmpty().flatMap{it.stories}.filter{now-it.published in 0L..days*86400000L}
            .sortedByDescending{it.published}.distinctBy{it.url.substringBefore('#').substringBefore('?')}
            .distinctBy{storyKey(it.title)}
    }
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(18.dp,10.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        item{
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                choices.forEach{a->FilterChip(selected==a,{selected=a},{Text(a.symbol)})}
                FilterChip(selected==null,{selected=null},{Text("Watchlist")})
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                FilterChip(days==1,{days=1},{Text("24h")})
                FilterChip(days==7,{days=7},{Text("7 days")})
                Spacer(Modifier.weight(1f))
                TextButton({retry++},enabled=!busy){Text(if(failed)"Retry" else "Refresh")}
            }
            if(busy)Loading()
            if(failed)Text(if(result==null)"Headlines unavailable" else "Refresh failed · saved headlines",color=Coral)
            if(result!=null){
                if(result.requested==0){
                    Caption("No listed coins on your watchlist")
                    TextButton({app.search()}){Text("Find coins")}
                }else{
                    val checked=result.batches.minOf{it.at}
                    Caption("Checked · "+stamp(checked))
                    if(selected==null)Caption("Loaded "+result.batches.size+" of "+result.requested+
                        if(result.scope>5)" · first 5 of "+result.scope+" coins" else " coins")
                    if(stories.isEmpty())Caption("No recent headlines in this window")
                }
            }
        }
        items(stories,key={it.url}){story->
            Column(Modifier.fillMaxWidth().clickable{
                runCatching{open.openUri(story.url)}.onFailure{app.message("Browser unavailable")}
            }.padding(vertical=8.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
                Caption(story.asset.symbol+" · "+story.source+" · "+stamp(story.published))
                Text(story.title+" ↗",fontSize=16.sp,lineHeight=22.sp,fontWeight=FontWeight.Medium)
            }
            HorizontalDivider(color=Line)
        }
    }
}
