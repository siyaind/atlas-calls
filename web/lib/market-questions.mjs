// Read-only intent interpreter. No language model, prompt or wallet authority.
import {validId,fail} from './data.mjs'
import {derivatives,contract} from './intelligence.mjs'
import {tape} from './intelligence-feeds.mjs'
import {portfolio} from './everyday.mjs'
import {handle as research} from './research.mjs'
import {imageOf} from './images.mjs'
import {money} from './levels.mjs'
import {handle as realAssets} from './rwa.mjs'

const clean=s=>String(s??'').normalize('NFKC').toLowerCase().trim().replace(/[’]/g,"'")
function normalizeConditions(input){
  return clean(input).replace(/\s+(?:\+|&)\s+/g,' and ')
    .replace(/\bv(?:s)?\.?(?=\s)/g,'vs').replace(/\bwhat about\b/g,' ')
    .replace(/\bopen-interest\b/g,'open interest').replace(/\bwhale flows?\b/g,'whale activity')
    .replace(/\bfunding(?: rates?)?\s*(>|<)\s*0%?(?![.\d])/g,(_,op)=>op==='>'?'positive funding':'negative funding')
    .replace(/\b(oi|open interest|price) change\s*(>|<)\s*0%?(?![.\d])/g,(_,key,op)=>(op==='>'?'rising ':'falling ')+key)
    .replace(/\bfunding rates?\b/g,'funding')
}
export const personalQuery=q=>/\b(portfolio|exposure|allocation|my holdings|my positions|do i (own|hold|have))\b/.test(clean(q))
const aliases={btc:'bitcoin',eth:'ethereum',sol:'solana',usdc:'usd-coin',usdt:'tether',bnb:'binancecoin',xrp:'ripple',doge:'dogecoin'}
const has=(obj,key)=>Object.hasOwn(obj,key)
const number=x=>x==null||x===''||!Number.isFinite(+x)?null:+x
const signed=(n,p=2)=>n==null?'unavailable':(n>0?'+':'')+n.toFixed(p)+'%'
const compact=n=>n==null?'unavailable':n.toLocaleString('en-US',{style:'currency',currency:'USD',notation:'compact',maximumSignificantDigits:4})
const optional=p=>p.catch(()=>null)
const fieldRules={
  funding:/\b(funding|perps?|perpetuals?)\b/,
  oi:/\b(oi|open interest)\b/,
  whales:/\b(whales?|large (?:swaps?|trades?|buys?|sells?))\b/,
  support:/\b(supports?|suport|floor|levels?|s\/r)\b/,
  resistance:/\b(resist[ae]nces?|resist|ceiling|levels?|s\/r)\b/,
  overview:/\b(analysis|analy[sz]e|overview|outlook|market conditions?|trend|technicals?)\b/,
  spot:/\b(prices?|volume|market cap|mcap|fdv|performance|change|worth|trading at)\b/
}
const comparison=/\b(compare|comparison|vs\.?|versus|against|better|outperforming)\b/
const refuse=/\b(buy now|execute|place an? order|swap now|transfer|stop loss|notify|alert|without|except|not|don't|exclude)\b/
const tiny=new Set(("a an the i im want to buy sell is are how much does did do of for in on at by has have it its this that from can please show me what's whats what any there which who where tell near nearest recent recently latest current live about my right now price prices market cap mcap volume change today token coin trading performance worth rate rates funding open interest oi perps perp perpetual perpetuals whales whale activity moves moving doing accumulating dumping buying selling large swaps swap trades trade buys sells flow flows buy sell net inflow outflow and or with vs compare versus against comparison between better outperforming versus portfolio holdings exposure allocation positions hold own invested percentage percent weight value total biggest top largest concentrated concentration support supports resistance resistence resist levels level trend analysis analyse analyze overview outlook conditions condition technicals s r usd us dollars last past over day days hour hours week month yesterday 24h 1d 7d 30d high low positive negative rising falling increasing decreasing up down fdv more less than above below under entry nearby floor ceiling near give get check find tell current right now vs versus comparing compared breakdown split show total weighted held in across per vs marketcap long short position positions amount share have am exposed exposure balance allocated netflows movements movement transaction transactions trades biggest happening whats").split(' '))
function contextOf(a){
  if(!a||!['coin','rwa','token'].includes(a.type))return null
  if(a.type==='token'?(!validId(a.address)||!validId(a.network)):!validId(a.id))return null
  return {type:a.type,id:validId(a.id)?a.id:'',name:String(a.name||a.id||a.symbol).slice(0,120),symbol:String(a.symbol||a.id||'').slice(0,32),
    ...(a.type==='token'?{network:a.network,address:a.address}:{}),image:imageOf(a)}
}
function readTerms(s){
  return s.replace(/what's/g,'whats').replace(/\b(?:1|7|30)[ -]days?\b/g,' ').replace(/\b24 hours?\b/g,' ')
    .match(/\$?[\p{L}\p{N}]+(?:[-.][\p{L}\p{N}]+)*/gu)?.filter(w=>!tiny.has(w)&&!w.match(/^\d+$/)).map(w=>w.replace(/^\$/,''))||[]
}
function match(catalog,term,context){
  if(context&&[context.symbol,context.name,context.id].map(clean).includes(term))return [context]
  const hits=catalog.filter(x=>[x.name,x.id,x.symbol].some(v=>clean(v)===term))
  const main=hits.find(a=>has(aliases,term)&&a.id===aliases[term])||hits.find(a=>clean(a.name)===term&&clean(a.id)===term)
  return (main?[main]:hits).map(x=>({...x,type:'coin'}))
}
async function resolve(ctx,s,context,compare){
  const terms=readTerms(s)
  if(!terms.length)return {assets:context?[context]:[]}
  if(terms.length>10)return {text:'Which token or pair should I check?'}
  const catalog=await ctx.cg('/coins/list',{},3600)
  const matches=[],remaining=[...terms]
  while(remaining.length){
    let found=[],length=Math.min(remaining.length,5)
    for(;length;length--){
      found=match(catalog,remaining.slice(0,length).join(' '),context)
      if(found.length)break
    }
    if(!found.length)return {text:'I couldn’t match “'+remaining.join(' ')+'”. Try the token’s full name.'}
    if(found.length!==1)return {text:'Which '+remaining.slice(0,length).join(' ').toUpperCase()+' do you mean?',
      rows:found.slice(0,12).map(asset=>({asset,detail:asset.name+' · '+asset.id}))}
    matches.push(found[0])
    remaining.splice(0,length)
  }
  if(compare&&context&&matches.length===1&&matches[0].id!==context.id)matches.unshift(context)
  const distinct=new Map(matches.map(a=>[a.type+':'+(a.type==='token'?a.network+':'+a.address:a.id),a]))
  if(distinct.size>3)return {text:'Compare up to three tokens at a time.'}
  return {assets:[...distinct.values()]}
}

// Intent recognition never writes data. Even a fully specified threshold only
// opens an editable Android draft which the user must explicitly confirm.
async function priceCondition(ctx,s,context){
  const alert=/\b(?:alert(?:s)?|notify|ping|remind|notification)\b/.test(s)
  if(!alert&&/\b(?:tokens|coins|cap|mcap|funding|whales?|oi|trades?|holders?|fdv|liquidity|volume|pools?)\b/.test(s))return
  const limits=[...s.matchAll(/(\babove|\bover|\bbelow|\bunder|\bat least|\bat most|\bhits?|\breaches?|\bat|[<>]=?)\s*\$?\s*((?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d+)?|\.\d+)\s*([kmb])?(?![\w.,%])/g)]
  if(!alert&&!limits.length)return
  if(/\b(?:cancel|remove|delete|don'?t|not|except|without|never|no|swap|order|execute|trade|send|sell|buy)\b/.test(s))
    return {text:'Check or change price rules in Alerts.',action:'rules'}
  const actionWords=/\b(alerts?|notify|ping|remind|notification|set|create|if|when|goes|drops?|falls?|moves?|rises?|climbs?|crosses?|breaks?|gets?|reaches?|hits?)\b/g
  const clarify=async text=>{
    const token=s.replace(actionWords,' ').replace(/\b(?:above|below|over|under)\b/g,' ').replace(/\$?\b[\d.,]+(?:[kmb])?\b%?/g,' ')
    const resolved=await resolve(ctx,token,context,false)
    if(resolved.assets?.length!==1)return {text}
    return {text,rows:[{asset:resolved.assets[0]}]}
  }
  if(!limits.length||/%/.test(s))return clarify('Which USD price should trigger the alert? Specify “above” or “below”.')
  const parsed=limits.map(([,op,n,suffix])=>({
    direction:/^(?:above|over|at least|>)/.test(op)?'above':/^(?:below|under|at most|<)/.test(op)?'below':null,
    target:Number(n.replaceAll(',',''))*({k:1e3,m:1e6,b:1e9}[suffix]||1)
  }))
  if(parsed.some(b=>!(b.target>0&&b.target<1e30)))return {text:'Enter a positive USD target.'}
  if(parsed.length>1){
    const conflict=parsed.some(x=>x.direction==='above'&&parsed.some(y=>y.direction==='below'&&x.target>=y.target))
    return clarify(conflict&&!/\bor\b/.test(s)?'Those bounds conflict. Which limit should change?':'Choose a single price target first.')
  }
  const phrase=s.replace(limits[0][0],' ').replace(actionWords,' ')
  if(/\b\d+\b|\$[.,]|[<>]/.test(phrase))return {text:'Choose one USD price target.'}
  const resolved=await resolve(ctx,phrase,context,false)
  if(resolved.text)return resolved
  if(resolved.assets.length!==1)return {text:'Which single token should I check?'}
  const asset=resolved.assets[0]
  const spot=asset.type==='coin'?
    (await optional(ctx.cg('/coins/markets',{ids:asset.id,vs_currency:'usd'},60)))?.find(x=>x.id===asset.id):
    await optional(research({...ctx,method:'GET',path:'/research',q:{...asset,days:'1'},fail}))
  const price=number(spot?.current_price??spot?.price)
  const {target}=parsed[0]
  const direction=parsed[0].direction||(price!=null?(price<=target?'above':'below'):null)
  if(!direction)return {text:'Current price unavailable. Choose above or below for this target.'}
  const reached=price==null?null:direction==='above'?price>=target:price<=target
  const status=price==null?'Current price unavailable':money(price)+(reached?' · already at or '+direction+' target':' · target not reached')
  const row={asset:{...asset,image:imageOf(spot)||asset.image},price,change:number(spot?.price_change_percentage_24h??spot?.change),period:'24h'}
  return {intent:'price_condition',text:asset.symbol.toUpperCase()+' · '+status+'\n'+(alert?'Draft alert':'Target')+' · at or '+direction+' '+target.toLocaleString('en-US',{style:'currency',currency:'USD',maximumSignificantDigits:15}),
    action:'alert',draft:{target,direction},rows:[row]}
}

// Resolve the issuer product within the underlying's canonical product list.
// A crypto ticker which happens to match a stock name is never the reference.
async function stockQuestion(ctx,s){
  if(!/\b(?:stock|equity|etf)\b/.test(s))return
  const parts=s.replace(/\b(?:compare|price|of|the|what|is|stock|equity|etf)\b/g,' ').replace(/[?$]/g,'').split(/\b(?:vs|versus|against|and|with)\b/).map(x=>x.trim())
  if(parts.length>2||!parts[0])return {text:'Which stock and issuer token should I compare?'}
  const list=await ctx.cg('/rwas/list',{},3600)
  const hits=list.filter(a=>['stock','etf'].includes(a.asset_type)&&[a.id,a.name,a.symbol].some(v=>clean(v)===parts[0]))
  if(hits.length!==1)return {text:'Which listed stock or ETF do you mean? Enter its ticker and “stock”.'}
  const data=await realAssets({...ctx,method:'GET',path:'/rwa/compare',q:{id:hits[0].id},background:true,fail})
  const choices=parts[1]?data.products.filter(p=>[p.asset.id,p.asset.symbol,p.asset.name].some(v=>clean(v)===parts[1])):data.products
  const ref=data.ref
  const text=[data.asset.name+' · '+(ref?money(ref.priceUsd)+' / '+ref.unit+' · '+ref.source+' · '+new Date(ref.at).toISOString().slice(0,16).replace('T',' ')+' UTC'+(ref.stale?' · stale reference':''):'stock reference unavailable')]
  if(parts[1]&&!choices.length)text.push('No matching issuer token for '+parts[1].toUpperCase()+'.')
  if(choices.length===1){
    const p=choices[0]
    text.push(p.asset.symbol+' · '+(p.priceUsd!=null?money(p.priceUsd):'price unavailable'))
    if(ref&&!ref.stale&&p.gap!=null)text.push(signed(p.gap)+' nominal gap vs one share')
  }
  return {intent:'issuer_comparison',text:text.join('\n'),action:'issuers',rows:[{asset:data.asset,detail:'Underlying · '+data.asset.name},...choices.slice(0,15).map(p=>({asset:p.asset,price:p.priceUsd,change:p.change24h,period:'24h',detail:p.issuer}))]}
}
function sameAsset(a,b){
  if(a.type==='rwa'||b.type==='rwa')return a.type===b.type&&a.id===b.id
  if(a.id&&b.id)return a.id===b.id
  return !!a.address&&!!b.address&&a.network===b.network&&a.address===b.address
}
async function exposure(ctx,assets){
  const p=await portfolio(ctx)
  const groups=[]
  for(const item of p.positions){
    const a=item.asset
    let g=groups.find(g=>sameAsset(g.asset,a))
    if(!g){g={asset:a,value:null};groups.push(g)}
    if(Number.isFinite(item.valueUsd))g.value=(g.value??0)+item.valueUsd
  }
  for(const g of groups){
    g.weight=p.totalUsd>0&&g.value!=null?Number(((g.value/p.totalUsd)*100).toFixed(8)):null
    g.detail=g.asset.name+' · '+(g.weight==null?'Weight unavailable':'of priced holdings')
  }
  groups.sort((a,b)=>(b.value??-1)-(a.value??-1))
  const partial=!!p.warning||p.unpriced>0
  const prefix=partial?'Partial · priced holdings only. ':''
  if(!groups.length)return {intent:'exposure',text:p.warning?'Portfolio data unavailable.':'No holdings in this portfolio.'}
  const selected=assets.length?assets.map(asset=>groups.find(g=>sameAsset(g.asset,asset))||
    {asset,value:partial?null:0,weight:partial||!(p.totalUsd>0)?null:0,detail:partial?'No confirmed position':'No position'}):groups.slice(0,20)
  const top=selected[0]
  const text=[prefix+'Portfolio · '+(p.totalUsd==null?'unpriced':money(p.totalUsd))]
  if(assets.length){
    for(const g of selected)text.push(g.asset.symbol.toUpperCase()+' · '+(g.value==null?'value unknown':money(g.value))+
      (g.weight==null?'':' · '+g.weight.toFixed(2)+'%'))
  }else if(top.weight!=null)text.push('Largest position · '+top.asset.symbol.toUpperCase()+' at '+top.weight.toFixed(2)+'%')
  if(groups.length>20&&!assets.length)text.push('Top 20 of '+groups.length+' positions')
  return {intent:'exposure',rows:selected,text:text.join('\n'),partial}
}

function interest(d){
  const rate=number(d?.funding)
  return {rate,oi:number(d?.interest),delta:number(d?.change24)}
}
function derivativeText(d,fields,exchange){
  const {rate,oi,delta}=interest(d)
  const lines=[]
  if(fields.funding){
    const rows=(d?.contracts||[]).filter(x=>x.funding!=null&&(!exchange||clean(x.exchange).startsWith(exchange)||clean(x.market).startsWith(exchange)))
    const lead=rows[0]
    if(!exchange)lines.push(rate==null?'Aggregate funding unavailable':'Funding '+signed(rate,5))
    if(lead)lines.push(lead.market+' · '+lead.symbol+' '+signed(lead.funding,5))
    else if(exchange)lines.push(exchange+' funding unavailable')
    if(!exchange&&rows.length)lines.push(rows.filter(r=>r.funding>0).length+' of '+rows.length+' reporting contracts positive')
  }
  if(fields.oi)lines.push('Open interest '+compact(oi)+(delta==null?'':' · '+signed(delta)+' in 24h'))
  return lines
}
async function whaleText(ctx,asset,min,hours){
  const token=await optional(contract(ctx,asset))
  if(!token)return 'No mapped trading contract for this asset.'
  const snapshot=await optional(tape(ctx,token,min))
  if(!snapshot)return 'Large-swap feed unavailable on '+token.network+'.'
  const now=ctx.now?.()??Date.now()
  const recent=snapshot.trades.filter(t=>t.at>=now-hours*3600000&&t.at<=now+60000)
  const scope=token.network+' · '+snapshot.scope+' · last '+hours+'h sample'
  if(!recent.length)return scope+'\nNo swaps over '+money(min)+' in the returned sample.'
  const totals=side=>recent.filter(t=>t.side===side).reduce((sum,t)=>sum+t.volume,0)
  const buys=totals('Buy'),sells=totals('Sell')
  return scope+'\n'+recent.length+' swaps over '+money(min)+' · Buys '+compact(buys)+' · Sells '+compact(sells)+
    '\nNet '+(buys>sells?'buying ':sells>buys?'selling ':'flat ')+compact(Math.abs(buys-sells))+' in sampled swaps.'
}
function checksOf(s){
  const conditions=[]
  const words={funding:'funding(?: rates?)?',oi:'(?:oi|open interest)',price:'price'}
  for(const [key,word] of Object.entries(words)){
    for(const [dir,terms] of [[1,key==='funding'?'positive':'rising|increasing|up'],[-1,key==='funding'?'negative':'falling|decreasing|down']]){
      const re=new RegExp('\\b(?:(?:'+terms+') '+word+'|'+word+' (?:is )?(?:'+terms+'))\\b')
      if(re.test(s))conditions.push({key,dir})
    }
  }
  return conditions
}
function checkConditions(conditions,values){
  const tests=conditions.map(({key,dir})=>values[key]==null?null:values[key]*dir>0)
  return tests.includes(false)?false:tests.includes(null)?null:true
}
export function marketConditions(input){
  const s=normalizeConditions(input)
  const checks=checksOf(s)
  if(!checks.length||!/\b(coins|tokens|markets|assets)\b/.test(s))return null
  const rest=s.replace(/\b(?:positive|negative) funding(?: rates?)?\b|\bfunding(?: rates?)? (?:is )?(?:positive|negative)\b/g,' ')
    .replace(/\b(?:rising|increasing|up|falling|decreasing|down) (?:oi|open interest|price)\b|\b(?:oi|open interest|price) (?:is )?(?:rising|increasing|up|falling|decreasing|down)\b/g,' ')
    .replace(/\b(?:markets|assets)\b/g,'coins').replace(/\b(?:where|that|are)\b/g,' ').replace(/\bhigh volume\b/g,'highest volume').replace(/\s+/g,' ')
  return {checks,rest}
}
export async function filterConditions(ctx,rows,conditions){
  if(!rows.length)return []
  const groups=await ctx.cg('/derivatives/underlyings',{coin_ids:rows.map(r=>r.asset.id).join(','),underlying_type:'coin',per_page:250},90)
  const map=new Map(groups.filter(g=>g.underlying_type==='coin').map(g=>[g.id,g]))
  return rows.flatMap(row=>{
    const g=map.get(row.asset.id)
    const funding=number(g?.funding_rate),oi=number(g?.open_interest_change_percentage_24h)
    if(!checkConditions(conditions,{funding,oi,price:number(row.change)}))return []
    return [{...row,insight:'Funding '+signed(funding,5)+' · 24h OI '+signed(oi)}]
  })
}

export async function marketQuestion(ctx,input){
  let s=normalizeConditions(input)
  const context=contextOf(ctx.body.contextAsset)
  const special=await priceCondition(ctx,s,context)||await stockQuestion(ctx,s)
  if(special)return special
  if(/^\s*(?:show\s+)?(?:my\s+)?(?:calls|predictions|call history|call results|which of my calls performed best)\??$/.test(s))
    return {text:'Paper decisions and results',action:'calls'}
  const risk=/\b(?:risks?|risky|volatility|safe|drawdown)\b/.test(s)
  const paper=/\b(?:buy or pass|follow or pass|should i buy|should i sell)\b/.test(s)
  if(risk||paper)s=s.replace(/\b(?:risks?|risky|volatility|safe|drawdown|buy or pass|follow or pass|should i buy|should i sell)\b/g,' ')
  const fields=Object.fromEntries(Object.entries(fieldRules).map(([k,r])=>[k,r.test(s)]))
  if(risk||paper)fields.overview=true
  if(/\bmarket conditions?\b/.test(s))Object.assign(fields,{funding:true,oi:true,whales:true})
  const personal=personalQuery(s)
  const compare=comparison.test(s)
  const force=personal||compare||fields.whales||fields.funding||fields.oi||fields.overview
  if(!force&&/\b(coins|tokens|pools?|gainers|losers|holders|tax|liquidity)\b/.test(s))return null
  if(!force&&!context&&(!fields.spot||fields.support||fields.resistance))return null
  if(!force&&!fields.spot&&!fields.support&&!fields.resistance)return null
  if(refuse.test(s))return {text:'Only read-only market questions are supported here.'}
  if(/\bor\b/.test(s)&&checksOf(s).length>1)return {text:'Ask for one condition or combine them with “and”.'}
  const threshold=fields.whales&&s.match(/(?:\b(?:over|above|greater than|at least)|>)\s*\$?(\d[\d,]*(?:\.\d+)?)\s*([kmb])?\b/)
  let min=10000
  if(threshold){
    min=Number(threshold[1].replaceAll(',',''))*({k:1e3,m:1e6,b:1e9}[threshold[2]]||1)
    if(!(min>0&&min<=1e12))return {text:'Check the USD trade minimum.'}
    s=s.replace(threshold[0],' ')
  }
  const exchange=fields.funding&&s.match(/\b(binance|okx|bybit|hyperliquid|bitget|gate)\b/)?.[1]
  if(exchange)s=s.replace(exchange,' ')
  const period=s.match(/\b(\d+)\s*(days?|d|hours?|h)\b/)
  const hours=period&&period[2].startsWith('h')?Number(period[1]):24
  const days=period&&period[2].startsWith('d')?period[1]:/\bweek\b/.test(s)?'7':/\bmonth\b/.test(s)?'30':fields.overview||fields.support||fields.resistance?'7':'1'
  if(!['1','7','30'].includes(days)||hours>24||hours<=0||hours!==24&&!fields.whales)
    return {text:'Use 1, 7 or 30 days for prices or up to 24 hours for large swaps.'}
  if(period)s=s.replace(period[0],' ')
  if(/[<>]|\$\d|\d%/.test(s))return {text:'This condition isn’t supported for an individual asset. Try a market filter.'}
  const generalPortfolio=personal&&/\b(portfolio|my holdings|my positions)\b/.test(s)
  const resolved=await resolve(ctx,s,generalPortfolio&&readTerms(s).length===0?null:context,compare)
  if(resolved.text)return resolved
  const {assets}=resolved
  if(personal&&!assets.length&&!generalPortfolio&&!context&&!/\bmy exposure\b/.test(s))return {text:'Which asset should I check?'}
  if(!assets.length&&!personal)return {text:'Which token should I check?'}
  if(personal&&risk&&!assets.length)return {text:'Portfolio concentration and priced holdings',action:'portfolioRisk'}
  if(compare&&assets.length<2)return {text:'Which two tokens should I compare?'}
  const personalData=personal?await exposure(ctx,assets):null
  if(personal&&(!assets.length||!Object.values(fields).some(Boolean)))return personalData
  const ids=assets.filter(a=>a.type==='coin').map(a=>a.id).join(',')
  const rows=ids?await optional(ctx.cg('/coins/markets',{ids,
    vs_currency:'usd',price_change_percentage:'24h,7d,30d'},60)):[]
  const conditions=checksOf(s)
  const periodKey=days==='1'?'24h':days+'d'
  const results=await Promise.all(assets.map(async a=>{
    const spot=rows?.find(x=>a.type==='coin'&&x.id===a.id)
    const needsChart=fields.overview||fields.support||fields.resistance||a.type!=='coin'
    const [chart,d,whale]=await Promise.all([
      needsChart?optional(research({...ctx,method:'GET',path:'/research',q:{...a,days},fail})):null,
      fields.funding||fields.oi?optional(derivatives(ctx,a)):null,
      fields.whales?whaleText(ctx,a,min,hours):null
    ])
    const asset=chart?.asset||{...a,image:imageOf(spot)||a.image||''}
    const price=number(spot?.current_price??chart?.price)
    const change=number(spot?.['price_change_percentage_'+periodKey+'_in_currency']??(days==='1'?spot?.price_change_percentage_24h??chart?.change:chart?.analysis?.change))
    const notes=[]
    if(conditions.length){
      const {rate,delta}=interest(d)
      const matches=checkConditions(conditions,{funding:rate,oi:delta,price:number(spot?.price_change_percentage_24h??chart?.change)})
      notes.push(matches===null?'Insufficient data to check every condition.':matches?'All requested conditions met.':'Conditions not all met.')
    }
    if(risk||paper){
      const high=chart?.analysis?.high
      notes.push(high>0&&price>0?'Price risk · '+Math.max(0,100*(1-price/high)).toFixed(2)+'% below the sampled high':
        'Price risk · insufficient recent chart data')
      if(number(chart?.liquidity)!=null)notes.push('Reported liquidity '+compact(chart.liquidity))
      if(chart?.mint||chart?.freeze)notes.push('Check token authorities before acting.')
      notes.push('Price history alone cannot establish token safety.')
    }
    if(fields.overview)notes.push(chart?.analysis?.text||'Chart unavailable.')
    for(const key of ['support','resistance'])if(fields[key]||fields.overview){
      const z=chart?.analysis?.[key]
      notes.push(key[0].toUpperCase()+key.slice(1)+' · '+(z?z.label+' ('+z.touches+' tests)':chart?.analysis?.asOf?'no repeated level':'unavailable'))
    }
    notes.push(...derivativeText(d,fields,exchange))
    if(whale)notes.push(whale)
    if(/\bfdv\b/.test(s))notes.push('FDV '+compact(number(spot?.fully_diluted_valuation??chart?.fdv)))
    return {asset,price,period:periodKey,change,volume:number(spot?.total_volume??chart?.volume),cap:number(spot?.market_cap??chart?.cap),
      ...(notes.length?{insight:notes.join('\n')}:{})}
  }))
  const heading=[]
  if(personalData)heading.push(personalData.text)
  if(results.length>1){
    const ordered=results.slice().sort((a,b)=>b.change-a.change)
    const best=ordered[0],next=ordered[1]
    if(ordered.every(x=>x.change!=null)){
      const edge=(best.change-next.change).toFixed(2)
      heading.push(edge==='0.00'?'Top '+periodKey+' price changes are tied to two decimals.':
        best.asset.symbol.toUpperCase()+(best.change<0?' fell less than ':' leads ')+next.asset.symbol.toUpperCase()+' by '+edge+' percentage points over '+periodKey+'.')
    }else heading.push('Price comparison incomplete · '+periodKey)
  }else heading.push(results[0].asset.name+' · '+(results[0].price!=null?money(results[0].price):'price unavailable')+
    (results[0].change!=null?' · '+signed(results[0].change)+' over '+periodKey:''))
  if(results.length===1&&results[0].insight){
    const row=results[0]
    const details=row.insight.split('\n')
    const first=details.shift()
    const net=details.findIndex(x=>x.startsWith('Net '))
    heading.splice(personalData?1:0,1,row.asset.symbol.toUpperCase()+' · '+first)
    if(net>=0)heading.push(details.splice(net,1)[0])
    if(fields.funding)details.push('Current reported rates · intervals vary by venue')
    if(details.length)row.insight=details.join('\n')
    else delete row.insight
  }
  if(paper)heading.push('Record your own view as a paper call. No trade is placed.')
  return {intent:results.length>1?'comparison':'signals',text:heading.join('\n'),rows:results,
    ...(results.length===1&&paper?{action:'call'}:results.length===1&&risk?{action:'risk'}:{})}
}
