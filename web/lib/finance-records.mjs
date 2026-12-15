import {randomUUID} from 'node:crypto'

export function initRecords(db){
  db.exec(`CREATE TABLE IF NOT EXISTS finance_entries (
    owner TEXT NOT NULL,id TEXT PRIMARY KEY, day TEXT NOT NULL, kind TEXT NOT NULL,
    asset TEXT NOT NULL, amount TEXT NOT NULL, usd TEXT, fee TEXT, source TEXT, reference TEXT
  );CREATE INDEX IF NOT EXISTS finance_entries_by_year ON finance_entries(owner,day);`)
}
const nonnegative=value=>/^\d{1,24}(\.\d{1,24})?$/.test(value)
const columns=['day','kind','asset','amount','usd','fee','source','reference']
function parseEntry(b,fail){
  const [day,kind,asset,amount,usd,fee,source,reference]=columns.map(k=>String(b[k]??'').trim())
  if(!/^\d{4}-\d\d-\d\d$/.test(day)||!Number.isFinite(Date.parse(day))||new Date(day).toISOString().slice(0,10)!==day||
     day>new Date().toISOString().slice(0,10)||day<'2009-01-01')fail(400,'Invalid UTC date')
  if(!['Yield','Buy','Sell','Transfer in','Transfer out','Fee'].includes(kind))fail(400,'Invalid event')
  if(!asset||asset.length>120||source.length>100||reference.length>220||/[\r\n\0]/.test(asset+source+reference))fail(400,'Invalid asset or source')
  if(!nonnegative(amount)||Number(amount)<=0||[usd,fee].some(x=>x&&!nonnegative(x)))fail(400,'Invalid amount')
  return [day,kind,asset,amount,usd||null,fee||null,source||null,reference||null]
}
const cell=v=>{
  let s=String(v??'').replace(/[\r\n]/g,' ')
  if(/^\s*[=+@-]/.test(s)||/^\s*[\t]/.test(s))s="'"+s
  return '"'+s.replaceAll('"','""')+'"'
}
const line=values=>values.map(cell).join(',')
const header=['Date UTC','Event','Asset out','Quantity out','Asset in','Quantity in','Gross USD','Fee USD','Source','Reference','Origin']
export function csvFor(rows,swaps=[]){
  const lines=[line(header)]
  for(const r of rows){
    const incoming=['Transfer in','Buy','Yield'].includes(r.kind)
    lines.push(line([r.day,r.kind,...(incoming?['','',r.asset,r.amount]:[r.asset,r.amount,'','']),r.usd,r.fee,r.source,r.reference,'Manual']))
  }
  for(const s of swaps)lines.push(line([s.block_timestamp,'Swap',s.from_token_address,s.from_token_amount,s.to_token_address,
    s.to_token_amount,s.volume_in_usd,'',s.pool_dex,s.tx_hash,'CoinGecko Solana']))
  return lines.join('\r\n')+'\r\n'
}
const yearBounds=y=>[Date.UTC(y,0,1)/1000,Date.UTC(y+1,0,1)/1000]
export async function walletTrades({wallet,fail,cg},year) {
  if(!wallet)fail(403,'Wallet signature required')
  const [start,end]=yearBounds(year)
  const until=Math.min(end-1,Math.floor(Date.now()/1000)-3)
  const windows=[]
  for(let from=start;from<=until;from+=30*86400)windows.push({from,to:Math.min(until,from+30*86400-1)})
  const trades=new Map()
  let stopped=false
  const worker=async()=>{
    while(windows.length&&!stopped){
      const window=windows.shift()
      const seen=new Set()
      let cursor
      do{
        const result=await cg('/onchain/networks/solana/wallets/'+wallet+'/trades',{...window,cursor,per_page:300},600)
        if(!Array.isArray(result?.data))fail(502,'Wallet history unavailable')
        for(const row of result.data){
          const t=Date.parse(row?.attributes?.block_timestamp)/1000
          if(!row?.id||!Number.isFinite(t)||['from_token_address','from_token_amount','to_token_address',
            'to_token_amount','tx_hash'].some(k=>!String(row.attributes[k]??'').trim()))fail(502,'Malformed wallet history')
          if(t>=start&&t<end)trades.set(row.id,row.attributes)
        }
        if(trades.size>5000)fail(422,'Wallet export exceeds 5,000 trades')
        const next=result.meta?.next_cursor
        if(next&&(typeof next!=='string'||seen.has(next)||seen.size>=20))fail(502,'Incomplete wallet history')
        if(next)seen.add(next)
        cursor=next
      }while(cursor&&!stopped)
    }
  }
  try{await Promise.all([worker(),worker(),worker()])}finally{stopped=true}
  return [...trades.values()].sort((a,b)=>a.block_timestamp.localeCompare(b.block_timestamp))
}

export async function records(ctx){
  const {db,body:b,method,q,fail,device,wallet}=ctx
  const owner=wallet?'wallet:'+wallet:'local:'+device
  if(method==='POST'){
    if(b.remove){
      const result=db.prepare('DELETE FROM finance_entries WHERE owner=? AND id=?').run(owner,String(b.remove))
      if(!result.changes)fail(404,'Entry not found')
    }else{
      const entry=parseEntry(b,fail)
      db.prepare('INSERT INTO finance_entries VALUES(?,?,?,?,?,?,?,?,?,?)').run(owner,randomUUID(),...entry)
    }
    return {ok:true}
  }
  const year=Number(q.year||new Date().getUTCFullYear())
  if(!Number.isSafeInteger(year)||year<2009||year>new Date().getUTCFullYear())fail(400,'Invalid year')
  const rows=db.prepare('SELECT id,day,kind,asset,amount,usd,fee,source,reference FROM finance_entries WHERE owner=? AND day>=? AND day<? ORDER BY day DESC,rowid DESC').all(owner,year+'-01-01',(year+1)+'-01-01')
  if(q.export==='csv'){
    const trades=q.wallet==='true'?await walletTrades(ctx,year):[]
    return {csv:csvFor(rows,trades),manual:rows.length,trades:trades.length}
  }
  const earnings=rows.filter(r=>r.kind==='Yield')
  const monthly=Array.from({length:12},(_,i)=>{
    const credited=earnings.filter(r=>Number(r.day.slice(5,7))===i+1)
    return {month:i+1,count:credited.length,usd:credited.reduce((sum,r)=>sum+Number(r.usd),0)}
  })
  return {year,rows,monthly,gross:monthly.reduce((sum,r)=>sum+r.usd,0),unpriced:earnings.filter(r=>r.usd===null).length}
}

// Resolve by contract, never by a ticker that may describe another token.
const networks=new Map(Object.entries({
  eth:'ethereum',ethereum:'ethereum',base:'base',arbitrum:'arbitrum-one',bsc:'binance-smart-chain',
  polygon_pos:'polygon-pos',optimism:'optimistic-ethereum',avax:'avalanche'
}))
function historyPath({id,type,network,address}){
  if(type==='token'){
    if(network==='solana'&&/^[1-9A-HJ-NP-Za-km-z]{32,44}$/.test(address))
      return '/coins/solana/contract/'+address+'/market_chart'
    if(networks.has(network)&&/^0x[a-f0-9]{40}$/i.test(address))
      return '/coins/'+networks.get(network)+'/contract/'+address+'/market_chart'
  }
  if(id&&/^[a-z0-9-]+$/.test(id)){
    if(type==='coin')return '/coins/'+id+'/market_chart'
    if(type==='rwa')return '/rwas/'+id+'/market_chart'
  }
}

// Current fixed weights, common UTC closes, no imputation of missing days.
export async function historicalRisk(positions,cg){
  const selected=positions.rows.filter(r=>r.asset.type==='cash'||historyPath(r.asset)).slice(0,8)
  const today=Math.floor(Date.now()/86400000)
  const history=await Promise.all(selected.map(async r=>{
    if(r.asset.type==='cash')return {row:r,prices:null}
    const path=historyPath(r.asset)
    try{
      const series=r.asset.type==='rwa'?
        (await cg(path,{days:90},3600)).tokenized_prices:
        (await cg(path,{days:90,interval:'daily',vs_currency:'usd'},3600)).prices
      const prices=new Map()
      for(const [ts,value] of series){
        const day=Math.floor(ts/86400000)
        if(day>=today-91&&day<today&&Number.isFinite(value)&&value>0)prices.set(day,value)
      }
      return prices.size>=31?{row:r,prices}:null
    }catch{return null}
  }))
  const priced=history.filter(Boolean)
  const covered=priced.reduce((sum,x)=>sum+x.row.valueUsd,0)
  const coverage=positions.total>0?covered/positions.total:0
  if(!priced.some(x=>x.prices))return {coverage,days:0}
  const daily=[]
  for(let d=today-90;d<today;d++){
    if(priced.some(x=>x.prices&&(!x.prices.has(d)||!x.prices.has(d-1))))continue
    daily.push(priced.reduce((sum,x)=>sum+(x.prices?x.prices.get(d)/x.prices.get(d-1)-1:0)*x.row.valueUsd/covered,0))
  }
  if(daily.length<30)return {coverage,days:daily.length}
  const mean=daily.reduce((a,b)=>a+b,0)/daily.length
  const volatility=Math.sqrt(365*daily.reduce((sum,r)=>sum+(r-mean)**2,0)/(daily.length-1))
  const losses=daily.map(r=>-r).sort((a,b)=>b-a)
  const count=Math.ceil(.05*daily.length)
  return {coverage,days:daily.length,volatility,worst:Math.min(...daily),var95:Math.max(0,losses[count-1]),
    tail95:Math.max(0,losses.slice(0,count).reduce((a,b)=>a+b,0)/count),assets:priced.map(x=>x.row.asset.symbol)}
}
