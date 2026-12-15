import {checked,seriesFor} from './data.mjs'
import {fillImages,imageOf} from './images.mjs'
import {marketSummary} from './summary.mjs'
import {chartAnalysis} from './levels.mjs'
const opt=promise=>promise.catch(()=>null)
const asset=(a,type='coin')=>({id:a.id,symbol:String(a.symbol||a.id).toUpperCase(),name:a.name||a.id,type,image:imageOf(a)})
const text=s=>String(s??'').toLowerCase().normalize('NFKC').trim()
const mint=/^(?:[1-9A-HJ-NP-Za-km-z]{32,44}|0x[a-fA-F0-9]{40})$/
const unique=list=>{
 const seen=new Map()
 return list.filter(a=>{
  const key=[a.type,a.network,a.address,a.id].join('|')
  if(seen.has(key)){
   const prior=seen.get(key)
   if(!prior.image && a.image)prior.image=a.image
   return false
  }
  seen.set(key,a)
  return true
 })
}
async function directory(cg,ranks){
 const [c,r,top]=await Promise.all([opt(cg('/coins/list',{},3600)),opt(cg('/rwas/list',{},3600)),opt(cg('/coins/markets',{vs_currency:'usd',per_page:250},900))])
 if(ranks)top?.forEach((a,i)=>ranks.set(a.id,i))
 return unique([...(top||[]).map(x=>asset(x)),...(r||[]).map(x=>asset(x,'rwa')),...(c||[]).map(x=>asset(x))])
}
function poolAssets(result,s){
 const ids=new Set((result?.data||[]).map(x=>x.relationships?.base_token?.data?.id))
 return (result?.included||[]).filter(x=>x.type==='token'&&(ids.has(x.id)||text(x.attributes.address)===text(s))).map(x=>{
  const t=x.attributes
  return {type:'token',network:x.id.split('_')[0],address:t.address,id:t.coingecko_coin_id||'',symbol:t.symbol,name:t.name,image:imageOf(t)}
 })
}
export async function search(cg,s){
 if(!s||s.length>155)return []
 const token=mint.test(s)
 const ranks=new Map()
 const [result,pools,list]=await Promise.all([token?null:opt(cg('/search',{query:s},120)),opt(cg('/onchain/search/pools',{query:s,include:'base_token,quote_token'},120)),token?[]:directory(cg,ranks)])
 if(!result&&!pools&&!list.length)throw Object.assign(new Error('Search temporarily unavailable'),{status:503})
 if(token)return poolAssets(pools,s).filter(x=>x.address===s||(s.startsWith('0x')&&text(x.address)===text(s)))
 const query=text(s)
 const local=list.filter(x=>[x.id,x.name,x.symbol].some(n=>text(n).includes(query)))
 const score=x=>[x.symbol,x.name,x.id].some(k=>text(k)===query)
   ? (x.type==='coin'?ranks.get(x.id):undefined)??ranks.size
   : ranks.size+1
 const hits=[...(result?.coins||[]).map(a=>asset(a)),...(result?.rwas||[]).map(a=>asset(a,'rwa')), ...local]
 const sorted=unique(hits).sort((a,b)=>score(a)-score(b))
 return unique([...sorted.slice(0,12),...poolAssets(pools,s),...sorted.slice(12)])
}
const stop=new Set('us usd price market all today for you and this live now with that are the buy sell open high low from name rate volume value user news coin crypto stock day time in out is to of or a on it by as them be me i ai at new one top your more any about how what where when get best cap search tokens token assets share movers global greed fear calls atlas scan swap research risk circles markets portfolio alerts data api coingecko see volume connect real world crypto chart watchlist portfolio fund follow quotes'.split(' '))
export function matchPage(page,catalog){
 const words=page.match(/[$#]?[\p{L}\p{N}][\p{L}\p{N}.-]*/gu)?.slice(0,2500)||[]
 const hints=new Map()
 for(let i=0;i<words.length;i++){
  const raw=words[i].replace(/\.+$/,'')
  const word=text(raw.replace(/^[$#]/,''))
  if(raw.length===2 && raw===raw.toUpperCase() && words[i+1]?.startsWith(raw) && words[i+1].length>2)continue
  if(!word || /^\d+(?:\.\d+)?$/.test(word))continue
  if(raw.startsWith('$')||raw.startsWith('#'))hints.set(word,10)
  else if(!stop.has(word)&&word.length>1&&!/^\d+$/.test(word))hints.set(word,Math.max(hints.get(word)||0,raw===raw.toUpperCase()?6:2))
  for(let n=2;n<=5&&i+n<=words.length;n++){
   const phrase=text(words.slice(i,i+n).join(' ')).replace(/\.+$/,'')
   if(!phrase.split(' ').every(w=>stop.has(w)))hints.set(phrase,7)
  }
 }
 const rank=a=>{
  const name=hints.get(text(a.name))||0, symbol=hints.get(text(a.symbol))||0
  return (symbol>=6?symbol:0)+(name>0?name+2:0)
 }
 const sorted=catalog.map(a=>[a,rank(a)]).filter(x=>x[1]).sort((a,b)=>b[1]-a[1]).map(x=>x[0])
 const seen=new Set(),matches=[]
 for(const a of sorted){
  const k=text(a.symbol)
  if(!seen.has(k))matches.push(a)

  seen.add(k)
 }
 const identified=new Set(matches.filter(a=>(hints.get(text(a.symbol))||0)>=6).map(a=>text(a.name)))
 // OCR often reads a monogram printed alongside a full ticker as a second asset.
 return matches.filter(a=>{
  const k=text(a.symbol)
  if((hints.get(k)||0)<6 && identified.has(text(a.name)))return false
  return k.length!==2 || hints.get(k)===10 || (text(a.name)!==k && hints.has(text(a.name))) ||
    !matches.some(other=>text(other.symbol).length>2 && text(other.symbol).startsWith(k))
 })
}
async function scan(ctx){
 const page=String(ctx.body.text||'').slice(0,12000)
 const list=await directory(ctx.cg)
 const found=matchPage(page,list)
 const keywords=[...new Set([...(page.match(/\b(?:0x[\da-fA-F]{40}|[1-9A-HJ-NP-Za-km-z]{32,44})\b/g)||[]),...(page.match(/\$[a-zA-Z][\w-]*/g)||[]).map(t=>t.slice(1))])].slice(0,4)
 const tokens=(await Promise.all(keywords.filter(t=>mint.test(t)||!found.some(a=>text(a.symbol)===text(t))).map(t=>opt(search(ctx.cg,t))))).flatMap(x=>x||[]).filter(x=>x.type==='token')
 if(!list.length&&!tokens.length)ctx.fail(503,'Catalog unavailable')
 const assets=unique([...tokens,...found]).slice(0,120)
 const symbols=new Set(assets.map(a=>text(a.symbol)).filter(Boolean))
 const identities=new Map()
 for(const a of [...list,...tokens]){
  const symbol=text(a.symbol)
  if(!symbols.has(symbol))continue
  if(!identities.has(symbol))identities.set(symbol,new Set())
  identities.get(symbol).add(a.type==='token'?JSON.stringify([a.network,a.address]):a.type+':'+a.id)
 }
 const ambiguousSymbols=[...symbols].filter(s=>identities.get(s)?.size>1).map(s=>s.toUpperCase())
 await fillImages(ctx.cg,assets)
 return {assets,ambiguousSymbols}
}
const num=n=>n!=null&&Number.isFinite(Number(n))?Number(n):null
async function research({cg,q,fail}){
 const days=['1','7','30','90'].includes(q.days)?q.days:'1'
 if(q.type==='token'){
  const net=checked(q.network), address=checked(q.address),root='/onchain/networks/'+net
  const [t,meta,pools]=await Promise.all([cg(root+'/tokens/'+address),opt(cg(root+'/tokens/'+address+'/info')),opt(cg(root+'/tokens/'+address+'/pools'))])
  const a=t.data.attributes,m=meta?.data?.attributes,p=pools?.data?.[0]?.attributes
  const time=days==='1'?'minute':days==='7'?'hour':'day'
  const chart=p?await opt(cg(root+'/pools/'+checked(p.address)+'/ohlcv/'+time,{token:address,aggregate:days==='1'?5:1,limit:days==='1'?288:days==='7'?168:days})):null
  return {asset:{...asset(a,'token'),id:a.coingecko_coin_id||'',address,network:net,image:imageOf(a)||imageOf(m)},price:num(a.price_usd),change:num(p?.price_change_percentage?.h24),cap:num(a.market_cap_usd),fdv:num(a.fdv_usd),liquidity:num(a.total_reserve_in_usd),volume:num(a.volume_usd?.h24),supply:num(a.normalized_total_supply),points:seriesFor(chart).map(r=>r[1]),times:seriesFor(chart).map(r=>r[0]-60000),description:m?.description,score:m?.gt_score,holders:m?.holders?.count,mint:m?.mint_authority,freeze:m?.freeze_authority,developer:m?.developer_holding_percentage,pool:p?.name,poolAddress:p?.address,updated:a.last_trade_timestamp}
 }
 const id=checked(q.id)
 if(q.type==='rwa'){
  const [r,chart]=await Promise.all([cg('/rwas/'+id,{tokens:true,tokenized_market_data:true,perps_market_data:true}),opt(cg('/rwas/'+id+'/market_chart',{days},120))])
  const t=r.tokenized_market_data||{}
  return {asset:asset(r,'rwa'),price:t.current_price,change:t.price_change_percentage_24h,cap:t.market_cap,volume:t.total_volume,times:chart?.tokenized_prices?.map(r=>r[0]),points:chart?.tokenized_prices?.map(r=>r[1]),high:t.high_24h,low:t.low_24h,oi:r.perps_market_data?.open_interest_24h,updated:t.last_updated}
 }
 const [coin,chart]=await Promise.all([cg('/coins/'+id,{localization:false,tickers:false,community_data:false,developer_data:false}),opt(cg('/coins/'+id+'/market_chart',{vs_currency:'usd',days},90))])
 const m=coin.market_data||{}
 return {asset:{...asset(coin),network:coin.platforms?.solana?'solana':'',address:coin.platforms?.solana||''},price:m.current_price?.usd,change:m.price_change_percentage_24h,cap:m.market_cap?.usd,volume:m.total_volume?.usd,rank:coin.market_cap_rank,fdv:m.fully_diluted_valuation?.usd,high:m.high_24h?.usd,low:m.low_24h?.usd,ath:m.ath?.usd,supply:m.circulating_supply,times:chart?.prices?.map(r=>r[0]),points:chart?.prices?.map(r=>r[1]),description:coin.description?.en?.replace(/<[^>]*>/g,'').slice(0,1200),updated:coin.last_updated}
}
export async function handle(ctx){
 const {path,q,cg,method}=ctx
 if(method==='POST'&&path==='/scan')return scan(ctx)
 if(method!=='GET')return
 if(path==='/search'){
  const all=await search(cg,String(q.q||'').trim().replace(/^\$/,''))
  const offset=Math.max(0,Math.trunc(Number(q.offset)||0))
  const assets=all.slice(offset,offset+80)
  await fillImages(cg,assets)
  return {assets,more:all.length>offset+80}
 }
 if(path==='/research'){
  const d=await research(ctx)
  return {...d,summary:marketSummary(d),analysis:chartAnalysis(d,q.days)}
 }
 if(path==='/today'){
  const [g,coins,rwas]=await Promise.all([opt(cg('/global',{},120)),opt(cg('/coins/markets',{vs_currency:'usd',per_page:18,sparkline:true},90)),opt(cg('/rwas/markets',{per_page:5},90))])
  if(!coins&&!g&&!rwas)ctx.fail(503,'Markets unavailable')
  const m=g?.data
  return {cap:m?.total_market_cap?.usd,change:m?.market_cap_change_percentage_24h_usd,dominance:m?.market_cap_percentage?.btc,volume:m?.total_volume?.usd,fear:m?.fear_and_greed_index?.value,updated:m?.updated_at,coins:coins?.map(x=>({asset:asset(x),price:x.current_price,change:x.price_change_percentage_24h,points:x.sparkline_in_7d?.price?.slice(-24)})),rwas:rwas?.map(x=>({asset:asset(x,'rwa'),price:x.tokenized_market_data?.current_price,change:x.tokenized_market_data?.price_change_percentage_24h}))}
 }
}
