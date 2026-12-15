import {semantic} from './semantic.mjs'
import { checked, validId } from './data.mjs'
import { walletHoldings, EVM } from './everyday.mjs'
import { validAddress } from './swap.mjs'
import { fillImages } from './images.mjs'
import { initWhales, rules, setRule, tape, liquidations, pulse, widgetNews } from './intelligence-feeds.mjs'
import {upcomingUnlocks, walletSwaps} from './widget-data.mjs'
export { checkWhales, hasWhaleRules } from './intelligence-feeds.mjs'

export function init(db) {
  initWhales(db)
  db.exec(`
    CREATE TABLE IF NOT EXISTS intel_wallet(
      device TEXT, network TEXT, address TEXT, added INTEGER,
      PRIMARY KEY(device,network,address));
    CREATE TABLE IF NOT EXISTS intel_oi(
      asset TEXT, bucket INTEGER, interest REAL, funding REAL,
      PRIMARY KEY(asset,bucket));
  `)
}
const n = x => x == null || x === '' || !Number.isFinite(Number(x)) ? null : Number(x)
const optional = async p => { try { return await p } catch { return null } }
const compact = x => new Intl.NumberFormat('en-US',{notation:'compact',maximumFractionDigits:2}).format(x)
const delta = x => (x>0?'+':'') + x.toFixed(2) + '%'
const SOL = 'So11111111111111111111111111111111111111112'

function getAsset(ctx) {
  const a = ctx.body.asset
  if (!a || !['coin','token','rwa'].includes(a.type)) ctx.fail(400,'Invalid asset')
  if (a.type === 'token') { checked(a.address); checked(a.network) }
  else checked(a.id)
  return {type:a.type,id:validId(a.id)?a.id:'',network:a.network,address:a.address}
}

export async function derivatives(ctx,a) {
  if (!a.id) return {contracts:[],status:'No listed derivatives for this token'}
  const rwa = a.type==='rwa', filter = {[rwa?'rwa_ids':'coin_ids']:a.id}
  const [under,rows] = await Promise.all([
    optional(ctx.cg('/derivatives/underlyings',filter,90)),
    optional(ctx.cg('/derivatives',{...filter,contract_type:'perpetual',order:'open_interest_desc',per_page:250},90))
  ])
  const group = under?.find(r=>r.id===a.id && r.underlying_type===(rwa?'rwa':'coin'))
  const contracts = (rows||[]).filter(r=>r[rwa?'rwa_id':'coin_id']===a.id && r.contract_type==='perpetual')
    .map(r=>({exchange:r.exchange_id,market:r.market,symbol:r.symbol,oi:n(r.open_interest),price:n(r.price),index:n(r.index),funding:n(r.funding_rate),
      volume:n(r.volume_24h),basis:n(r.basis),last:n(r.last_traded_at)}))
    .sort((x,y)=>(y.oi??-1)-(x.oi??-1))
  const sum = key => {
    const values=contracts.map(t=>t[key]).filter(v=>v!==null)
    return values.length?values.reduce((x,y)=>x+y,0):null
  }
  const oi=n(group?.open_interest), funding=n(group?.funding_rate)
  const history=[]
  // Only persist the provider's aggregate. A varying subset of tickers can give spurious momentum.
  if(oi!==null&&ctx.path!=='/discover'&&ctx.body?.widget!==true) {
    const bucket=Math.floor(Date.now()/300000)*300000
    const key=(rwa?'rwa:':'coin:')+a.id
    ctx.db.prepare('INSERT OR REPLACE INTO intel_oi VALUES (?,?,?,?)').run(key,bucket,oi,funding)
    ctx.db.prepare('DELETE FROM intel_oi WHERE bucket < ?').run(bucket-30*86400000)
    history.push(...ctx.db.prepare('SELECT * FROM intel_oi WHERE asset=? ORDER BY bucket DESC LIMIT 288').all(key).reverse())
  }
  const rates=contracts.filter(t=>t.funding!=null)
  return {status:rows||group?'':'Market data unavailable',source:oi==null?'Reported perpetuals':'Underlying',
    interest:oi??sum('oi'),volume:n(group?.total_volume)??sum('volume'),funding,
    change1:n(group?.open_interest_change_percentage_1h),change24:n(group?.open_interest_change_percentage_24h),
    price:n(group?.current_price),movement:n(group?.price_change_percentage_24h),
    positive:rates.filter(t=>t.funding>0).length,reported:rates.length,
    count:contracts.length,truncated:rows?.length===250,contracts,history}
}

export async function contract(ctx, a) {
  if(a.type==='rwa')return null
  if(a.id==='solana' && a.type==='coin')return {network:'solana',address:SOL}
  if(validId(a.address)&&validId(a.network))return a
  const coin=await optional(ctx.cg('/coins/'+a.id,{tickers:false,localization:false,community_data:false,developer_data:false},300))
  const networks=await optional(ctx.cg('/onchain/networks',{},3600))
  const entries=Object.entries(coin?.platforms||{}).filter(([k,v])=>k&&validId(v))
  for(const [platform,address] of entries.sort(([x],[y])=>Number(y==='solana')-Number(x==='solana'))){
    const network=networks?.data?.find(t=>t.attributes?.coingecko_asset_platform_id===platform)?.id||
      ({solana:'solana',ethereum:'eth','binance-smart-chain':'bsc','polygon-pos':'polygon_pos',base:'base','arbitrum-one':'arbitrum'})[platform]
    if(validId(network))return {network,address}
  }
  return null
}

async function flows(ctx,a) {
  const token=await contract(ctx,a)
  if(!token)return {status:a.type==='rwa'?'No single issuer contract':'No mapped token contract'}
  const {address,network}=token
  const base='/onchain/networks/'+network+'/tokens/'+address+'/'
  const [h,t,info] = await Promise.all([
    optional(ctx.cg(base+'top_holders',{holders:10,include_pnl_details:true},180)),
    optional(ctx.cg(base+'top_traders',{traders:10,sort:'realized_pnl_usd_desc',include_address_label:true},180)),
    optional(ctx.cg(base+'info',{},180))
  ])
  function row(x){return {address:x.address,label:x.label||x.name||'',share:n(x.percentage),value:n(x.value),
     realized:n(x.realized_pnl_usd),unrealized:n(x.unrealized_pnl_usd),buys:n(x.total_buy_count),sells:n(x.total_sell_count)}}
  const holders=h?.data?.attributes?.holders?.map(row)||[]
  const traders=t?.data?.attributes?.traders?.map(row)||[]
  return {status:!h&&!t?'Ranked wallet data unavailable':'',network,address,holders,traders,
    holderCount:n(info?.data?.attributes?.holders?.count),
    top10:n(info?.data?.attributes?.holders?.distribution_percentage?.top_10)}
}

function saved(ctx){
  return ctx.db.prepare('SELECT address,network FROM intel_wallet WHERE device=? ORDER BY added DESC').all(ctx.device)
}
function watch(ctx) {
  const {network,address,active}=ctx.body
  if(!validId(network)||!validId(address)||typeof active!=='boolean')ctx.fail(400,'Invalid wallet')
  if(active&&((network==='solana'&&!validAddress(address))||(EVM.includes(network)&&!/^0x[0-9a-fA-F]{40}$/.test(address))))ctx.fail(400,'Invalid wallet address')
  if(active)ctx.db.prepare('INSERT OR REPLACE INTO intel_wallet VALUES (?,?,?,?)').run(ctx.device,network,address,Date.now())
  else ctx.db.prepare('DELETE FROM intel_wallet WHERE device=? AND network=? AND address=?').run(ctx.device,network,address)
  return {wallets:saved(ctx)}
}
async function wallet(ctx){
  const {address,network}=ctx.body
  if(!saved(ctx).some(x=>x.address===address&&x.network===network))ctx.fail(404,'Wallet unavailable')
  const tradeRequest=()=>ctx.cg('/onchain/networks/'+network+'/wallets/'+address+'/trades',{per_page:10},120)
  if(ctx.body.widget===true){
    // Read only the followed address's swaps. Background refresh never needs balances or P&L.
    const result=await tradeRequest()
    if(!Array.isArray(result?.data))ctx.fail(503,'Swap history unavailable')
    return {tradesAvailable:true,trades:await walletSwaps(ctx,network,[],result.data)}
  }
  const [p,t,{positions,warning}]=await Promise.all([
    optional(ctx.cg('/onchain/wallets/'+address+'/pnl',{networks:network,per_page:10},120)),
    optional(tradeRequest()),
    walletHoldings(ctx,address,[network])
  ])
  const stats=p?.data?.attributes
  const tradesAvailable=Array.isArray(t?.data), balancesAvailable=!warning||positions.length>0
  if(!stats&&!tradesAvailable&&!balancesAvailable)ctx.fail(503,'Wallet activity unavailable')
  const priced=positions.filter(x=>Number.isFinite(x.valueUsd))
  const totalUsd=priced.length?priced.reduce((sum,x)=>sum+x.valueUsd,0):!positions.length&&!warning?0:null
  const holdings=positions.sort((a,b)=>(b.valueUsd??-1)-(a.valueUsd??-1))
  await fillImages(ctx.cg,holdings.slice(0,25).map(x=>x.asset))
  return {holdings,totalUsd,balancesAvailable,tradesAvailable,partial:!!warning||priced.length!==positions.length,
    realized:n(stats?.total_realized_pnl_usd),unrealized:n(stats?.total_unrealized_pnl_usd),
    trades:await walletSwaps(ctx,network,positions,tradesAvailable?t.data:[])}
}

async function research(ctx,a){
  const [d,s,price] = await Promise.all([derivatives(ctx,a),flows(ctx,a),optional(ctx.price(a))])
  const signal=await pulse(ctx,a,d)
  const metrics={asset:a.id || a.address, spotUsd:price?.usd,spotAt:price?.at,oiUsd:d.interest,scope:d.source,
    marketFearAndGreed:signal.fear,upVotesPct:signal.votes,marketStress:signal.risk,
    headlines:signal.headlines.map(({title,date,source})=>({title,date,source})),
    changeOI24hPct:d.change24,changePrice24hPct:d.movement,positiveFunding:d.positive,
    sampledFunding:d.reported,network:s.network,top10HoldersPct:s.top10,holders:s.holderCount}
  const facts=[]
  if(price?.usd!=null) facts.push('Market price $'+price.usd+'.')
  if(d.interest!=null)facts.push(d.source+' open interest is $'+compact(d.interest)+'.')
  if(d.change24!=null)facts.push('Open interest moved '+delta(d.change24)+(d.movement!=null?' versus '+delta(d.movement)+' for price':'')+' in 24h.')
  if(d.reported)facts.push(d.positive+' of '+d.reported+' perpetual contracts reported positive funding.')
  if(s.top10!=null)facts.push('The largest ten addresses hold '+s.top10.toFixed(2)+'% on '+s.network+'.')
  if(signal.fear!=null)facts.push('Crypto Fear & Greed is '+signal.fear+'/100.')
  if(signal.risk.value!=null)facts.push('Estimated market stress is '+signal.risk.value+'/100.')
  if(signal.votes!=null)facts.push(signal.votes+'% of recorded community votes were positive.')
  if(signal.headlines.length)facts.push('Latest headline · '+signal.headlines[0].title)
  if(!facts.length)ctx.fail(503,'No market observations')
  const question=String(ctx.body.question||'').trim().slice(0,400)
  const prior=Array.isArray(ctx.body.history)?ctx.body.history.slice(-4).map(x=>({
    question:String(x?.question||'').slice(0,400),answer:String(x?.answer||'').slice(0,1200)
  })):[]
  const answer=await optional(ctx.ai('Write a concise market research brief of up to 100 words addressing the research question. Use prior turns for intent only. Use fresh metrics for all factual statements. Cite exact supplied figures and unknowns. Do not infer buying direction or causality from open interest. Plain text only, no trading recommendations.',{metrics,question,prior}))
  if(answer)return {mode:'AI research',answer,metrics,signal}
  const parts=[]
  const topic=prior.length&&/^(why|what does (that|it)|explain|tell me more|how so)/i.test(question)?prior.at(-1).question+' '+question:question
  if(/risk|stress|volatility|drawdown/i.test(topic)){
    parts.push(facts.find(x=>x.includes('market stress'))||'Risk score unavailable.')
    for(const f of signal.risk.factors)parts.push(f.label+' '+delta(f.value)+'.')
  }
  if(/sentiment|mood|votes|greed|fear/i.test(topic))parts.push(...facts.filter(x=>/Fear|votes/.test(x)))
  if(/news|headline/i.test(topic))parts.push(...(signal.headlines.length?signal.headlines.map(x=>x.title):['No headlines available.']))
  if(/\b(price|spot|worth|cost)\b/i.test(topic))parts.push(facts.find(x=>x.startsWith('Market price'))||'Spot price unavailable.')
  if(/\b(oi|open interest|leverage)\b/i.test(topic)){
    const observations=facts.filter(x=>/open interest/i.test(x))
    parts.push(...(observations.length?observations:['Open interest unavailable.']))
  }
  if(/\b(funding|perps?|perpetuals?)\b/i.test(topic))parts.push(facts.find(x=>x.includes('funding'))||'Funding data unavailable.')
  if(/\b(wallets?|whales?|holders?|concentration)\b/i.test(topic)){
    if(s.holderCount!=null)parts.push('Reported holders: '+s.holderCount+'.')
    parts.push(facts.find(x=>x.includes('addresses'))||'Holder concentration unavailable.')
  }
  if(/why|explain|what does|how so|mean/i.test(question)){
    if(/funding|perps/i.test(topic))parts.push("Positive funding means longs generally pay shorts. The count describes contracts, not the size of payments.")
    if(/risk|stress/i.test(topic))parts.push("Stress averages available indicators of unusual price moves, drawdowns and open interest changes. It is not a loss probability.")
    if(/open interest|\boi\b/i.test(topic))parts.push("Open interest measures outstanding contracts. Increases alone do not identify which side will profit.")
    if(/whales|holders/i.test(topic))parts.push("Large addresses can include exchanges and pools. Concentration does not prove common ownership.")
  }
  if(question && !parts.length && facts.length>=2){
    const selected=await semantic(topic,facts,2).catch(()=>null)
    if(selected)return {mode:'Local AI · related observations',answer:selected,metrics,signal}
  }
  return {mode:'Market snapshot',answer:(parts.length?parts:facts).join(' '),metrics,signal}
}

export async function handle(ctx){
  if(ctx.method==='GET'&&ctx.path==='/intelligence/unlocks')return upcomingUnlocks(ctx)
  if(ctx.method==='GET'&&ctx.path==='/intelligence/whale-rules')return {rules:rules(ctx)}
  if(ctx.method!=='POST')return
  switch(ctx.path){
    case '/intelligence/whale-rule':return setRule(ctx,await contract(ctx,getAsset(ctx)))
    case '/intelligence/whales': {
      const token=await contract(ctx,getAsset(ctx))
      const rule=token&&rules(ctx).find(x=>x.network===token.network&&x.address===token.address)
      const report=token&&await optional(tape(ctx,token,rule?.minimumUsd??10000))
      return {...token,...report,rule,available:!!report,rules:rules(ctx)}
    }
    case '/intelligence/pulse': {
      const a=getAsset(ctx)
      if(ctx.body.widget===true)return widgetNews(ctx,a)
      return pulse(ctx,a,await derivatives(ctx,a))
    }
    case '/intelligence/heat': {
      const d=await derivatives(ctx,getAsset(ctx))
      return liquidations(d.contracts.find(r=>r.exchange==='bybit'&&r.symbol?.endsWith('USDT'))?.symbol)
    }
    case '/intelligence/perps':return derivatives(ctx,getAsset(ctx))
    case '/intelligence/money':return {...await flows(ctx,getAsset(ctx)),wallets:saved(ctx)}
    case '/intelligence/research':return research(ctx,getAsset(ctx))
    case '/intelligence/watch':return watch(ctx)
    case '/intelligence/wallets':return {wallets:saved(ctx)}
    case '/intelligence/wallet':return wallet(ctx)
  }
}
