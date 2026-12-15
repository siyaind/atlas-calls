import {ask} from './ask.mjs'
import {marketQuestion,marketConditions,filterConditions} from './market-questions.mjs'
export {personalQuery} from './market-questions.mjs'
import {fail} from './data.mjs'
import {imageOf} from './images.mjs'

const coinMetrics={cap:'market_cap_usd',price:'price_usd',volume:'volume_usd',ratio:'market_cap_fdv_ratio'}
const poolMetrics={volume:'h24_volume_usd',liquidity:'reserve_in_usd',holders:'holder_count',age:'pool_created_hour',
  trades:'tx_count',buys:'buys',sells:'sells',buyTax:'buy_tax_percentage',sellTax:'sell_tax_percentage',top:'top_10_holders_percentage'}
const checks={noHoney:'no_honeypot',score:'good_gt_score',listed:'on_coingecko',social:'has_social'}
const coinSorts={volume:'volume_desc',cap:'market_cap_desc',price:'price_desc',fdv:'fdv_desc',gainers:'price_change_percentage_24h_desc',losers:'price_change_percentage_24h_asc'}
const poolSorts={volume:'h24_volume_usd_desc',trades:'h24_tx_count_desc',gainers:'h24_price_change_percentage_desc',losers:'h24_price_change_percentage_asc',newest:'pool_created_at_desc',liquidity:'reserve_in_usd_desc'}
const networks={ethereum:['ethereum','eth'],eth:['ethereum','eth'],polygon:['polygon-pos','polygon_pos'],arbitrum:['arbitrum-one','arbitrum'],bsc:['binance-smart-chain','bsc'],bnb:['binance-smart-chain','bsc'],avalanche:['avalanche','avax'],sol:['solana','solana'],optimism:['optimistic-ethereum','optimism']}
const categories={ai:'artificial-intelligence',meme:'meme-token',memes:'meme-token',defi:'decentralized-finance-defi',gaming:'gaming',stablecoins:'stablecoins',rwa:'real-world-assets-rwa'}
const bad=message=>fail(400,message)
const has=(obj,k)=>Object.hasOwn(obj,k)
const slug=value=>{
  const id=String(value).toLowerCase().trim().replace(/\s+/g,'-')
  if(!/^[a-z0-9][a-z0-9_-]{0,79}$/.test(id))bad('Check the network, category or exchange name.')
  return id
}
const quantity=String.raw`\$?-?(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d+)?(?:\s*(?:billion|million|thousand|[kmb])\b)?%?`
function amount(input,key){
  const raw=String(input).trim().toLowerCase()
  if(!new RegExp('^'+quantity+'$').test(raw))bad('Use a number, optionally followed by K, M or B.')
  const suffix=raw.match(/([a-z]+)%?$/)?.[1]||''
  const value=Number(raw.replace(/[$,%a-z\s]/g,''))*({k:1e3,m:1e6,b:1e9,thousand:1e3,million:1e6,billion:1e9}[suffix]||1)
  if(!Number.isFinite(value)||Math.abs(value)>1e18||(value<0&&key!=='change')||
    (['buyTax','sellTax','top'].includes(key)&&value>100)||
    (['trades','buys','sells','holders'].includes(key)&&!Number.isInteger(value))||
    (raw.endsWith('%')&&!['change','buyTax','sellTax','top'].includes(key)))bad('Invalid value for '+key+'.')
  return value
}
export function buildScreen({mode,sort='volume',filters={},page=1}){
  if(!['coins','pools'].includes(mode)||!Number.isInteger(page)||page<1||page>5000||
     !filters||typeof filters!=='object'||Array.isArray(filters))bad('Invalid screen.')
  const pool=mode==='pools', sorts=pool?poolSorts:coinSorts
  if(typeof sort!=='string'||!has(sorts,sort))bad('Unknown sort order.')
  const query=pool?{page,include:'base_token,network',sort:sorts[sort]}:{page,vs_currency:'usd',order:sorts[sort]}
  const metrics={...(pool?poolMetrics:coinMetrics),fdv:'fdv_usd',change:'price_change_percentage'}
  const ids=pool?{chain:'networks',dex:'dexes'}:{chain:'asset_platform_id',exchange:'exchange_id',category:'category'}
  const enabled=[]
  for(const [field,value] of Object.entries(filters)){
    if(!['number','string'].includes(typeof value)||String(value).length>80)bad('Check filter values.')
    if(has(ids,field)){
      let id=slug(value)
      if(field==='chain'&&has(networks,id))id=networks[id][pool?1:0]
      if(field==='category'&&has(categories,id))id=categories[id]
      query[ids[field]]=id
    }else if(pool&&has(checks,field)&&value==='yes')enabled.push(checks[field])
    else{
      const parts=/^([a-zA-Z]+)(Min|Max)$/.exec(field)
      if(!parts||!has(metrics,parts[1]))bad('Unsupported filter.')
      const key=parts[1],name=metrics[key]
      query[name+'_'+parts[2].toLowerCase()]=amount(value,key)
      if(['change','trades','buys','sells'].includes(key))query[name+'_duration']='24h'
    }
  }
  for(const name of Object.values(metrics))if(query[name+'_min']>query[name+'_max'])bad('Minimum exceeds maximum.')
  if(enabled.length)query.checks=enabled.join(',')
  if(enabled.includes('no_honeypot')){
    if(query.networks==='solana')bad('Honeypot screening is unavailable for Solana.')
    query.include_unknown_honeypot_tokens=false
  }
  return {path:pool?'/onchain/pools/megafilter':'/coins/megafilter',query}
}

// Deliberately narrow grammar. Do not silently drop an unknown constraint.
export function parseScreen(text){
  let s=text.normalize('NFKC').toLowerCase().trim().replace(/[?!.]+$/,'').replace(/(\d), (?=\D)/g,'$1 ')
  if(!/\b(?:pools?|coins|tokens|mcap|cap|volume|liquidity|holders|gainers|losers|fdv|tax|honeypots?)\b/.test(s))return null
  const mode=/\bpools?\b/.test(s)?'pools':'coins'
  const filters={}
  const set=(k,v)=>{if(has(filters,k)&&filters[k]!==v)bad('Conflicting filters.');filters[k]=v}
  let sort='volume'
  s=s.replace(/\b(no honeypots?|exclude honeypots?|without honeypots?)\b/g,()=>{set('noHoney','yes');return ' '})
    .replace(/\b(gainers|losers|newest|most traded|trade the most|highest volume|most active)\b/g,(_,x)=>{sort=['newest','gainers','losers'].includes(x)?x:'volume';return ' '})
    .replace(/\b(sol(?:ana)?|base|ethereum|eth|arbitrum|polygon|optimism|avalanche|bsc|bnb)\b/g,x=>{set('chain',x);return ' '})
    .replace(/\b(ai|meme|memes|defi|gaming|stablecoins|rwa)\b/g,x=>{set('category',x);return ' '})
    .replace(/\b(binance|coinbase|kraken|bybit|okx)\b/g,x=>{set('exchange',x==='coinbase'?'gdax':x);return ' '})
    .replace(/\b(24h|24 hours?|usd)\b/g,' ')
    .replace(/\b(market\s*cap|mcap)\b/g,'cap').replace(/\b(price change|up)\b/g,'change')
    .replace(/\b(buy and sell tax|buy\/sell tax|taxes)\b/g,'tax')
    .replace(/\s+/g,' ').trim()
  const metric='(buy tax|sell tax|tax|holders|liquidity|cap|volume|fdv|change|price|trades)'
  const bound='(at least|at most|or more|or less|min(?:imum)?|max(?:imum)?|above|over|below|under|from|up to|>=?|<=?)'
  const num='('+quantity+')'
  const add=(field,cmp,value)=>{
    const limit=/^(at most|or less|max|below|under|up to|<)/.test(cmp)?'Max':'Min'
    const ids=field==='tax'?['buyTax','sellTax']:[field.replace(' tax','Tax')]
    for(const id of ids)set(id+limit,value)
  }
  const re=pattern=>new RegExp(pattern,'g')
  s=s.replace(re('\\b'+metric+' (?:between |from )?'+num+' *(?:-|to|and) *'+num),(_,key,lo,hi)=>{
      add(key,'min',lo);add(key,'max',hi);return ' '
    }).replace(re('\\b'+metric+' *(?:of )?'+bound+' *'+num),(_,key,op,v)=>{add(key,op,v);return ' '})
    .replace(re(bound+' *'+num+' +'+metric+'\\b'),(_,op,v,key)=>{add(key,op,v);return ' '})
    .replace(re('\\b'+metric+' (?:of )?'+num+'(?: (or more|or less))?'),(_,key,v,op)=>{add(key,op||'min',v);return ' '})
    .replace(re(num+'\\+? +'+metric+'\\b'),(_,v,key)=>{add(key,'min',v);return ' '})
    .replace(/\b(show|find|which|are|the|for|me|on|in|by|ranked|sorted|top|coins|tokens|pools?|and|with|have|that|only|please|list|of|today)\b/g,' ')
    .replace(/\bvolume\b/g,' ').replace(/[,\s]+/g,'')
  if(s)bad('Some conditions are unclear. Check the filters in Coins or Pools.')
  return {mode,filters,sort}
}

function poolRows(result,noHoney){
  const tokens=new Map(result.included?.filter(x=>x.type==='token').map(x=>[x.id,x.attributes]))
  return result.data.flatMap(({attributes:a,relationships:r})=>{
    const base=tokens.get(r.base_token?.data?.id)
    const network=r.network?.data?.id
    if(!base?.address||!network||(noHoney&&network==='solana'))return []
    return [{asset:{type:'token',network,address:base.address,id:base.coingecko_coin_id||'',
      name:base.name,symbol:base.symbol,image:imageOf(base)},pool:a.address,price:a.base_token_price_usd??null,
      change:a.price_change_percentage?.h24??null,liquidity:a.reserve_in_usd??null,volume:a.volume_usd?.h24??null,
      detail:[network,a.name,r.dex?.data?.id].filter(Boolean).join(' · ')}]
  })
}
const pretty={cap:'Market cap',fdv:'FDV',top:'Top 10 share',buyTax:'Buy tax',sellTax:'Sell tax',age:'Age (h)',change:'24h change',noHoney:'Honeypots excluded',score:'GT ≥ 75',social:'Social links',listed:'CoinGecko listed'}
function summary(filters,sort,automatic){
  if(!automatic&&!Object.keys(filters).length)return ''
  const parts=Object.entries(filters).map(([field,v])=>{
    const key=field.replace(/(Min|Max)$/,'')
    const label=pretty[key]||key[0].toUpperCase()+key.slice(1)
    if(has(checks,field))return label
    const op=field.endsWith('Min')?' ≥ ':field.endsWith('Max')?' ≤ ':' '
    return label+op+v
  })
  return [...(automatic?['Sorted by '+(pretty[sort]||sort)]:[]),...parts].join(' · ')
}
export async function handle(ctx){
  if(ctx.path!=='/discover'||ctx.method!=='POST')return
  let {mode,query,filters={},page=1,sort='volume'}=ctx.body
  let conditions
  if(mode==='coins' && ctx.body.signals!=null){
    const {funding,oi}=ctx.body.signals||{}
    const checks=[]
    for(const [key,dir] of Object.entries({funding,oi})){
      if(dir===undefined)continue
      if(dir!==1&&dir!==-1)bad('Invalid signal direction.')
      checks.push({key,dir})
    }
    if(!checks.length)bad('Select a signal.')
    conditions={checks}
  }
  if(mode==='ask'){
    if(typeof query!=='string'||query.length>240||!query.trim())bad('Enter a market question.')
    conditions=marketConditions(query)
    if(!conditions){
      const answer=await marketQuestion(ctx,query)
      if(answer)return answer
    }
    const screen=parseScreen(conditions?.rest||query)
    if(conditions&&screen?.mode!=='coins')bad('Use coin screens for derivatives filters.')
    if(!screen)return ask(query,ctx.cg)
    ;({mode,filters,sort}=screen)
  }
  const spec=buildScreen({mode,filters,sort,page})
  const data=await ctx.cg(spec.path,spec.query,60)
  const pool=mode==='pools'
  const rows=pool?poolRows(data,filters.noHoney):data.map(a=>({
    asset:{type:'coin',id:a.id,name:a.name,symbol:a.symbol,image:imageOf(a)},
    price:a.current_price,change:a.price_change_percentage_24h,cap:a.market_cap,volume:a.total_volume,fdv:a.fully_diluted_valuation
  }))
  const result=conditions?await filterConditions(ctx,rows,conditions.checks):rows
  const note=conditions?' · '+result.length+' of '+rows.length+' on this page meet all conditions. Price and OI changes use 24h.':''
  return {intent:mode,rows:result,examined:rows.length,signalsApplied:!!conditions,text:summary(filters,sort,ctx.body.mode==='ask')+note,page,more:(pool?data.data:data).length>=20&&page<5000}
}
