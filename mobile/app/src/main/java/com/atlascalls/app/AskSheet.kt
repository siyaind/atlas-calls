package com.atlascalls.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.*
import org.json.JSONObject

@Composable internal fun AskFloat(open:()->Unit){
    Surface(onClick=open,shape=CircleShape,color=Mint,contentColor=Night,shadowElevation=6.dp){
        Row(Modifier.padding(horizontal=15.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)){
            Canvas(Modifier.size(18.dp)){
                val w=size.width
                drawCircle(Night,w*.39f,Offset(.48f*w,.44f*w),style=Stroke(1.7.dp.toPx()))
                drawLine(Night,Offset(.12f*w,.95f*w),Offset(w*.26f,w*.7f),2.dp.toPx())
                for(i in 0..2)drawCircle(Night,w*.048f,Offset(w*(.30f+i*.18f),.44f*w))
            }
            Text("Ask",fontSize=15.sp,fontWeight=FontWeight.Bold)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun AskSheet(app:Atlas,close:()->Unit){
    val session=app.discoveryState
    val initial=when(app.route){
        "call"->app.draftCallAsset?:app.asset
        "asset","intelligence"->app.asset
        else->session.subject
    }
    var subject by remember{mutableStateOf(initial)}
    val asset=subject
    var sentSubject by remember{mutableStateOf<Asset?>(null)}
    var prior by remember{mutableStateOf<RecentAsk?>(null)}
    val requester=remember{FocusRequester()}
    var input by remember{mutableStateOf("")}
    var submitted by remember{mutableStateOf("")}
    var attempt by remember{mutableIntStateOf(0)}
    val scroll=rememberLazyListState()
    fun send(q:String,previous:RecentAsk?=null){
        if(q.isBlank())return
        prior=previous
        sentSubject=if(previous==null)asset else previous.context
        if(previous!=null)subject=previous.answer.optJSONArray("rows")?.objects()?.singleOrNull()?.optJSONObject("asset")?.let{Asset.from(it)}?:previous.context
        submitted=q.trim()
        input=submitted
        attempt++
    }
    val suggestions=when{
        asset!=null->listOf("Support and resistance","Funding and open interest","Whale activity","My exposure","Buy or pass")
        app.route=="portfolio"->listOf("My portfolio exposure","My SOL exposure","Compare BTC and ETH")
        else->listOf("SOL funding and whales","BTC vs ETH","My portfolio exposure","AI coins above 10m cap")
    }
    ModalBottomSheet(onDismissRequest=close,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),containerColor=Night){
        val focus=LocalFocusManager.current
        val keyboard=androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
        val link=LocalUriHandler.current
        Column(Modifier.fillMaxWidth().fillMaxHeight(.90f).imePadding().padding(horizontal=18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Heading("Ask Atlas")
                if(asset!=null)TextButton({session.subject=null;subject=null}){Text(asset.symbol.take(10)+" ×",color=Mint,fontWeight=FontWeight.SemiBold)}
                Spacer(Modifier.weight(1f))
                TextButton(close){Text("Close")}
            }
            OutlinedTextField(input,{input=it.take(240);if(input.trim()!=submitted)submitted=""},maxLines=3,modifier=Modifier.fillMaxWidth().focusRequester(requester),
                placeholder={Text(if(asset==null)"Ask a market question" else "Ask about "+asset.symbol)},shape=RoundedCornerShape(18.dp),
                leadingIcon=if(input.isBlank())null else {{TextButton({input="";submitted="";prior=null}){Text("Clear")}}},
                keyboardOptions=KeyboardOptions(imeAction=ImeAction.Send),keyboardActions=KeyboardActions(onSend={send(input)}),
                trailingIcon={TextButton({send(input)},enabled=input.isNotBlank()){Text("Ask",fontWeight=FontWeight.Bold)}})
            LazyColumn(Modifier.fillMaxWidth().weight(1f),state=scroll,verticalArrangement=Arrangement.spacedBy(6.dp),contentPadding=PaddingValues(bottom=18.dp)){
                if(submitted.isBlank()){
                    if(session.recent.isNotEmpty())item{
                        Row(Modifier.horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                            TextButton({session.recent=emptyList()}){Text("Clear recent")}
                            session.recent.forEach{entry->
                                AssistChip(onClick={send(entry.query,entry)},label={Text(entry.query.take(50)+(entry.context?.let{" · "+it.symbol}?:""))})
                            }
                        }
                    }
                    items(suggestions){q->
                        Row(Modifier.fillMaxWidth().clickable{send(q)}.padding(vertical=11.dp),verticalAlignment=Alignment.CenterVertically){
                            Text(q,Modifier.weight(1f),fontSize=15.sp)
                            Text("↗",color=Mint)
                        }
                        HorizontalDivider(color=Line)
                    }
                }else item(key=attempt){
                    val track=Regex("""(?i)^(?:track|follow)(?:\s+(?:this|a))?(?:\s+wallet)?(?:\s+(\S+))?$""").matchEntire(submitted)
                    if(track!=null){
                        val address=track.groupValues[1]
                        if(address.isBlank()||publicAddress(address))Button({close();app.trackWallet(address)}){Text("Open wallet tracker")}
                        else Text("Enter a public wallet address.")
                    }else{
                        val body=JSONObject().put("mode","ask").put("query",submitted).put("submitted",true)
                        sentSubject?.let{body.put("contextAsset",it.json())}
                        DiscoveryResults(app,body,prior=prior,onAnswer={answer,checked->
                            if(answer.optString("intent") !in setOf("exposure","coins","pools")){
                                answer.optJSONArray("rows")?.objects()?.singleOrNull()?.optJSONObject("asset")?.let{
                                    subject=Asset.from(it);session.subject=subject
                                }
                            }
                            if(!personalQuestion(submitted)){
                                val entry=RecentAsk(submitted,sentSubject,answer,checked)
                                session.recent=(listOf(entry)+session.recent.filterNot{it.query==submitted&&it.context==sentSubject}).take(6)
                            }
                        },onNavigate=close){picked->close();app.go("asset",picked)}
                    }
                }
            }
            Text("Data by CoinGecko API",fontSize=12.sp,color=Muted,modifier=Modifier.clickable{
                runCatching{link.openUri("https://www.coingecko.com/en/api")}.onFailure{app.message("Browser unavailable")}
            }.padding(vertical=8.dp))
        }
        LaunchedEffect(Unit){requester.requestFocus()}
        LaunchedEffect(attempt){
            if(attempt>0){focus.clearFocus();keyboard?.hide()}
            scroll.scrollToItem(0)
        }
    }
}
