import {handle as everyday} from './everyday.mjs'
import {checked} from './data.mjs'
import {insights, nominalGap, setRule, currentRules, check} from './rwa-insights.mjs'
export {init} from './rwa-insights.mjs'
export const checkPremiums=ctx=>check(ctx,compare)

const prices = new Map()
const date = ms => new Date(ms).toISOString().slice(0,10)
const number = n => typeof n === 'number' && Number.isFinite(n) ? n : null
const optional = promise => promise.catch(() => null)
const asset = x => ({
  id:x.id, name:x.name, type:'rwa', symbol:x.symbol.toUpperCase(),
  image:typeof x.image === 'string' ? x.image : x.image?.small || ''
})

async function read(url, headers={}, seconds=90) {
  const previous = prices.get(url)
  if (previous?.until > Date.now()) return previous.value
  const response = await fetch(url, {
    redirect:'error', signal:AbortSignal.timeout(5000),
    headers:{'User-Agent':'AtlasCalls/1.0',Accept:'application/json',...headers}
  })
  if (!response.ok) throw Error('External quote unavailable')
  const value = await response.json()
  if (prices.size>=256) prices.delete(prices.keys().next().value)
  prices.set(url,{value,until:Date.now()+seconds*1000})
  return value
}

// Ticker collisions are common, especially for private companies and non-US shares.
// Decline uncertain matches instead of treating a token quote as an exchange print.
export function exchangeQuote(r, meta, now=Date.now()) {
  const symbol=r.symbol.toUpperCase().replace('.', '-')
  if (meta?.currency!=='USD' || meta.symbol!==symbol || !['stock','etf'].includes(r.asset_type) ||
      meta.instrumentType!==(r.asset_type==='stock'?'EQUITY':'ETF') ||
      !['NMS','NYQ','NGM','NCM','PCX','ASE','BTS','BZX'].includes(meta.exchangeName) ||
      !(number(meta.regularMarketPrice)>0) || !(number(meta.regularMarketTime)>0)) return null
  const normalize = s => (s||'').toLowerCase().replace(/\s+class [ac]$|\s+etf$/,'').replace(/[^a-z0-9]/g,'')
  const name=normalize(r.name)
  const aliases=[meta.longName,meta.shortName].map(normalize)
  if (!name || !aliases.some(a=>a===name || (name.length>=4 && a.startsWith(name)))) return null
  const at=meta.regularMarketTime*1000
  if (at>now+60000) return null
  const hours=meta.currentTradingPeriod
  const period=['regular','pre','post'].find(k=>hours?.[k]?.start*1000<=now && hours[k].end*1000>now)
  const session=hours?.regular ? ({regular:'Regular session',pre:'Pre-market',post:'After hours'}[period] || 'Closed') : 'Unknown session'
  return {source:'Yahoo Finance',market:meta.fullExchangeName || meta.exchangeName,
    unit:'share',priceUsd:meta.regularMarketPrice,at,session,symbol,
    stale:now-at>20*60000}
}

async function reference(r) {
  const symbol=r.symbol.toUpperCase().replace('.', '-')
  if (r.asset_type==='commodity') {
    if (({gold:'XAU',silver:'XAG',platinum:'XPT',palladium:'XPD'})[r.id]!==symbol) return null
    const data=await read('https://api.gold-api.com/price/'+symbol)
    const at=Date.parse(data.updatedAt)
    if (data.currency!=='USD'||data.symbol!==symbol||!(number(data.price)>0)||!Number.isFinite(at))return null
    return {priceUsd:data.price,symbol,unit:'oz',at,stale:Date.now()-at>1200000,source:'Gold API',market:'Spot'}
  }
  if (!/^[A-Z]{1,6}(-[AB])?$/.test(symbol)) return null
  const chart=await read('https://query1.finance.yahoo.com/v8/finance/chart/'+symbol+'?interval=1d&range=1d')
  return exchangeQuote(r,chart?.chart?.result?.[0]?.meta)
}

export function nextEarnings(rows,symbol,today,until) {
  return rows.filter(r=>r.symbol===symbol && /^\d{4}-\d\d-\d\d$/.test(r.date) && r.date>=today && r.date<=until)
    .sort((a,b)=>a.date.localeCompare(b.date))
    .map(r=>({date:r.date,period:({bmo:'Before open',amc:'After close',dmh:'During trading'})[r.hour]||'',epsEstimate:number(r.epsEstimate)}))[0] || null
}

async function earnings(symbol){
  const from=date(Date.now()),to=date(Date.now()+86400000*90)
  const key=process.env.FINNHUB_API_KEY
  if (!key) return null
  const url='https://finnhub.io/api/v1/calendar/earnings?'+new URLSearchParams({symbol,from,to})
  const data=await read(url,{'X-Finnhub-Token':key},3600)
  if (!Array.isArray(data.earningsCalendar)) return null
  return {event:nextEarnings(data.earningsCalendar,symbol,from,to)}
}

// Never identify a holding from ticker alone. An SPL mint takes precedence over
// a user-provided coin ID. Manual RWA positions are separated from issuer tokens.
const platformNames={eth:'ethereum',bsc:'binance-smart-chain',polygon_pos:'polygon-pos',arbitrum:'arbitrum-one',optimism:'optimistic-ethereum',avax:'avalanche',hyperevm:'hyperevm',zksync:'zksync'}
function sameToken(a,t){
 if(a.type==='coin')return !!a.id && t.id===a.id
 if(a.type!=='token'||!a.address||!a.network)return false
 const contract=t.platforms?.[a.network]||t.platforms?.[platformNames[a.network]]
 if(!contract)return !!a.id && a.id===t.id
 return /^0x[0-9a-f]{40}$/i.test(a.address)?contract.toLowerCase()===a.address.toLowerCase():contract===a.address
}
export function exposure(r,portfolio) {
  if (!portfolio) return null
  const buckets = new Map()
  let unpriced=0, known=0
  for (const p of portfolio.positions) {
    const a=p.asset
    const t=(r.tokens||[]).find(t=>sameToken(a,t))
    if (!t && !(a.type==='rwa' && a.id===r.id)) continue
    const issuer=t?.issuer_details?.name || (t?t.name:'Manual underlying')
    const item=buckets.get(issuer) || {issuer,usd:0,unpriced:0,priced:0}
    if (number(p.valueUsd)===null) {unpriced++;item.unpriced++}
    else {known+=p.valueUsd;item.usd+=p.valueUsd;item.priced++}
    buckets.set(issuer,item)
  }
  const partial=!!portfolio.warning || portfolio.unpriced>0 || unpriced>0
  const usd=(unpriced>0 && !known) || (portfolio.warning && !buckets.size) ? null : known
  return {usd,partial,weight:!partial && portfolio.totalUsd>0 ? 100*known/portfolio.totalUsd : null,
    breakdown:[...buckets.values()].sort((a,b)=>b.usd-a.usd)}
}

async function directory({cg,q,fail}){
  const type=q.type||'', query=(q.search||'').toLowerCase().trim(),page=Number(q.page||1)
  if(!['','stock','commodity','etf'].includes(type)||!Number.isInteger(page)||page<1||page>1000||query.length>120)
    fail(400,'Invalid market filter')
  let entries,more
  const size=25
  if(query){
    const list=await cg('/rwas/list',{},3600)
    const match=list.filter(x=>(!type||x.asset_type===type)&&[x.id,x.name,x.symbol].some(v=>v.toLowerCase().includes(query)))
      .sort((a,b)=>Number(b.symbol.toLowerCase()===query)-Number(a.symbol.toLowerCase()===query))
    entries=match.slice((page-1)*size,page*size)
    more=match.length>page*size
    if(entries.length){
      const stats=await optional(cg('/rwas/markets',{ids:entries.map(x=>x.id).join(','),include_non_tokenized:true},120))
      entries=entries.map(x=>stats?.find(s=>s.id===x.id)||x)
    }
  }else{
    entries=await cg('/rwas/markets',{...(type&&{asset_type:type}),page,per_page:size,include_non_tokenized:true},90)
    more=entries.length===size
  }
  return {more,items:entries.map(x=>({asset:asset(x),kind:x.asset_type,priceUsd:number(x.tokenized_market_data?.current_price),change24h:number(x.tokenized_market_data?.price_change_percentage_24h)}))}
}

async function compare(ctx){
  const id=checked(ctx.q.id)
  const r=await ctx.cg('/rwas/'+id,{tokens:true,tokenized_market_data:true,perps_market_data:true},60)
  if(r.id!==id) ctx.fail(422,'Asset mismatch')
  const tokens=r.tokens||[]
  const [ref,coins]=await Promise.all([
    optional((ctx.referenceProvider||reference)(r)),
    tokens.length?optional(ctx.cg('/coins/markets',{vs_currency:'usd',ids:tokens.map(t=>t.id).join(','),per_page:250},60)):[]
  ])
  const calendar=r.asset_type==='stock'&&ref&&!ctx.background?await optional(earnings(ref.symbol)):null
  return {asset:asset(r),kind:r.asset_type,priceUsd:number(r.tokenized_market_data?.current_price),
    updated:r.tokenized_market_data?.last_updated,ref,calendar,gap:nominalGap(r.tokenized_market_data?.current_price,ref),
    rules:ctx.db&&!ctx.background?currentRules(ctx,id):[],
    products:tokens.map(t=>{
      const coin=coins?.find(c=>c.id===t.id)
      const mint=t.platforms?.solana||''
      return {issuer:t.issuer_details?.name || t.name,
        asset:{type:'coin',name:t.name,symbol:t.symbol.toUpperCase(),id:t.id,image:coin?.image||'',
          network:mint?'solana':'',address:mint},
        networks:Object.keys(t.platforms||{}),priceUsd:number(coin?.current_price),
        volume:number(coin?.total_volume),change24h:number(coin?.price_change_percentage_24h),
        perpsOi:number(t.perps_market_data?.open_interest_24h),
        updated:coin?.last_updated,gap:nominalGap(coin?.current_price,ref)}
    }).sort((a,b)=>(b.volume||0)-(a.volume||0))}
}

export async function handle(ctx) {
  if(ctx.path==='/rwa/alert'&&ctx.method==='POST')return setRule(ctx,compare)
  if(ctx.method!=='GET')return
  if(ctx.path==='/rwa/history')return insights(ctx,read,exchangeQuote)
  if(ctx.path==='/rwa') return directory(ctx)
  if(ctx.path==='/rwa/compare') return compare(ctx)
  if(ctx.path==='/rwa/exposure') {
    const id=checked(ctx.q.id)
    const [r,p]=await Promise.all([ctx.cg('/rwas/'+id,{tokens:true,tokenized_market_data:true,perps_market_data:true},60),
      everyday({...ctx,path:'/portfolio'})])
    if(r.id!==id)ctx.fail(422,'Asset mismatch')
    return exposure(r,p)
  }
}
