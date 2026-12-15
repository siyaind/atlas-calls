import test from 'node:test'
import assert from 'node:assert/strict'
import {DatabaseSync} from 'node:sqlite'
import {handle} from './installation.mjs'
import {SnapshotConflict,withFreshSnapshot} from './storage.mjs'

test('export and confirmed erasure isolate installation data and preserve wallet records',async t=>{
 const db=new DatabaseSync(':memory:')
 t.after(()=>db.close())
 for(const name of ['everyday','notifications','intelligence','rwa-insights','finance','swap-plans','calls']){
   const mod=await import('./'+name+'.mjs')
   await mod.init?.(db)
 }
 db.exec('CREATE TABLE sessions(hash TEXT PRIMARY KEY,device TEXT,wallet TEXT,expiry INTEGER);CREATE TABLE proposals(id TEXT PRIMARY KEY,expires INTEGER,data TEXT)')
 const a='device-a'.repeat(4),b='device-b'.repeat(4)
 for(const device of [a,b]){
   db.prepare('INSERT INTO sessions VALUES(?,?,?,?)').run('secret-'+device,device,'wallet',123)
   db.prepare('INSERT INTO inbox_profiles VALUES(?,?,?,?,?,?,?)').run(device,'{"price":true}','{}','secret-token',123,0,123)
   db.prepare('INSERT INTO daily_wallet VALUES(?,?)').run(device,device===a?'mine':'other')
   db.prepare('INSERT INTO proposals VALUES(?,?,?)').run(device,1,JSON.stringify({actor:'device:'+device}))
   db.prepare('INSERT INTO finance_snapshots VALUES(?,?,?,?)').run('csv:'+device,'csv','[]',1)
 }
 db.prepare('INSERT INTO finance_snapshots VALUES(?,?,?,?)').run('kraken:wallet','kraken','[]',1)
 const ctx={db,method:'POST',device:a,fail(status,message){throw Object.assign(Error(message),{status})}}
 const exported=handle({...ctx,path:'/installation/export'})
 assert.equal(exported.records.daily_wallet[0].address,'mine')
 assert.equal(exported.records.inbox_profiles[0].prefs.price,true)
 assert.doesNotMatch(JSON.stringify(exported),/device-a|device-b|secret|kraken|other/)
 const erase={...ctx,path:'/installation/erase'}
 assert.throws(()=>handle(erase),{status:400})
 assert.throws(()=>handle({...erase,device:'',body:{confirm:'ERASE'}}),{status:401})
 assert.equal(db.prepare('SELECT count(*) n FROM sessions').get().n,2)
 assert.deepEqual(handle({...erase,body:{confirm:'ERASE'}}),{ok:true})
 for(const table of ['daily_wallet','inbox_profiles','sessions']){
   assert.deepEqual(db.prepare('SELECT device FROM '+table).all().map(row=>row.device),[b])
 }
 assert.deepEqual(db.prepare('SELECT id FROM proposals').all().map(row=>row.id),[b])
 assert.deepEqual(db.prepare('SELECT owner FROM finance_snapshots ORDER BY owner').all().map(row=>row.owner),['csv:'+b,'kraken:wallet'])
})

test('replays only confirmed storage conflicts with a bounded, explicit allowlist',async()=>{
 let n=0
 assert.equal(await withFreshSnapshot('POST','/watchlist',async()=>{
   if(!n++)throw new SnapshotConflict()
   return 'fresh'
 }),'fresh')
 n=0
 await assert.rejects(withFreshSnapshot('POST','/notifications/check',async()=>{n++;throw new SnapshotConflict()}),{status:409})
 assert.equal(n,3)
 for(const path of ['/swap/execute','/auth/login','/calls/sign','/installation/erase','/notifications/dispatch','/unknown']){
   n=0
   await assert.rejects(withFreshSnapshot('POST',path,async()=>{n++;throw new SnapshotConflict()}),{status:409})
   assert.equal(n,1)
 }
 n=0
 await assert.rejects(withFreshSnapshot('POST','/alerts',async()=>{n++;throw Object.assign(Error('Business conflict'),{status:409})}),/Business conflict/)
 assert.equal(n,1)
})
