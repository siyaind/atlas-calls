import {createHash,randomUUID} from 'node:crypto'
import {handle as daily} from './everyday.mjs'
import {handle as intelligence} from './intelligence.mjs'
import {handle as research} from './research.mjs'
import {notices} from './tasks.mjs'
import {pushConfig,wakePhone} from './push.mjs'

const hash=x=>createHash('sha256').update(String(x)).digest('hex')
const cash=n=>n.toLocaleString('en-US',{style:'currency',currency:'USD',maximumSignificantDigits:6})
const fmt=(n,d=2)=>Number(n.toFixed(d))+'%'
const sym=a=>a.symbol.toUpperCase()
const kinds=['price','whale','rwa','order','wallet','news','levels','funding','interest','liquidation','portfolio']
const snapshotHours=24
export function init(db){
 db.exec("CREATE TABLE IF NOT EXISTS inbox_priority(device TEXT PRIMARY KEY,coins TEXT NOT NULL,wallets TEXT NOT NULL)")
 db.exec('CREATE TABLE IF NOT EXISTS inbox_profiles(device TEXT PRIMARY KEY, prefs TEXT, snapshot TEXT, token TEXT, checked INTEGER, wake INTEGER, modified INTEGER); CREATE INDEX IF NOT EXISTS by_push_check ON inbox_profiles(checked) WHERE token IS NOT NULL; CREATE TABLE IF NOT EXISTS inbox_items(device TEXT,id TEXT,at INTEGER,item TEXT,PRIMARY KEY(device,id)); CREATE INDEX IF NOT EXISTS by_inbox_date ON inbox_items(device,at)')
}
export function preferences(input={}){
 const active=kinds.filter(k=>input[k]===true)
 function number(k,fallback,min,max){
  const n=input[k]
  return typeof n==='number'&&Number.isFinite(n)&&n>=min&&n<=max?n:fallback
 }
 return {...Object.fromEntries(active.map(k=>[k,true])),walletMin:number('walletMin',100,0,1e12),
  fundingDelta:number('fundingDelta',.01,.000001,100),oiDelta:number('oiDelta',5,.01,100000),
  liquidationMin:number('liquidationMin',100000,1,1e12),valueDelta:number('valueDelta',3,.01,100000)}
}
export function compareSignal(asset,prev,current,p){
 const result=[]
 if(!prev)return result
 function add(kind,what,body){result.push({kind,title:sym(asset)+' · '+what,body,asset})}
 if(p.levels&&prev.price>0&&current.price>0){
  if(prev.floor>0&&prev.price>=prev.floor&&current.price<prev.floor)add('levels','Below support',cash(current.price)+' · 7d level '+cash(prev.floor))
  if(prev.ceiling>0&&prev.price<=prev.ceiling&&current.price>prev.ceiling)add('levels','Above resistance',cash(current.price)+' · 7d level '+cash(prev.ceiling))
 }
 if(p.funding&&Number.isFinite(prev.rate)&&Number.isFinite(current.rate)&&
   (Math.abs(prev.rate-current.rate)>=p.fundingDelta||(prev.rate*current.rate<0))){
  add('funding','Funding changed',fmt(prev.rate,6)+' → '+fmt(current.rate,6)+' · reported rate')
 }
 if(p.interest&&Number.isFinite(prev.oi)&&Number.isFinite(current.oi)&&Math.abs(current.oi)>=p.oiDelta&&
  (Math.abs(prev.oi)<p.oiDelta||Math.sign(prev.oi)!==Math.sign(current.oi))){
   add('interest','Open interest',fmt(current.oi)+' in 1h')
 }
 return result
}
const asDevice=(ctx,path,body={})=>({...ctx,wallet:'',token:'',actor:'device:'+ctx.device,path,method:'POST',q:{},body})
function tokenLabel(t){return t?.symbol||t?.address?.slice(0,5)||''}
function coverage({db,device}){
 const watch=db.prepare('SELECT asset FROM daily_assets WHERE device=? AND watched=1 ORDER BY rowid DESC').all(device).map(x=>JSON.parse(x.asset))
 const listed=watch.filter(a=>a.type==='coin'&&a.id)
 const tracked=db.prepare('SELECT network,address FROM intel_wallet WHERE device=? ORDER BY added DESC').all(device)
 const solana=db.prepare('SELECT address FROM daily_wallet WHERE device=?').get(device)?.address||''
 const evm=db.prepare('SELECT address FROM daily_evm WHERE device=?').get(device)?.address||''
 const manual=db.prepare('SELECT count(*) AS n FROM daily_assets WHERE device=? AND quantity IS NOT NULL').get(device).n
 const pins=db.prepare('SELECT coins,wallets FROM inbox_priority WHERE device=?').get(device)
 const coinIds=new Set(JSON.parse(pins?.coins||'[]'))
 const walletIds=new Set(JSON.parse(pins?.wallets||'[]'))
 const ordered=(items,has)=>items.map(a=>({...a,pinned:has(a)})).sort((a,b)=>Number(b.pinned)-Number(a.pinned))
 const coins=ordered(listed,x=>coinIds.has(x.id))
 const addresses=ordered(tracked,x=>walletIds.has(x.network+':'+x.address))
 return {total:watch.length,listed:listed.length,watch:coins.slice(0,5),tracked:tracked.length,wallets:addresses.slice(0,4),solana,evm,manual,coins,addresses}
}
function priority(ctx){
 const {db,body,device,fail}=ctx
 const d=coverage(ctx)
 const coins=new Set(d.coins.map(x=>x.id))
 const addresses=new Set(d.addresses.map(x=>x.network+':'+x.address))
 const valid=(list,allowed,max)=>Array.isArray(list)&&list.length<=max&&list.every(k=>allowed.has(k))
 if(!valid(body.coins,coins,5)||!valid(body.wallets,addresses,4))fail(400,'Refresh coverage before saving')
 db.prepare('INSERT INTO inbox_priority VALUES(?,?,?) ON CONFLICT(device) DO UPDATE SET coins=excluded.coins,wallets=excluded.wallets WHERE coins<>excluded.coins OR wallets<>excluded.wallets')
   .run(device,JSON.stringify([...new Set(body.coins)]),JSON.stringify([...new Set(body.wallets)]))
 return coverage(ctx)
}
export async function collect(ctx,modules,p,previous,now){
 const {db,device}=ctx
 const next={},events=[],missing=new Set()
 const jobs=[]
 const record=(e,id=randomUUID())=>events.push({...e,id,at:e.at||now})
 function job(name,fn){
  jobs.push(Promise.resolve().then(fn).catch(()=>missing.add(name)))
 }
 const {watch,wallets,manual,solana,evm}=coverage(ctx)
 if(!watch.length){
   if(p.levels)missing.add('levels')
   if(p.news)missing.add('news')
   if(p.funding||p.interest)missing.add('derivatives')
 }
 if(p.price)job('price',async()=>{
   const report=await daily(asDevice(ctx,'/alerts/evaluate'))
   if(report.unavailable)missing.add('price')
   for(const e of report.events)record({...e,kind:'price',
    title:sym(e.asset)+' '+(e.direction==='above'?'≥ ':'≤ ')+cash(e.target),body:cash(e.price)+' · CoinGecko'},e.id)
 })
 if(p.whale||p.rwa||p.order)job('rules',async()=>{
   const filters=modules.map(m=>({checkWhales:p.whale&&m.checkWhales,checkPremiums:p.rwa&&m.checkPremiums,checkOrders:p.order&&m.checkOrders}))
   const report=await notices(ctx,filters)
   for(const kind of report.missing)missing.add(kind)
   for(const e of report.events){
    const kind=e.kind||(/swap due|limit reached/i.test(e.title)?'order':/discount|premium/i.test(e.title)?'rwa':'whale')
    if(p[kind])record({...e,kind},e.id)
   }
 })
 if(p.wallet){
  if(!wallets.length)missing.add('wallet')
  for(const w of wallets)job('wallet',async()=>{
    const key=w.network+':'+w.address
    const old=previous[key]
    next[key]=old
    const d=await intelligence(asDevice(ctx,'/intelligence/wallet',{...w,widget:true}))
    const ids=[]
    for(const t of d.trades){
     const at=Date.parse(t.time)
     if(!t.hash||!Number.isFinite(at)||at>now+60000)continue
     const id=hash([key,t.hash,t.index,t.from?.address,t.to?.address,t.from?.amount,t.to?.amount].join('/'))
     ids.push(id)
     if(!old||old.ids.includes(id)||at<old.since||at<now-86400000||!Number.isFinite(t.value)||t.value<p.walletMin)continue
     const pair=t.from&&t.to?tokenLabel(t.from)+' → '+tokenLabel(t.to):t.side||'Swap'
     record({kind:'wallet',at,title:'Wallet · '+pair,body:w.address.slice(0,4)+'…'+w.address.slice(-4)+' · '+cash(t.value)+' · '+w.network,wallet:key},id)
    }
    next[key]={since:old?.since||now,ids:[...new Set([...ids,...old?.ids||[]])].slice(0,60)}
  })
 }
 if(p.portfolio)job('portfolio',async()=>{
   // Background workers cannot use an interactive login. Never count the
   // absence of saved holdings as a zero-balance market observation.
   if(!manual&&!solana&&!evm)throw Error('No saved holdings')
   next.portfolio=previous.portfolio
   const d=await daily({...asDevice(ctx,'/portfolio'),method:'GET',q:{widget:'true'}})
   if(d.warning||d.unpriced||!d.positions.length||!Number.isFinite(d.totalUsd))throw Error('Incomplete portfolio')
   const scope=hash(JSON.stringify([d.watch,d.evm]))
   const old=previous.portfolio
   if(old?.scope===scope&&old.usd>0){
    const change=(d.totalUsd-old.usd)*100/old.usd
    if(Math.abs(change)>=p.valueDelta)record({kind:'portfolio',title:'Portfolio value '+fmt(change),
      body:cash(old.usd)+' → '+cash(d.totalUsd)+' · includes balance changes'})
   }
   next.portfolio={usd:d.totalUsd,scope}
 })
 if(p.news)for(const asset of watch)job('news',async()=>{
   const key='news:'+asset.id,old=previous[key]
   next[key]=old
   const d=await intelligence(asDevice(ctx,'/intelligence/pulse',{asset,widget:true}))
   const ids=[]
   for(const story of d.headlines){
    const at=Date.parse(story.date)
    const id=hash('news:'+story.title.toLowerCase().replace(/[^\p{L}\p{N}]+/gu,' ').trim())
    ids.push(id)
    if(!old||old.ids.includes(id)||at<old.since||at<now-86400000||at>now+60000)continue
    record({kind:'news',at,title:sym(asset)+' · '+(story.source||'News'),body:story.title.slice(0,250),asset,url:story.url},id)
   }
   next[key]={since:old?.since||now,ids:[...new Set([...ids,...old?.ids||[]])].slice(0,80)}
 })
 if(p.levels)for(const asset of watch)job('levels',async()=>{
   const key='chart:'+asset.id
   next[key]=previous[key]
   const d=await research({...ctx,method:'GET',path:'/research',q:{type:'coin',id:asset.id,days:'7'}})
   if(!d.analysis?.asOf||!(d.price>0))throw Error('No recent levels')
   const sample={price:d.price,floor:d.analysis.support?.low,ceiling:d.analysis.resistance?.high}
   for(const e of compareSignal(asset,previous[key],sample,p))record(e)
   next[key]=sample
 })
 if((p.funding||p.interest)&&watch.length)job('derivatives',async()=>{
   for(const asset of watch)next['perps:'+asset.id]=previous['perps:'+asset.id]
   const data=await ctx.cg('/derivatives/underlyings',{coin_ids:watch.map(a=>a.id).join(','),underlying_type:'coin',per_page:250},90)
   for(const asset of watch){
    const s=data.find(x=>x.underlying_type==='coin'&&x.id===asset.id)
    if(!s||p.funding&&!Number.isFinite(s.funding_rate)||p.interest&&!Number.isFinite(s.open_interest_change_percentage_1h)){missing.add('derivatives');continue}
    const key='perps:'+asset.id,sample={rate:s.funding_rate,oi:s.open_interest_change_percentage_1h}
    for(const e of compareSignal(asset,previous[key],sample,p))record(e)
    next[key]=sample
   }
 })
 // This stream exists only while its chart is subscribed. An old client
 // requesting unattended delivery must get an explicit coverage failure.
 if(p.liquidation)missing.add('liquidation')
 await Promise.all(jobs)
 return {next,events,missing:[...missing]}
}

const active=new WeakMap()
async function run(ctx,modules,p,token,background){
 const {db,device}=ctx
 const now=ctx.now?.()??Date.now()
 const row=db.prepare('SELECT * FROM inbox_profiles WHERE device=?').get(device)
 const old=row?JSON.parse(row.snapshot):{}
 const {next,events,missing}=await collect(ctx,modules,p,old,now)
 // Idle clients with only ordinary price/order checks need no snapshot.
 // Avoid rewriting the shared production database on every empty poll.
 if(!row&&!token&&!events.length&&!Object.keys(next).length)return {events:[],missing,wake:0}
 let wake=row?.wake??0
 const store=db.prepare('INSERT OR IGNORE INTO inbox_items VALUES (?,?,?,?)')
 for(const item of events){
   if(item.at<now-7*86400000)continue
   const added=store.run(device,item.id,item.at,JSON.stringify(item))
   if(background&&added.changes&&item.at>now-snapshotHours*3600000)wake=1
 }
 db.prepare('DELETE FROM inbox_items WHERE device=? AND (at<? OR id NOT IN (SELECT id FROM inbox_items WHERE device=? ORDER BY at DESC LIMIT 120))')
   .run(device,now-7*86400000,device)
 if(!background)wake=0
 const prefs=JSON.stringify(p),snapshot=JSON.stringify(next)
 // No scheduled work depends on checked when push is off. Refresh the
 // retention window daily and persist any state changes immediately.
 if(token||!row||row.token||row.wake!==wake||row.prefs!==prefs||row.snapshot!==snapshot||now-row.modified>=86400000)
   db.prepare('INSERT OR REPLACE INTO inbox_profiles VALUES (?,?,?,?,?,?,?)').run(device,prefs,snapshot,token,now,wake,background?row.modified:now)
 return {events:read(db,device),missing,wake}
}
function read(db,device){
 return db.prepare('SELECT item FROM inbox_items WHERE device=? ORDER BY at DESC LIMIT 120').all(device).map(x=>JSON.parse(x.item))
}
async function exclusive(ctx,fn){
 if(!active.has(ctx.db))active.set(ctx.db,new Set())
 const locks=active.get(ctx.db)
 if(locks.has(ctx.device))ctx.fail(409,'Check in progress')
 locks.add(ctx.device)
 try{return await fn()}finally{locks.delete(ctx.device)}
}
export async function notifications(ctx,modules){
 const {db,device,body,path,method}=ctx
 if(path==='/notifications/config'&&method==='GET')return pushConfig()
 if(path==='/notifications/coverage'&&method==='GET')return coverage(ctx)
 if(method!=='POST')return
 if(path==='/notifications/priority')return priority(ctx)
 if(path==='/notifications/inbox')return {events:read(db,device)}
 if(path==='/notifications/unregister')return exclusive(ctx,async()=>{
  db.prepare('UPDATE inbox_profiles SET token=NULL,wake=0 WHERE device=?').run(device)
  return {ok:true}
 })
 if(path!=='/notifications/check')return
 const token=pushConfig().enabled&&typeof body.pushToken==='string'&&/^[A-Za-z0-9_:-]{50,512}$/.test(body.pushToken)?body.pushToken:null
 return exclusive(ctx,async()=>({...await run(ctx,modules,preferences(body.preferences||{}),token,false),registered:!!token}))
}
export async function dispatch(ctx,modules,send=wakePhone){
 const {db}=ctx
 const now=ctx.now?.()??Date.now()
 db.prepare('DELETE FROM inbox_items WHERE at<?').run(now-7*86400000)
 db.prepare('DELETE FROM inbox_profiles WHERE modified<?').run(now-30*86400000)
 const rows=db.prepare('SELECT * FROM inbox_profiles WHERE token IS NOT NULL AND modified>? AND (wake=1 OR checked<?) ORDER BY checked LIMIT 5').all(now-30*86400000,now-60000)
 const ready=[]
 for(const r of rows){
  const child={...ctx,device:r.device,actor:'device:'+r.device,wallet:'',token:''}
  try{
   const d=await exclusive(child,()=>run(child,modules,JSON.parse(r.prefs),r.token,true))
   if(d.wake)ready.push(r)
  }catch{
   // A permanently bad profile must not occupy a slot every cron cycle.
   db.prepare('UPDATE inbox_profiles SET checked=? WHERE device=? AND checked=?').run(now,r.device,r.checked)
  }
 }
 // Save events before requesting delivery. A retry may wake the phone twice,
 // but the inbox deduplicates the server IDs.
 await ctx.checkpoint?.()
 const sent=await Promise.allSettled(ready.map(async r=>{
   const status=await send(r.token)
   if(status==='gone')db.prepare('UPDATE inbox_profiles SET token=NULL,wake=0 WHERE device=? AND token=?').run(r.device,r.token)
   if(status==='ok')db.prepare('UPDATE inbox_profiles SET wake=0 WHERE device=? AND token=?').run(r.device,r.token)
   return status
 }))
 return {checked:rows.length,sent:sent.filter(x=>x.value==='ok').length}
}
