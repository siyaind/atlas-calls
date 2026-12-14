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
      AND json_extract(record,'$.dueAt')>=?
     GROUP BY wallet ORDER BY min(coalesce(json_extract(record,'$.retryAt'),0)) LIMIT 10`).all(now,now,now-86400000)
   for(const {wallet} of rows)await refreshCalls(ctx,wallet)
 }finally{settling=false}
}

const running=new Map()
export async function notices(ctx,modules){
 const {device,db}=ctx
 if(running.has(device))return running.get(device)
 db.exec('CREATE TABLE IF NOT EXISTS notices(device TEXT,id TEXT PRIMARY KEY, title TEXT,body TEXT,at INTEGER)')
 const work=(async()=>{
  const checks=modules.flatMap(m=>[m.checkWhales,m.checkPremiums,m.checkOrders]).filter(Boolean)
  const results=await Promise.allSettled(checks.map(check=>check({...ctx,wallet:'',actor:'device:'+device})))
  for(const r of results){
    if(r.status!=='fulfilled'||!Array.isArray(r.value))continue
    for(const entry of r.value.slice(0,15)){
      if(!entry?.title||!entry.body)continue
      db.prepare('INSERT INTO notices VALUES (?,?,?,?,?)').run(device,randomUUID(),String(entry.title).slice(0,100),String(entry.body).slice(0,300),Date.now())
    }
  }
  db.prepare('DELETE FROM notices WHERE device=? AND id NOT IN (SELECT id FROM notices WHERE device=? ORDER BY at DESC LIMIT 40)').run(device,device)
  return {events:db.prepare('SELECT id,title,body,at FROM notices WHERE device=? ORDER BY at DESC LIMIT 40').all(device)}
 })()
 running.set(device,work)
 try{return await work}finally{running.delete(device)}
}
