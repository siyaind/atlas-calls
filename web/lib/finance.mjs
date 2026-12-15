import {createHash, createHmac} from 'node:crypto'
import {handle as everyday} from './everyday.mjs'
import {readBalances,exchangesFor} from './finance-connectors.mjs'
import {initRecords,records,historicalRisk} from './finance-records.mjs'

export function init(db) {
  initRecords(db)
  db.exec(`
    CREATE TABLE IF NOT EXISTS finance_snapshots (
      owner TEXT PRIMARY KEY, venue TEXT NOT NULL, balances TEXT NOT NULL, updated INTEGER NOT NULL
    );
    CREATE TABLE IF NOT EXISTS finance_pools (
      device TEXT, pool TEXT, PRIMARY KEY(device,pool)
    );
  `)
}

let yieldCache, pending
async function yields() {
  if(yieldCache?.expires>Date.now()) return yieldCache
  if(pending)return pending
  pending=(async()=>{
    const key=process.env.DEFILLAMA_API_KEY
    const r=await fetch(key?'https://pro-api.llama.fi/yields/v1/pools':'https://yields.llama.fi/pools',{
      headers:key?{'x-api-key':key}:{},signal:AbortSignal.timeout(25000),redirect:'error'
    })
    if(!r.ok)throw Error()
    const rows=(await r.json()).data
      .filter(x=>x.pool && x.symbol && x.chain && x.project && Number.isFinite(x.apy) && x.tvlUsd>0)
      .map(({pool,project,symbol,chain,apy,apyBase,apyReward,apyMean30d,tvlUsd,poolMeta,ilRisk,underlyingTokens,outlier,exposure})=>
        ({pool,project,symbol,chain,apy,apyBase,apyReward,apyMean30d,tvlUsd,poolMeta,ilRisk,underlyingTokens,outlier,exposure}))
      .sort((a,b)=>b.tvlUsd-a.tvlUsd)
    if(!rows.length)throw Error()
    yieldCache={rows,updated:Date.now(),expires:Date.now()+600000}
    return yieldCache
  })()
  try{return await pending}finally{pending=null}
}

export function comparisons(rows,pool){
  const qualified=p=>p?.exposure==='single' && p.ilRisk==='no' && !p.outlier &&
    p.underlyingTokens?.length===1 && !!p.underlyingTokens[0] && Number.isFinite(p.apyMean30d) && Number.isFinite(p.apyBase)
  if(!qualified(pool))return []
  return rows.filter(p=>qualified(p)&&p.chain===pool.chain && p.pool!==pool.pool && p.tvlUsd>=1000000 &&
    p.underlyingTokens[0]===pool.underlyingTokens[0] && p.apyMean30d>pool.apyMean30d && p.apyBase>=pool.apyBase)
    .sort((a,b)=>b.apyMean30d-a.apyMean30d).slice(0,3)
}

async function poolDetail({q,fail}){
  const {rows}=await yields().catch(()=>fail(503,'Pool data unavailable'))
  const pool=rows.find(x=>x.pool===q.pool)
  if(!pool||!/^[a-f0-9-]{36}$/i.test(pool.pool))fail(404,'Pool unavailable')
  const key=process.env.DEFILLAMA_API_KEY
  let history=[]
  try{
    const response=await fetch((key?'https://pro-api.llama.fi/yields/v1/chart/':'https://yields.llama.fi/chart/')+pool.pool,
      {headers:key?{'x-api-key':key}:{},signal:AbortSignal.timeout(12000),redirect:'error'})
    if(response.ok)history=(await response.json()).data
      .filter(r=>Number.isFinite(r.apy)&&Number.isFinite(Date.parse(r.timestamp)))
      .map(r=>({at:Date.parse(r.timestamp),apy:r.apy})).sort((a,b)=>a.at-b.at).slice(-90)
  }catch{/* Comparison remains available during history outages. */}
  return {history,alternatives:comparisons(rows,pool)}
}

async function poolList({db,device,q,fail}) {
  const saved=new Set(db.prepare('SELECT pool FROM finance_pools WHERE device=?').all(device).map(s=>s.pool))
  const query=(q.search||'').trim().toLowerCase()
  const {rows,updated}=await yields().catch(()=>fail(503,'Yield data unavailable'))
  const matches=rows.filter(x=>(q.scope==='saved'?saved.has(x.pool):q.scope==='all'||x.chain==='Solana') &&
    [x.chain,x.symbol,x.project].some(v=>v.toLowerCase().includes(query)))
  const page=Math.max(1,Math.min(10000,Math.floor(Number(q.page))||1))
  return {updated,count:matches.length,page,items:matches.slice((page-1)*60,page*60).map(x=>({...x,saved:saved.has(x.pool)}))}
}

// Kraken codes do not always match a unique listed symbol. Avoid guessing an ID.
const krakenIds=new Map(Object.entries({
  XXBT:'bitcoin',XBT:'bitcoin',BTC:'bitcoin',SOL:'solana',XETH:'ethereum',ETH:'ethereum',
  USDT:'tether',USDC:'usd-coin',XXRP:'ripple',XRP:'ripple',ADA:'cardano',DOT:'polkadot',
  XDG:'dogecoin',XXDG:'dogecoin',DOGE:'dogecoin',AVAX:'avalanche-2',LINK:'chainlink',
  XLTC:'litecoin',LTC:'litecoin',SUI:'sui',ATOM:'cosmos',TRX:'tron',ZUSD:'usd',USD:'usd'
}))
let lastNonce=0
export async function krakenBalances(key,secret) {
  const path='/0/private/Balance'
  const nonce=String(lastNonce=Math.max(Date.now(),lastNonce+1))
  const body=JSON.stringify({nonce:Number(nonce)})
  const digest=createHash('sha256').update(nonce+body).digest()
  const signature=createHmac('sha512',Buffer.from(secret,'base64')).update(path).update(digest).digest('base64')
  const result=await fetch('https://api.kraken.com'+path,{
    method:'POST',body,signal:AbortSignal.timeout(12000),redirect:'error',
    headers:{'Content-Type':'application/json','API-Key':key,'API-Sign':signature}
  })
  if(!result.ok)throw Error()
  const data=await result.json()
  if(data.error?.length||!data.result||typeof data.result!=='object')throw Error()
  return Object.entries(data.result).filter(([,v])=>Number(v)!==0).map(([code,v])=>{
    if(!Number.isFinite(Number(v)))throw Error()
    const id=krakenIds.get(code.replace(/\.(F|B|S|M)$/,''))
    return {code,id:id||null,quantity:Number(v)}
  })
}

export function parseSnapshot(csv,fail) {
  if(typeof csv!=='string'||csv.length>12000)fail(400,'Invalid snapshot')
  const rows=csv.trim().split(/\r?\n/).map(x=>x.trim()).filter(Boolean)
  if(/^id,\s*quantity$/i.test(rows[0]))rows.shift()
  if(!rows.length||rows.length>100)fail(400,'Snapshot requires 1–100 positions')
  const ids=new Set()
  return rows.map((line,i)=>{
    const [id,quantity,...extra]=line.toLowerCase().split(',').map(x=>x.trim())
    if(extra.length||!/^[a-z0-9][a-z0-9-]{0,149}$/.test(id)||!/^\d+(\.\d+)?$/.test(quantity??'')||
       !(Number(quantity)>0 && Number(quantity)<1e30)||ids.has(id))fail(400,'Invalid or duplicate position at row '+(i+1))
    ids.add(id)
    return {id,code:id,quantity:Number(quantity)}
  })
}

async function exchangePositions(snapshot,cg) {
  if(!snapshot)return []
  const rows=JSON.parse(snapshot.balances)
  const ids=[...new Set(rows.flatMap(r=>r.id&&r.id!=='usd'?[r.id]:[]))]
  const prices=ids.length?await cg('/coins/markets',{ids:ids.join(','),vs_currency:'usd',per_page:250},60).catch(()=>[]):[]
  return rows.map(({id,code,quantity})=>{
    const quote=prices.find(x=>x.id===id)
    const priceUsd=id==='usd'?1:quote?.current_price
    const asset={id:id||'',symbol:quote?.symbol?.toUpperCase()||code,name:quote?.name||code,type:id==='usd'?'cash':'coin'}
    return {asset,quantity,priceUsd:priceUsd??null,valueUsd:priceUsd>0?quantity*priceUsd:null,source:snapshot.venue}
  })
}

// Long exposures only. Keep unpriced/negative balances visible and outside scenario totals.
export function exposures(positions) {
  const groups=new Map()
  let total=0,excluded=0
  for(const {asset,valueUsd} of positions){
    if(!Number.isFinite(valueUsd)||valueUsd<=0){excluded++;continue}
    const key=asset.type==='token'?[asset.network,asset.address].join(':'):asset.type+':'+asset.id
    const row=groups.get(key)||{key,asset,valueUsd:0}
    row.valueUsd+=valueUsd
    total+=valueUsd
    groups.set(key,row)
  }
  const rows=[...groups.values()].sort((a,b)=>b.valueUsd-a.valueUsd)
  for(const r of rows)r.weight=r.valueUsd/total
  return {rows,total,excluded,hhi:Math.round(10000*rows.reduce((s,r)=>s+r.weight**2,0)),
    top3:rows.slice(0,3).reduce((s,r)=>s+r.weight,0)}
}

export async function handle(ctx){
  const {db,method,path,body,device,fail}=ctx
  const manual='csv:'+device
  const available=exchangesFor(ctx.wallet)
  const ownerFor=venue=>venue.toLowerCase()+':'+ctx.wallet
  if(method==='GET'&&path==='/finance/pool')return poolDetail(ctx)
  if(path==='/finance/records')return records(ctx)
  if(method==='GET'&&path==='/finance/risk'){
    const report=await handle({...ctx,path:'/finance'})
    return historicalRisk(report,ctx.cg)
  }
  if(method==='GET'&&path==='/finance/yields')return poolList(ctx)
  if(method==='POST'&&path==='/finance/yields'){
    if(!/^[a-f0-9-]{36}$/i.test(body.pool)||typeof body.saved!=='boolean')fail(400,'Invalid pool')
    db.prepare(body.saved?'INSERT OR IGNORE INTO finance_pools VALUES(?,?)':'DELETE FROM finance_pools WHERE device=? AND pool=?').run(device,body.pool)
    return {ok:true}
  }
  if(path!=='/finance')return
  if(method==='POST'){
    const sync=body.venue!=='CSV'
    if(sync&&!available.includes(body.venue))fail(403,'Exchange access unavailable')
    const owner=sync?ownerFor(body.venue):manual
    if(body.remove===true){
      db.prepare('DELETE FROM finance_snapshots WHERE owner=?').run(owner)
      return {ok:true}
    }
    let balances
    if(sync){
      try{
        balances=body.venue==='Kraken'?
          await krakenBalances(process.env.KRAKEN_API_KEY,process.env.KRAKEN_API_SECRET):
          await readBalances(body.venue,ctx.wallet)
      }catch{fail(502,body.venue+' sync unavailable')}
    }else balances=parseSnapshot(body.csv,fail)
    db.prepare('INSERT OR REPLACE INTO finance_snapshots VALUES(?,?,?,?)').run(owner,body.venue,JSON.stringify(balances),Date.now())
    return {ok:true}
  }
  if(method==='GET'){
    const owners=[manual,...available.map(ownerFor)]
    const snapshots=db.prepare('SELECT venue,balances,updated FROM finance_snapshots WHERE owner IN ('+owners.map(()=>'?').join(',')+')').all(...owners)
    const [portfolio,exchanges]=await Promise.all([
      everyday({...ctx,path:'/portfolio'}),
      Promise.all(snapshots.map(async s=>({venue:s.venue,updated:s.updated,items:await exchangePositions(s,ctx.cg)})))
    ])
    return {kraken:available.includes('Kraken'),available,exchanges,warning:portfolio.warning,
      ...exposures([...portfolio.positions,...exchanges.flatMap(x=>x.items)])}
  }
}
