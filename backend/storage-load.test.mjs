import test from 'node:test'
import assert from 'node:assert/strict'
import {registerHooks} from 'node:module'
import {mkdtempSync, readdirSync, rmdirSync} from 'node:fs'
import {join,sep} from 'node:path'
import {tmpdir} from 'node:os'
import {AsyncLocalStorage} from 'node:async_hooks'
import {setTimeout as sleep} from 'node:timers/promises'
import {SnapshotConflict,withFreshSnapshot} from './storage.mjs'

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
      if(ctx.parentURL===handlerURL && specifier.startsWith('../lib/'))
        return {shortCircuit:true,url:new URL('./'+specifier.slice(7),import.meta.url).href}
      return next(specifier,ctx)
    },
    load(url,ctx,next){
      const result=next(url,ctx)
      if(url!==handlerURL)return result
      const source=Buffer.from(result.source).toString()
      assert.match(source,/const temp='\/tmp\/'/)
      assert.match(source,/from '@vercel\/blob'/)
      return {...result,source:source.replace("const temp='/tmp/'","const temp="+JSON.stringify(sandbox+sep))}
    }
  })
  t.after(()=>{hooks.deregister();delete globalThis.__atlasOfflineBlob})
  const {BlobPreconditionFailedError}=await import(blobURL)
  const {default:handler}=await import(handlerURL)
  const request=new AsyncLocalStorage()
  let bytes,version=0,collisions=0,writes=0,firstRead,rejectWrite=false
  let activeRetries=0,peakRetries=0
  globalThis.__atlasOfflineBlob={
    async get(key,options){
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
      return {etag:'"'+(++version)+'"'}
    }
  }
  async function send(index,path='/watchlist',body){
    const asset={id:'coin-'+index,name:'Synthetic '+index,symbol:'T'+index,type:'coin'}
    const headers={'x-atlas-device':'synthetic-atlas-device-'+index,'x-real-ip':'192.0.2.'+(index+1)}
    const state={reads:0}
    const res={statusCode:200,setHeader(){},json(value){return value}}
    const data=await request.run(state,()=>handler({url:'/api'+path,method:'POST',headers,body:body??{asset,watched:true}},res))
    return {index,status:res.statusCode,data,reads:state.reads}
  }
  async function verify(expected,count=15){
    const before=writes
    const rows=await Promise.all(Array.from({length:count},(_,i)=>send(i,'/installation/export',{})))
    for(const {index,status,data} of rows){
      assert.equal(status,200)
      assert.deepEqual(data.records.daily_assets.map(x=>x.asset.id),expected.has(index)?['coin-'+index]:[])
    }
    assert.equal(writes,before,'export reads cannot overwrite a concurrent update')
  }
  // Every initial read observes one ETag. Leave subsequent attempts ungated
  // so that retry serialization is exercised instead of imposed by the test.
  function barrier(n){
    const {promise,resolve}=Promise.withResolvers()
    return ()=>{if(--n===0)resolve();return promise}
  }
  async function burst(start,n){
    firstRead=barrier(n)
    try{return await Promise.all(Array.from({length:n},(_,i)=>send(start+i)))}
    finally{firstRead=undefined}
  }
  assert.equal((await send(0)).status,200)
  const two=await burst(1,2)
  assert.deepEqual(two.map(r=>r.status),[200,200])
  assert.deepEqual(two.map(r=>r.reads).sort(),[1,2])
  assert.equal(collisions,1)
  const accepted=new Set([0,1,2])
  await verify(accepted,3)
  const twelve=await burst(3,12)
  assert.ok(twelve.every(r=>r.status===200))
  assert.equal(twelve.filter(r=>r.reads===1).length,1)
  assert.equal(twelve.filter(r=>r.reads===2).length,11)
  assert.equal(collisions,1+11)
  assert.equal(peakRetries,1)
  assert.equal(activeRetries,0)
  for(const row of twelve)accepted.add(row.index)
  await verify(accepted)
  const before=writes
  assert.equal((await send(0)).status,200)
  assert.equal(writes,before,'unchanged snapshot should not write')
  rejectWrite=true
  const stale=await send(15)
  assert.equal(stale.status,409)
  assert.equal(stale.reads,3,'an independent writer can still win every comparison')
  assert.equal(writes,before+3)
  assert.equal(activeRetries,0)
  const erase=await send(0,'/installation/erase',{confirm:'ERASE'})
  assert.equal(erase.status,409)
  assert.equal(erase.reads,1,'destructive updates must not replay')
  assert.equal(writes,before+4)
  rejectWrite=false
  await verify(accepted,16)
  assert.equal(version,15)
  assert.equal(fetch.mock.callCount(),0)
  t.diagnostic('12 simultaneous first reads: all 12 saved, 11 serialized retries, 15/15 isolated records. A permanently stale update stopped at three attempts.')
})

test('separate instance queues cannot bypass version checks or replay financial and destructive actions',async()=>{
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
  }),'saved','a failed queued request must not poison later retries')
})
