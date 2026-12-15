import {refreshCalls} from './calls.mjs'
import {randomUUID} from 'node:crypto'

let settling=false
export async function settleDue(ctx){
 if(settling)return
 settling=true
 try{
   const now=ctx.now?.()??Date.now()
   const rows=ctx.db.prepare(`SELECT wallet FROM calls
     WHERE json_extract(record,'$.status')!='resolved'
      AND json_extract(record,'$.dueAt')<=?
      AND coalesce(json_extract(record,'$.retryAt'),0)<=?
      AND (json_extract(record,'$.status')='pending' OR json_extract(record,'$.dueAt')>=?)
     GROUP BY wallet ORDER BY min(coalesce(json_extract(record,'$.retryAt'),json_extract(record,'$.dueAt'))) LIMIT 10`).all(now,now,now-7*86400000)
   for(const {wallet} of rows)await refreshCalls(ctx,wallet)
 }finally{settling=false}
}

const databases=new WeakMap()
export async function notices(ctx,modules){
 const {device,db}=ctx
 if(!databases.has(db))databases.set(db,new Map())
 const running=databases.get(db)
 if(running.has(device))return running.get(device)
 db.exec('CREATE TABLE IF NOT EXISTS notices(device TEXT,id TEXT PRIMARY KEY, title TEXT,body TEXT,at INTEGER)')
 if(!db.prepare("PRAGMA table_info(notices)").all().some(x=>x.name==='payload'))db.exec("ALTER TABLE notices ADD COLUMN payload TEXT")
 const work=(async()=>{
  const checks=modules.flatMap(m=>[['whale',m.checkWhales],['rwa',m.checkPremiums],['order',m.checkOrders]]).filter(([,fn])=>fn)
  const results=await Promise.allSettled(checks.map(async ([,check])=>check({...ctx,wallet:'',actor:'device:'+device})))
  const missing=[]
  for(const [i,r] of results.entries()){
    if(r.status!=='fulfilled'||!Array.isArray(r.value)){missing.push(checks[i][0]);continue}
    if(r.value.partial)missing.push(checks[i][0])
    for(const entry of r.value.slice(0,15)){
      if(!entry?.title||!entry.body)continue
      db.prepare('INSERT INTO notices(device,id,title,body,at,payload) VALUES (?,?,?,?,?,?)').run(device,randomUUID(),String(entry.title).slice(0,100),String(entry.body).slice(0,300),Date.now(),JSON.stringify({kind:entry.kind,asset:entry.asset,orderId:entry.orderId}))
    }
  }
  db.prepare('DELETE FROM notices WHERE device=? AND id NOT IN (SELECT id FROM notices WHERE device=? ORDER BY at DESC LIMIT 40)').run(device,device)
  return {missing,events:db.prepare('SELECT id,title,body,at,payload FROM notices WHERE device=? ORDER BY at DESC LIMIT 40').all(device).map(({payload,...e})=>({...e,...JSON.parse(payload||'{}')}))}
 })()
 running.set(device,work)
 try{return await work}finally{running.delete(device)}
}
