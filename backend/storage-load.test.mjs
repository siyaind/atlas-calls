import test from 'node:test'
import assert from 'node:assert/strict'
import {registerHooks} from 'node:module'
import {mkdtempSync, readdirSync, rmdirSync} from 'node:fs'
import {join,sep} from 'node:path'
import {tmpdir} from 'node:os'
import {AsyncLocalStorage} from 'node:async_hooks'
import {setTimeout as sleep} from 'node:timers/promises'
import {SnapshotConflict,withFreshSnapshot,shortWrite,sharedRead,invalidateRead,applyBatch} from './storage.mjs'
import {DatabaseSync} from 'node:sqlite'

// Run the Vercel request handler itself. Replace only the external Blob client,
// the generated module paths and the platform-specific temporary directory.
// This test never loads .env files or reads an existing application database.
test('Vercel SQLite snapshot writes under concurrent synthetic installations',{timeout:120000},async t=>{
  const handlerURL=new URL('../web/api/index.mjs',import.meta.url).href
  const sandbox=mkdtempSync(join(tmpdir(),'atlas-snapshot-test-'))
  t.after(()=>{assert.deepEqual(readdirSync(sandbox),[]);rmdirSync(sandbox)})
  const fetch=t.mock.method(globalThis,'fetch',async()=>{throw Error('Network disabled in storage tests')})
  const blobURL='data:text/javascript,'+encodeURIComponent(`
    export class BlobPreconditionFailedError extends Error {}
    export const get=(...args)=>globalThis.__atlasOfflineBlob.get(...args)
    export const put=(...args)=>globalThis.__atlasOfflineBlob.put(...args)
  `)
  const hooks=registerHooks({
    resolve(specifier,ctx,next){
      if(specifier==='@vercel/blob')return {shortCircuit:true,url:blobURL}
      // web/sync.ps1 generates these copies. Test the working backend sources,
      // even on a checkout where the generated web/lib directory is absent.
      if(ctx.parentURL?.split('?')[0]===handlerURL && specifier.startsWith('../lib/')){
        const suffix=ctx.parentURL===handlerURL||specifier!=='../lib/storage.mjs'?'':'?remote'
        return {shortCircuit:true,url:new URL('./'+specifier.slice(7)+suffix,import.meta.url).href}
      }
      return next(specifier,ctx)
    },
    load(url,ctx,next){
      const result=next(url,ctx)
      if(url.split('?')[0]!==handlerURL)return result
      const source=Buffer.from(result.source).toString()
      assert.match(source,/const temp='\/tmp\/'/)
      assert.match(source,/from '@vercel\/blob'/)
      return {...result,source:source.replace("const temp='/tmp/'","const temp="+JSON.stringify(sandbox+sep))}
    }
  })
  t.after(()=>{hooks.deregister();delete globalThis.__atlasOfflineBlob})
  const {BlobPreconditionFailedError}=await import(blobURL)
  const {default:handler}=await import(handlerURL)
  const {default:other}=await import(handlerURL+'?other')
  const request=new AsyncLocalStorage()
  let bytes,version=0,collisions=0,writes=0,reads=0,firstRead,rejectWrite=false,uncertain=false
  let activeRetries=0,peakRetries=0
  globalThis.__atlasOfflineBlob={
    async get(key,options){
      reads++
      assert.equal(key,'state/atlas-v1.sqlite')
      assert.equal(options.access,'private')
      assert.equal(options.useCache,false)
      const record=bytes && {statusCode:200,blob:{etag:'W/"'+version+'"'},stream:new Response(bytes).body}
      const round=request.getStore().reads++
      if(round===0 && firstRead)await firstRead()
      if(round>0){
        peakRetries=Math.max(peakRetries,++activeRetries)
        // Simulate an asynchronous Blob read after capturing the version.
        await sleep(15)
      }
      return record
    },
    async put(key,data,options){
      if(request.getStore().reads>1)activeRetries--
      writes++
      assert.equal(key,'state/atlas-v1.sqlite')
      assert.equal(options.access,'private')
      assert.equal(options.addRandomSuffix,false)
      assert.equal(options.allowOverwrite,!!bytes)
      if(rejectWrite||(bytes&&options.ifMatch!=='"'+version+'"')){
        collisions++
        throw new BlobPreconditionFailedError()
      }
      bytes=Buffer.from(data)
      version++
      if(uncertain)throw Error('Acknowledgement lost after saving')
      return {etag:'"'+version+'"'}
    }
  }
  async function send(index,path='/watchlist',body,handle=handler){
    const asset={id:'coin-'+index,name:'Synthetic '+index,symbol:'T'+index,type:'coin'}
    const headers={'x-atlas-device':'synthetic-atlas-device-'+index,'x-real-ip':'192.0.2.'+(index+1)}
    const state={reads:0}
    const res={statusCode:200,setHeader(){},json(value){return value}}
    const data=await request.run(state,()=>handle({url:'/api'+path,method:'POST',headers,body:body??{asset,watched:true}},res))
    return {index,status:res.statusCode,data,reads:state.reads}
  }
  async function verify(expected,count=15){
    const before=writes,downloads=reads
    const rows=await Promise.all(Array.from({length:count},(_,i)=>send(i,'/installation/export',{})))
    for(const {index,status,data} of rows){
      assert.equal(status,200)
      assert.deepEqual(data.records.daily_assets.map(x=>x.asset.id),expected.has(index)?['coin-'+index]:[])
    }
    assert.equal(writes,before,'export reads cannot overwrite a concurrent update')
    assert.equal(reads-downloads,1,'concurrent export requests reuse a single in-flight download')
  }
  // Every initial read observes one ETag. Leave subsequent attempts ungated
  // so that retry serialization is exercised instead of imposed by the test.
  function barrier(n){
    const {promise,resolve}=Promise.withResolvers()
    return ()=>{if(--n===0)resolve();return promise}
  }
  const burst=(start,n,handle)=>Promise.all(Array.from({length:n},(_,i)=>send(start+i,undefined,undefined,handle)))
  assert.equal((await send(0)).status,200)
  const startReads=reads,startWrites=writes
  const hundred=await burst(1,100)
  assert.ok(hundred.every(r=>r.status===200))
  assert.deepEqual([reads-startReads,writes-startWrites,collisions],[7,7,0])
  const accepted=new Set([0,...hundred.map(r=>r.index)])
  await verify(accepted,101)
  // Two independent workers process 16 installations apiece. Force the
  // same first version and verify the losing writer rereads and reapplies.
  firstRead=barrier(2)
  const groups=await Promise.all([burst(101,16,handler),burst(117,16,other)])
  firstRead=undefined
  assert.ok(groups.flat().every(r=>r.status===200))
  assert.equal(collisions,1)
  assert.equal(peakRetries,1)
  assert.equal(activeRetries,0)
  for(const row of groups.flat())accepted.add(row.index)
  await verify(accepted,133)
  const mixed=await Promise.all([send(133),send(134,'/watchlist',{watched:true}),send(2,'/notifications/priority',{coins:['coin-2'],wallets:[]})])
  assert.deepEqual(mixed.map(x=>x.status),[200,400,200])
  assert.equal(mixed[2].data.watch[0].id,'coin-2')
  accepted.add(133)
  await verify(accepted,135)
  const before=writes
  assert.equal((await send(0)).status,200)
  assert.equal(writes,before,'unchanged snapshot should not write')
  rejectWrite=true
  const stale=await send(135)
  assert.equal(stale.status,409)
  assert.equal(stale.reads,3,'an independent writer can still win every comparison')
  assert.equal(writes,before+3)
  assert.equal(activeRetries,0)
  const erase=await send(0,'/installation/erase',{confirm:'ERASE'})
  assert.equal(erase.status,409)
  assert.equal(erase.reads,1,'destructive updates must not replay')
  assert.equal(writes,before+4)
  const removal=await send(0,'/watchlist',{asset:{type:'coin',id:'coin-0',name:'Synthetic 0',symbol:'T0'},watched:false})
  assert.equal(removal.status,409)
  assert.equal(removal.reads,1)
  assert.equal(writes,before+5)
  rejectWrite=false
  await verify(accepted,136)
  uncertain=true
  const lost=await send(136)
  assert.equal(lost.status,503)
  assert.equal(lost.reads,1)
  assert.equal(writes,before+6)
  uncertain=false
  accepted.add(136)
  await verify(accepted,137)
  assert.equal(fetch.mock.callCount(),0)
  t.diagnostic('100 concurrent additions in seven conditional writes. 32 more across two instances recovered after one ETag conflict. All installation exports isolated.')
})

test('separate instances cannot bypass version checks or replay financial and destructive actions',async()=>{
  // A separate module instance owns a completely independent queue.
  const other=await import('./storage.mjs?instance=second')
  const gates=Array.from({length:3},()=>Promise.withResolvers())
  const counts=[0,0,0]
  async function compete(adapter){
    let calls=0
    await assert.rejects(adapter.withFreshSnapshot('POST','/watchlist',async()=>{
      const round=calls++
      if(++counts[round]===2)gates[round].resolve()
      await gates[round].promise
      throw new adapter.SnapshotConflict()
    }),{status:409})
    assert.equal(calls,3)
  }
  await Promise.all([compete({withFreshSnapshot,SnapshotConflict}),compete(other)])
  assert.deepEqual(counts,[2,2,2])
  for(const path of ['/installation/erase','/swap/submit','/orders','/portfolio/manual','/portfolio/wallet','/alerts','/notifications/unregister']){
    let attempts=0
    await assert.rejects(withFreshSnapshot('POST',path,async()=>{attempts++;throw new SnapshotConflict()}),{status:409})
    assert.equal(attempts,1,path)
  }
  let calls=0
  assert.equal(await withFreshSnapshot('POST','/notifications/priority',async()=>{
    if(++calls===1)throw new SnapshotConflict()
    return 'saved'
  }),'saved','a failed request must not poison later retries')
})

test('bounded queue rejects overflow, then drains and accepts fresh work',async()=>{
  const commit=async batch=>batch.map(apply=>({value:apply()}))
  const results=await Promise.allSettled(Array.from({length:129},(_,i)=>shortWrite(()=>i,commit)))
  assert.deepEqual(results.slice(0,128).map(r=>r.value),Array.from({length:128},(_,i)=>i))
  assert.equal(results[128].reason.status,503)
  assert.equal(await shortWrite(()=>129,commit),129)
})

test('a completed write detaches stale readers, including requests made during an old download',async()=>{
  const old=Promise.withResolvers(),current=Promise.withResolvers()
  const earlier=sharedRead('key',()=>old.promise)
  invalidateRead('key')
  const latest=sharedRead('key',()=>current.promise)
  old.resolve('old')
  assert.equal(await earlier,'old')
  assert.equal(sharedRead('key',()=>assert.fail('duplicate read')),latest)
  current.resolve('new')
  assert.equal(await latest,'new')
  await assert.rejects(sharedRead('key',async()=>{throw Error('unavailable')}))
  assert.equal(await sharedRead('key',async()=>'recovered'),'recovered')
})

test('SQLite savepoints isolate user validation failures and roll back on internal errors',async t=>{
  const db=new DatabaseSync(':memory:')
  t.after(()=>db.close())
  db.exec('CREATE TABLE rows(id INTEGER PRIMARY KEY)')
  const put=id=>db=>db.prepare('INSERT INTO rows VALUES(?)').run(id)
  const ids=()=>db.prepare('SELECT id FROM rows ORDER BY id').all().map(r=>r.id)
  const results=await applyBatch(db,[put(1),db=>{put(2)(db);throw Object.assign(Error('invalid'),{status:400})},put(3)])
  assert.equal(results[1].error.status,400)
  assert.deepEqual(ids(),[1,3])
  await assert.rejects(applyBatch(db,[put(4),put(3)]))
  assert.deepEqual(ids(),[1,3])
})
