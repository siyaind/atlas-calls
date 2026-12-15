import { checked, validId } from './data.mjs'

export function initWhales(db){
 db.exec(`
  CREATE TABLE IF NOT EXISTS intel_whales (
    device TEXT, network TEXT, address TEXT, symbol TEXT, minimum REAL, since INTEGER,
    PRIMARY KEY(device,network,address));
  CREATE TABLE IF NOT EXISTS intel_seen (
    device TEXT, network TEXT, address TEXT, hash TEXT, at INTEGER,
    PRIMARY KEY(device,network,address,hash));
 `)
}
export const rules=ctx=>ctx.db.prepare('SELECT network,address,symbol,minimum AS minimumUsd,since FROM intel_whales WHERE device=?').all(ctx.device)
export const hasWhaleRules=ctx=>rules(ctx).length>0

export function setRule(ctx,token) {
 const {enabled,minimumUsd,asset}=ctx.body
 if(!token)ctx.fail(422,'No token contract for this asset')
 const {network,address}=token
 const key=[ctx.device,checked(network),checked(address)]
 if(enabled===true){
  if(!Number.isFinite(minimumUsd)||minimumUsd<=0||minimumUsd>1e12)ctx.fail(400,'Invalid threshold')
  const symbol=String(asset.symbol||asset.id||address).replace(/[^\p{L}0-9.-]/gu,'').slice(0,18)
  if(rules(ctx).filter(x=>x.network!==network||x.address!==address).length>=12)ctx.fail(400,'12 active whale alerts')
  ctx.db.prepare('INSERT OR REPLACE INTO intel_whales VALUES(?,?,?,?,?,?)').run(...key,symbol||network,minimumUsd,Date.now())
 }else if(enabled===false)ctx.db.prepare('DELETE FROM intel_whales WHERE device=? AND network=? AND address=?').run(...key)
 else ctx.fail(400,'Invalid rule')
 return {rules:rules(ctx)}
}

export async function tape(ctx,token,minimum){
 if(!token)return {status:'No mapped contract',trades:[]}
 const {network,address}=token
 const base='/onchain/networks/'+checked(network)
 const tokenBase=base+'/tokens/'+checked(address)
 const threshold={trade_volume_in_usd_greater_than:minimum}
 let scope='All pools',results
 try {
  results=await ctx.cg(tokenBase+'/trades',threshold,60)
 }catch(e){
  if(e.status===429)throw e
  const pools=await ctx.cg(tokenBase+'/pools',{},300)
  const first=pools?.data?.[0]?.attributes
  if(!first?.address)ctx.fail(404,'No active pool')
  results=await ctx.cg(base+'/pools/'+checked(first.address)+'/trades',{...threshold,token:address},60)
  scope=first.name||'Leading pool'
 }
 const trades=[]
 const matches=value=>value===address||(/^0x[a-f0-9]{40}$/i.test(address)&&typeof value==='string'&&value.toLowerCase()===address.toLowerCase())
 for(const {attributes:t} of results?.data||[]){
  const volume=Number(t.volume_in_usd)
  const at=Date.parse(t.block_timestamp)
  if(!Number.isFinite(volume)||volume<=minimum||!Number.isFinite(at)||!t.tx_hash||t.is_anomalous)continue
  const side=matches(t.from_token_address)?'Sell':matches(t.to_token_address)?'Buy':null
  if(!side)continue
  trades.push({at,side,volume,hash:t.tx_hash,wallet:t.tx_from_address,dex:t.pool_dex})
 }
 return {network,address,scope,trades:trades.sort((a,b)=>b.at-a.at)}
}

export async function checkWhales(ctx) {
 const notifications=[]
 const db=ctx.db
 db.prepare('DELETE FROM intel_seen WHERE at<?').run(Date.now()-8*86400000)
 await Promise.all(rules(ctx).map(async rule=>{
  const {network,address,minimumUsd,since,symbol}=rule
  let report
  try { report=await tape(ctx,rule,minimumUsd) }catch{return}
  const key=[ctx.device,network,address]
  if(db.prepare('SELECT since FROM intel_whales WHERE device=? AND network=? AND address=?').get(...key)?.since!==since)return
  const unseen=[]
  const stamp=db.prepare('INSERT OR IGNORE INTO intel_seen VALUES (?,?,?,?,?)')
  for(const t of report.trades){
   if(t.at<=Math.max(since,Date.now()-86400000)||t.at>Date.now()+60000)continue
   if(stamp.run(...key,t.hash,t.at).changes)unseen.push(t)
  }
  if(!unseen.length)return
  const top=unseen.sort((a,b)=>b.volume-a.volume)[0]
  const size=new Intl.NumberFormat('en-US',{style:'currency',currency:'USD',maximumFractionDigits:2}).format(top.volume)
  notifications.push({kind:'whale',asset:{network,address,type:'token',symbol,name:symbol},title:symbol+' · '+(unseen.length>1?unseen.length+' large swaps':'Large swap'),
    body:top.side+' · '+size+' · '+network+(top.wallet?' · '+top.wallet.slice(0,6)+'…':'')})
 }))
 return notifications
}

// Consume exchange-reported events only for the symbol on the active market page.
const streams=new Map()
export function heat(events,now=Date.now()){
 const start=Math.floor(now/300000)*300000-11*300000
 const rows=[{name:'Long',bins:Array(12).fill(0)},{name:'Short',bins:Array(12).fill(0)}]
 const valid=[]
 for(const t of events){
  const bucket=Math.floor((Number(t.T)-start)/300000)
  const value=Number(t.p)*Number(t.v)
  if(!Number.isInteger(bucket)||bucket<0||bucket>11||t.T>now+30000||!['Buy','Sell'].includes(t.S)||!(Number(t.p)>0&&value>0&&Number.isFinite(value)))continue
  rows[t.S==='Buy'?0:1].bins[bucket]+=value
  valid.push({bucket,value,price:Number(t.p)})
 }
 const levels=[]
 if(valid.length){
  const high=Math.max(...valid.map(t=>t.price)), low=Math.min(...valid.map(t=>t.price))
  const count=high===low?1:Math.min(7,valid.length)
  const step=(high-low)/count
  for(let i=0;i<count;i++)levels.push({low:low+i*step,high:low+(i+1)*step,bins:Array(12).fill(0)})
  for(const point of valid){
   const index=step===0?0:Math.min(count-1,Math.floor((point.price-low)/step))
   levels[index].bins[point.bucket]+=point.value
  }
 }
 return {start,count:valid.length,rows,levels:levels.reverse()}
}
export function liquidations(symbol){
 if(!/^[A-Z0-9]{2,32}USDT$/.test(symbol||''))return {state:'Bybit USDT contract unavailable'}
 const now=Date.now()
 let feed=streams.get(symbol)
 if(!feed){
  if(streams.size>=6)return {state:'Stream limit reached'}
  feed={events:[],state:'Connecting',last:now,observingSince:null}
  streams.set(symbol,feed)
  const socket=new WebSocket('wss://stream.bybit.com/v5/public/linear')
  const topic='allLiquidation.'+symbol
  const ticker=setInterval(()=>{
   const quiet=Date.now()-feed.last>90000
   if(quiet||socket.readyState===3){
    clearInterval(ticker)
    streams.delete(symbol)
    socket.close()
   } else if(socket.readyState===1)socket.send(JSON.stringify({op:'ping'}))
  },20000)
  ticker.unref()
  socket.onopen=()=>socket.send(JSON.stringify({op:'subscribe',args:[topic]}))
  socket.onerror=socket.onclose=()=>{feed.state='Feed interrupted'}
  socket.onmessage=e=>{
   let data
   try{data=JSON.parse(e.data)}catch{return}
   if(data.op==='subscribe'){
    feed.state=data.success?'Live':'Contract unavailable'
    if(data.success)feed.observingSince=Date.now()
   }
   if(data.topic===topic&&Array.isArray(data.data)){
    feed.events=feed.events.concat(data.data.filter(t=>t.s===symbol)).filter(t=>t.T>Date.now()-3600000).slice(-10000)
   }
  }
 }
 feed.last=now
 return {state:feed.state,symbol,observingSince:feed.observingSince,...heat(feed.events)}
}

const num=x=>x!=null&&x!==''&&Number.isFinite(Number(x))?Number(x):null
const optional=async p=>{try{return await p}catch{return null}}
export function score(metrics){
 const factors=[]
 function add(label,value,cap){
  if(!Number.isFinite(value))return
  factors.push({label,value,stress:Math.min(100,Math.round(Math.abs(value)*100/cap))})
 }
 add('Price · 24h',metrics.change,15)
 add('Max drawdown · 7d',metrics.drawdown,30)
 add('Open interest · 24h',metrics.oiChange,35)
 add('Intraday range',metrics.range,25)
 return {value:factors.length>=2?Math.round(factors.reduce((s,v)=>s+v.stress,0)/factors.length):null,factors}
}
function personal(ctx,a){
 const out={}
 const table=name=>ctx.db.prepare("SELECT name FROM sqlite_master WHERE type='table' AND name=?").get(name)
 const key=a.type==='token'?JSON.stringify([a.type,a.network,a.address]):a.type+':'+a.id
 if(table('daily_assets')){
  const row=ctx.db.prepare('SELECT watched,quantity FROM daily_assets WHERE device=? AND key=?').get(ctx.device,key)
  if(row){out.watched=Boolean(row.watched);out.units=row.quantity}
 }
 if(ctx.wallet&&table('calls')){
  const records=ctx.db.prepare('SELECT record FROM calls WHERE wallet=? ORDER BY rowid DESC LIMIT 500').all(ctx.wallet)
    .map(r=>JSON.parse(r.record)).filter(r=>r.asset.type===a.type&&(a.type==='token'?r.asset.network===a.network&&r.asset.address===a.address:r.asset.id===a.id))
  out.calls=records.length
  out.scored=records.filter(r=>typeof r.correct==='boolean').length
  out.correct=records.filter(r=>r.correct===true).length
 }
 return out
}
export async function widgetNews(ctx,a){
 if(a.type!=='coin')ctx.fail(400,'Select a listed coin')
 const news=await ctx.cg('/news',{coin_id:a.id,type:'news',per_page:8},300)
 const articles=Array.isArray(news)?news:news?.data
 if(!Array.isArray(articles))ctx.fail(503,'Headlines unavailable')
 const quotes=await optional(ctx.cg('/simple/price',{ids:a.id,vs_currencies:'usd',include_24hr_change:true},120))
 return {change:num(quotes?.[a.id]?.usd_24h_change),headlines:articles
   .filter(x=>x.title && x.type!=='guide' && /^https:\/\//i.test(x.url) && Date.parse(x.posted_at)>0)
   .map(x=>({title:x.title,source:x.source_name,url:x.url,date:x.posted_at}))}
}

export async function pulse(ctx,a,d){
 const [global,coin,chart,news]=await Promise.all([
  optional(ctx.cg('/global',{},120)),
  a.type==='coin'?optional(ctx.cg('/coins/'+a.id,{tickers:false,localization:false,community_data:false,developer_data:false},300)):
   a.type==='rwa'?optional(ctx.cg('/rwas/'+a.id,{tokenized_market_data:true},120)):
    optional(ctx.cg('/onchain/networks/'+a.network+'/tokens/'+a.address+'/pools',{},90)),
  a.type==='coin'?optional(ctx.cg('/coins/'+a.id+'/market_chart',{vs_currency:'usd',days:7},90)):
   a.type==='rwa'?optional(ctx.cg('/rwas/'+a.id+'/market_chart',{days:7},180)):null,
  a.type==='coin'?optional(ctx.cg('/news',{coin_id:a.id,type:'news',per_page:3},600)):null
 ])
 const market=coin?.market_data||coin?.tokenized_market_data
 const top=coin?.data?.[0]?.attributes
 const price=num(market?.current_price?.usd??market?.current_price??top?.token_price_usd??d.price)
 const high=num(market?.high_24h?.usd??market?.high_24h),low=num(market?.low_24h?.usd??market?.low_24h)
 let prices=(chart?.prices||chart?.tokenized_prices||[]).map(x=>num(x[1])).filter(x=>x>0)
 if(a.type==='token' && validId(top?.address)){
  const candles=await optional(ctx.cg('/onchain/networks/'+a.network+'/pools/'+top.address+'/ohlcv/hour',
    {token:a.address,limit:168,aggregate:1,currency:'usd'},300))
  const now=Date.now()/1000
  prices=(candles?.data?.attributes?.ohlcv_list||[])
   .filter(t=>t[0]>=now-7*86400 && t[0]+3600<=now && t[5]>0 && t[4]>0)
   .sort((x,y)=>x[0]-y[0]).map(t=>Number(t[4]))
 }
 let peak=0,drawdown=0
 for(const p of prices){peak=Math.max(peak,p);drawdown=Math.min(drawdown,100*(p/peak-1))}
 const change=num(market?.price_change_percentage_24h??top?.price_change_percentage?.h24??d.movement)
 const risk=score({change,drawdown:prices.length>1?drawdown:null,oiChange:d.change24,range:high>=low&&low>0?100*(high/low-1):null})
 const fear=global?.data?.fear_and_greed_index
 const own=personal(ctx,a)
 const headlines=(Array.isArray(news)?news:news?.data||[]).slice(0,3).map(x=>({title:x.title,source:x.source_name,url:x.url,date:x.posted_at})).filter(x=>x.title)
 return {personal:own,headlines,risk,price,change,asOf:Date.now(),fear:num(fear?.value),mood:fear?.sentiment,
  votes:num(coin?.sentiment_votes_up_percentage),positive:d.positive,reported:d.reported,
  exposureUsd:own.units!=null&&price!=null?price*own.units:null}
}
