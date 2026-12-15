import {BlobPreconditionFailedError,get,put} from '@vercel/blob'
import {SnapshotConflict,withFreshSnapshot,sharedRead,invalidateRead,batchable,shortWrite,applyBatch} from '../lib/storage.mjs'
import * as installation from '../lib/installation.mjs'
import {authorizeScheduler} from '../lib/scheduler.mjs'
import {DatabaseSync} from 'node:sqlite'
import {readFileSync,writeFileSync,unlinkSync} from 'node:fs'
import {randomUUID,randomBytes,createHash} from 'node:crypto'
import {cg,price,ai,fail} from '../lib/data.mjs'
import {thumbnail} from '../lib/images.mjs'
import {notices,settleDue} from '../lib/tasks.mjs'
import * as inbox from '../lib/notifications.mjs'
import * as research from '../lib/research.mjs'
import * as calls from '../lib/calls.mjs'
import * as everyday from '../lib/everyday.mjs'
import * as intelligence from '../lib/intelligence.mjs'
import * as rwa from '../lib/rwa.mjs'
import * as community from '../lib/community.mjs'
import * as finance from '../lib/finance.mjs'
import * as swap from '../lib/swap.mjs'
import * as stream from '../lib/stream.mjs'
import * as articles from '../lib/articles.mjs'
import * as orders from '../lib/orders.mjs'
import * as personal from '../lib/personal.mjs'
import * as discovery from '../lib/discovery.mjs'
const modules=[research,calls,everyday,intelligence,rwa,community,finance,swap,stream,articles,orders,personal,discovery]
const hash=s=>createHash('sha256').update(s).digest('hex')
const stateless=new Set(['/health','/today','/research','/search','/markets','/ticks','/scan','/article','/brief','/rwa','/rwa/history','/swap/assets','/swap/bridge','/swap/mint','/calls/replay'])
stateless.add('/discover')
stateless.add('/swap/status')
stateless.add('/swap/reconcile')
stateless.add('/notifications/config')
stateless.add('/intelligence/unlocks')
const counts=new Map()
async function download(store){
 const prior=await get(store,{access:'private',useCache:false})
 if(!prior)return
 if(prior.statusCode!==200||!prior.blob?.etag)fail(503,'Storage unavailable')
 const bytes=Buffer.from(await new Response(prior.stream).arrayBuffer())
 if(!bytes.length)fail(503,'Storage unavailable')
 return {etag:prior.blob.etag.replace(/^W[/]/,''),bytes}
}
function checkRate(req){
 const ip=req.headers['x-real-ip']||req.headers['x-forwarded-for']?.split(',')[0]||'anonymous'
 const slot=Math.floor(Date.now()/60000)
 if(counts.size>5000)counts.clear()
 const entry=counts.get(ip)
 if(entry?.slot!==slot)counts.set(ip,{slot,n:1})
 else if(++entry.n>100)fail(429,'Too many requests')
}
export default async function handler(req,res){
 const temp='/tmp/'+randomUUID()+'.sqlite'
 let db
 res.setHeader('Cache-Control','no-store')
 try{
  const url=new URL(req.url,'https://atlascalls.xyz')
  const q=Object.fromEntries(url.searchParams)
  const path='/'+(req.query?.atlasroute||q.atlasroute||url.pathname.slice(5))
  delete q.atlasroute
  const method=req.method
  if(!['GET','POST'].includes(method)||req.headers.origin&&!['https://atlascalls.xyz','https://atlas-calls-two.vercel.app'].includes(req.headers.origin))fail(403,'Unsupported request')
  if(path==='/health')return res.json({ok:true,build:2,release:'1.8.0',androidBuild:14,modules:modules.length,market:!!process.env.COINGECKO_API_KEY,storage:!!process.env.BLOB_READ_WRITE_TOKEN})
  if(path==='/icon'){
   const icon=await thumbnail(q.url).catch(()=>null)
   if(!icon)fail(404,'Image unavailable')
   res.setHeader('Content-Type',icon.mime);res.setHeader('Cache-Control','public,max-age=86400')
   return res.end(icon.data)
  }
  checkRate(req)
  const delivering=path==='/notifications/dispatch'
  const scheduled=path==='/settle'||delivering
  if(scheduled&&!await authorizeScheduler(method,path,req.headers.authorization,process.env.CRON_SECRET))fail(401,'Unauthorized')
  const device=scheduled?'scheduled-settlement':req.headers['x-atlas-device']
  if(!/^[a-zA-Z0-9_-]{20,128}$/.test(device||''))fail(401,'Unknown device')
  const body=req.body||{}
  if(typeof body!=='object'||Array.isArray(body)||JSON.stringify(body).length>192000)fail(400,'Invalid request')
  const token=scheduled?'':(req.headers.authorization||'').replace(/^Bearer /,'')
  const store='state/atlas-v1.sqlite'
  const preview=path==='/swap/quote'&&body.preview===true&&!token&&!body.plan
  const personalAsk=path==='/discover'&&body.mode==='ask'&&discovery.personalQuery(body.query)
  const publicWidget=body.widget===true&&['/intelligence/pulse','/intelligence/perps'].includes(path)
  const persist=personalAsk||(!stateless.has(path)&&!preview&&!publicWidget&&!(path==='/swap/readiness'&&!token))
  const readOnly=['/installation/export','/notifications/coverage','/notifications/inbox','/swap/readiness',
    '/intelligence/wallets','/intelligence/wallet','/rwa/compare'].includes(path)||(method==='GET'&&path==='/watchlist')
  if(personalAsk)res.setHeader('Cache-Control','private, no-store')
  const quick=batchable(method,path,body,token)
  const replay=quick||(!token&&method==='GET'&&['/portfolio','/alerts'].includes(path))
  const perform=batch=>withFreshSnapshot(method,path,async()=>{
  // Each replay starts from fresh bytes and revalidates the original session.
  if(db){db.close();db=undefined;unlinkSync(temp)}
  let wallet='',etag,initial
  if(persist){
   const prior=await (readOnly?sharedRead(store,()=>download(store)):download(store))
   if(prior){
    etag=prior.etag
    if(!readOnly)initial=hash(prior.bytes)
    writeFileSync(temp,prior.bytes)
   }
  }
  db=new DatabaseSync(persist?temp:':memory:')
  db.exec('PRAGMA foreign_keys=ON;CREATE TABLE IF NOT EXISTS sessions(hash TEXT PRIMARY KEY,device TEXT,wallet TEXT,expiry INTEGER);CREATE TABLE IF NOT EXISTS proposals(id TEXT PRIMARY KEY,expires INTEGER,data TEXT)')
  for(const mod of modules)await mod.init?.(db)
  inbox.init(db)
  if(token&&persist){
    wallet=db.prepare('SELECT wallet FROM sessions WHERE hash=? AND device=? AND expiry>?').get(hash(token),device,Date.now())?.wallet
    if(!wallet)fail(401,'Wallet session expired')
  }
  const save=async()=>{
   if(!persist||readOnly)return
   const data=readFileSync(temp)
   const digest=hash(data)
   if(initial===digest)return
   const saved=await put(store,data,{access:'private',addRandomSuffix:false,allowOverwrite:!!etag,...etag&&{ifMatch:etag},contentType:'application/octet-stream'}).catch(e=>{
     if(e instanceof BlobPreconditionFailedError)throw new SnapshotConflict()
     console.error('storage write',e.name)
     fail(503,'Storage unavailable')
   }).finally(()=>invalidateRead(store))
   if(!saved?.etag)fail(503,'Storage acknowledgement unavailable')
   etag=saved.etag.replace(/^W[/]/,'');initial=digest
  }
  if(batch){
    const results=await applyBatch(db,batch)
    if(results.some(r=>!r.error))await save()
    return results
  }
  const createSession=address=>{
   const id=randomBytes(32).toString('hex')
   db.prepare('DELETE FROM sessions WHERE expiry<=? OR device=?').run(Date.now(),device)
   db.prepare('INSERT INTO sessions VALUES(?,?,?,?)').run(hash(id),device,address,Date.now()+86400000)
   return id
  }
  const ctx={db,path,q,method,body,wallet,actor:wallet?'wallet:'+wallet:'device:'+device,device,token,createSession,cg,price,ai,fail,checkpoint:save}
  let result
  if(delivering)result=await inbox.dispatch(ctx,modules)
  else if(path.startsWith('/installation/'))result=installation.handle(ctx)
  else if(path.startsWith('/notifications/'))result=await inbox.notifications(ctx,modules)
  else if(scheduled){
    await settleDue(ctx)
    result={ok:true}
  }else if(path==='/auth/logout'&&method==='POST'){
    db.prepare('DELETE FROM sessions WHERE hash=? AND device=?').run(hash(token),device)
    result={ok:true}
  }else if(path==='/notices'&&method==='POST')result=await notices(ctx,modules)
  else for(const mod of modules){result=await mod.handle(ctx);if(result!==undefined)break}
  if(result===undefined)fail(404,'Unavailable')
  await save()
  return result
  },{replay})
  const response=quick?await shortWrite(db=>{
    const own={db,path,method,device,body,fail}
    return path==='/watchlist'?everyday.handle(own):inbox.notifications(own,modules)
  },perform):await perform()
  if(method==='GET'&&['/today','/research','/markets','/rwa'].includes(path))res.setHeader('Cache-Control','public,s-maxage=45,stale-while-revalidate=30')
  return res.json(response)
 }catch(e){
   const status=Number.isInteger(e.status)&&e.status>=400&&e.status<=599?e.status:500
   if(status===500)console.error(e.name,e.code,e.stack?.split('\n')[1]?.slice(0,160))
   res.statusCode=status;return res.json({error:status===500?'Service unavailable':e.message})
 }finally{db?.close();try{unlinkSync(temp)}catch{}}
}
