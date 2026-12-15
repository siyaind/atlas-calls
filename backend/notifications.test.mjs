import test from 'node:test'
import assert from 'node:assert/strict'
import {DatabaseSync} from 'node:sqlite'
import {init as daily} from './everyday.mjs'
import {init as intel} from './intelligence.mjs'
import {compareSignal,preferences,notifications,init,dispatch} from './notifications.mjs'
import {pushConfig} from './push.mjs'

const asset={type:'coin',id:'solana',symbol:'sol',name:'Solana'}
function setup(){
 const db=new DatabaseSync(':memory:')
 daily(db);intel(db);init(db)
 db.prepare('INSERT INTO daily_assets VALUES(?,?,?,?,?)').run('one','sol',JSON.stringify(asset),1,null)
 const ctx={db,device:'one',body:{preferences:{}},method:'POST',path:'/notifications/check',q:{},fail(s,t){throw Error(t)}}
 return ctx
}
test('priorities stay within the saved installation watchlist and wallet limits',async t=>{
 const ctx=setup()
 t.after(()=>ctx.db.close())
 for(let i=0;i<6;i++){
  ctx.db.prepare('INSERT INTO daily_assets VALUES(?,?,?,?,?)').run('one','k'+i,JSON.stringify({...asset,id:'k'+i}),1,null)
  ctx.db.prepare('INSERT INTO intel_wallet VALUES(?,?,?,?)').run('one','solana','addr'+i,i)
 }
 const update=body=>notifications({...ctx,path:'/notifications/priority',body},[])
 const d=await update({coins:['solana'],wallets:['solana:addr0']})
 assert.equal(d.watch.length,5)
 assert.equal(d.wallets.length,4)
 assert.equal(d.watch[0].id,'solana')
 assert.equal(d.wallets[0].address,'addr0')
 await assert.rejects(update({coins:['unknown'],wallets:[]}))
 await assert.rejects(update({coins:[],wallets:d.addresses.map(x=>'solana:'+x.address)}))
 ctx.db.prepare("DELETE FROM intel_wallet WHERE address='addr0'").run()
 assert.equal((await notifications({...ctx,method:'GET',path:'/notifications/coverage'},[])).wallets[0].address,'addr5')
})
test('only enabled kinds, correct units, breaks only on crossings',()=>{
 const p=preferences({funding:true,levels:true,interest:true,price:'true',walletMin:-3})
 assert.equal(p.price,undefined)
 assert.equal(p.walletMin,100)
 const prev={price:20,floor:19,ceiling:21,rate:.002,oi:-2}
 const next={price:18,rate:-.001,oi:-5}
 assert.deepEqual(compareSignal(asset,null,next,p),[])
 assert.deepEqual(compareSignal(asset,prev,next,p).map(e=>e.kind),['levels','funding','interest'])
 assert.deepEqual(compareSignal(asset,next,next,p),[])
 assert.match(compareSignal(asset,prev,{price:22},p)[0].title,/resistance/)
})
test('first run, wallet threshold, news dedup and isolation',async()=>{
 const c=setup(),t=Date.now()
 c.db.prepare('INSERT INTO intel_wallet VALUES(?,?,?,?)').run('one','solana','owner',t)
 c.body.preferences={wallet:true,news:true,funding:true}
 let tick=0
 c.now=()=>t+tick*10000
 c.cg=async path=>{
   const date=new Date(c.now()-1000).toISOString()
   if(path==='/news')return [{title:tick?'A story':'Previous',url:'https://example.org/',posted_at:date}]
   if(path==='/derivatives/underlyings')return [{id:'solana',underlying_type:'coin',funding_rate:tick?.1:.02}]
   if(path.endsWith('/trades'))return {data:[90,200].map(size=>({attributes:{tx_hash:tick+'trade'+size,volume_in_usd:size,block_timestamp:date}}))}
   return {}
 }
 const first=await notifications(c,[])
 assert.deepEqual(first.missing,[])
 assert.equal(first.events.length,0)
 tick++
 const second=await notifications(c,[])
 assert.deepEqual(second.events.map(e=>e.kind).sort(),['funding','news','wallet'])
 assert.equal((await notifications(c,[])).events.length,3)
 assert.deepEqual(await notifications({...c,path:'/notifications/inbox',device:'two'},[]),{events:[]})
 c.cg=async()=>{throw Error('Unreachable')}
 assert.equal((await notifications(c,[])).missing.length,3)
 assert.equal((await notifications(c,[])).events.length,3)
 c.db.close()
})
test('rule notices survive schema upgrade, push saves before waking and drops unregistered devices',async()=>{
 const c=setup()
 c.db.exec('CREATE TABLE notices(device TEXT,id TEXT PRIMARY KEY,title TEXT,body TEXT,at INTEGER)')
 c.body.preferences={order:true,price:true}
 await notifications(c,[])
 assert.equal(c.db.prepare('SELECT count(*) AS n FROM inbox_profiles').get().n,0)
 c.db.prepare("INSERT INTO inbox_profiles VALUES ('one',?, '{}','token',0,0,?)").run(JSON.stringify(c.body.preferences),Date.now())
 const trace=[]
 c.checkpoint=async()=>trace.push('saved')
 const modules=[{checkOrders:async()=>[{title:'Limit reached',body:'Ready',kind:'order',asset}]}]
 const result=await dispatch(c,modules,async key=>{trace.push(key);return 'gone'})
 assert.deepEqual(result,{checked:1,sent:0})
 assert.deepEqual(trace,['saved','token'])
 assert.equal(c.db.prepare('SELECT token FROM inbox_profiles').get().token,null)
 const data=await notifications({...c,path:'/notifications/inbox'},[])
 assert.equal(data.events[0].asset.id,'solana')
 assert.equal(data.events[0].kind,'order')
 assert.equal(await notifications({...c,path:'/notifications/dispatch'},[]),undefined)
 c.db.close()
})
test('unattended checks report incomplete data instead of fabricating portfolio values',async()=>{
 const c=setup()
 c.wallet='signed-in'
 c.body.preferences={portfolio:true,order:true,liquidation:true}
 const report=await notifications(c,[{checkOrders:async()=>{throw Error('offline')}}])
 assert.deepEqual(report.missing.sort(),['liquidation','order','portfolio'])
 assert.deepEqual(report.events,[])
 const info=await notifications({...c,path:'/notifications/coverage',method:'GET'},[])
 assert.equal(info.solana,'')
 assert.equal(info.manual,0)
 assert.equal(info.watch[0].id,asset.id)
 c.db.prepare('UPDATE daily_assets SET quantity=2').run()
 c.body.preferences={portfolio:true}
 c.price=async()=>({usd:120})
 c.cg=async()=>{throw Error('offline')}
 assert.deepEqual((await notifications(c,[])).missing,[])
 c.price=async()=>({usd:140})
 assert.equal((await notifications(c,[])).events[0].kind,'portfolio')
 c.db.close()
})
test('push is optional and config discloses only Android client identifiers',async()=>{
 process.env.FIREBASE_SERVICE_ACCOUNT_JSON='invalid'
 assert.deepEqual(pushConfig(),{enabled:false})
 process.env.FIREBASE_SERVICE_ACCOUNT_JSON=JSON.stringify({project_id:'test',private_key:'private',client_email:'internal'})
 process.env.FIREBASE_ANDROID_APP_ID='1:123:android:abc'
 process.env.FIREBASE_ANDROID_API_KEY='android'
 assert.deepEqual(pushConfig(),{appId:'1:123:android:abc',projectId:'test',apiKey:'android',senderId:'123',enabled:true})
 const c=setup()
 c.body.pushToken='x'.repeat(52)
 assert.equal((await notifications(c,[])).registered,true)
 await notifications({...c,path:'/notifications/unregister'},[])
 assert.equal(c.db.prepare('SELECT token FROM inbox_profiles').get().token,null)
 c.db.close()
})
