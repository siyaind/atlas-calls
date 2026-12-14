import {test} from 'node:test'
import assert from 'node:assert/strict'
import {DatabaseSync} from 'node:sqlite'
import {exchangeQuote,exposure,nextEarnings,handle} from './rwa.mjs'
import {init,handle as everyday} from './everyday.mjs'
import {fail} from './data.mjs'

const r={id:'example',name:'Example',symbol:'abce',asset_type:'stock',
  tokens:[{id:'example-x',symbol:'abcx',name:'Example X',issuer_details:{name:'A'},platforms:{solana:'mintA'}},
    {id:'example-y',symbol:'abcy',name:'Example Y',issuer_details:{name:'B'},platforms:{solana:'mintB'}}],
  tokenized_market_data:{current_price:28.5}}
const quote={symbol:'ABCE',currency:'USD',longName:'Example Inc.',exchangeName:'NMS',regularMarketTime:5000,
  instrumentType:'EQUITY',regularMarketPrice:41,currentTradingPeriod:{regular:{start:4900,end:6000}}}

test('independent quotes reject ticker collisions, wrong type, currency and unverified exchanges',()=>{
  for(const other of [{symbol:'ABCD'},{longName:'Different Co'},{currency:'EUR'},{instrumentType:'ETF'},
    {exchangeName:'OTC'},{regularMarketPrice:0}]){
    assert.equal(exchangeQuote(r,{...quote,...other},5001000),null)
  }
  const q=exchangeQuote(r,quote,5001000)
  assert.equal(q.session,'Regular session')
  assert.equal(q.priceUsd,41)
  const closed=exchangeQuote(r,quote,7000000)
  assert.equal(closed.session,'Closed')
  assert.equal(closed.stale,true)
})

test('issuer quotes join by token ID and missing prices never become zero',async()=>{
  const response=await handle({method:'GET',path:'/rwa/compare',q:{id:r.id},fail,
    cg:async path=>path==='/coins/markets'?[{id:'example-y',current_price:21,total_volume:15}]:r,
    referenceProvider:async()=>{throw Error('offline')}})
  assert.equal(response.priceUsd,28.5)
  assert.equal(response.products[0].asset.id,'example-y')
  assert.equal(response.products[0].priceUsd,21)
  assert.equal(response.products[1].priceUsd,null)
  assert.equal(response.ref,null)
})

test('portfolio sums across issuers by exact mint or listed coin, never raw ticker',()=>{
  const p={totalUsd:200,positions:[
    {asset:{type:'token',network:'solana',address:'mintA'},valueUsd:50},
    {asset:{type:'coin',id:'example-y'},valueUsd:40},
    {asset:{type:'rwa',id:'example'},valueUsd:10},
    {asset:{type:'token',symbol:'ABCX',network:'solana',address:'bogus',id:'example-x'},valueUsd:100}]}
  const report=exposure(r,p)
  assert.equal(report.usd,100)
  assert.equal(report.weight,50)
  assert.equal(report.breakdown.length,3)
  p.positions[0].valueUsd=null
  assert.equal(exposure(r,p).weight,null)
  assert.equal(exposure(r,{positions:[],warning:'sync failed'}).usd,null)
})

test('exposure uses only the requesting device portfolio',async()=>{
  const db=new DatabaseSync(':memory:')
  init(db)
  const ctx={db,device:'a',cg:async()=>r,price:async()=>({usd:27}),fail}
  await everyday({...ctx,method:'POST',path:'/portfolio/manual',body:{asset:{type:'coin',name:'Example X',symbol:'ABCX',id:'example-x'},quantity:3}})
  const options={...ctx,method:'GET',path:'/rwa/exposure',q:{id:'example'}}
  assert.equal((await handle(options)).usd,81)
  assert.equal((await handle({...options,device:'b'})).usd,0)
  db.close()
})

test('earnings calendar filters symbol and horizon before picking next event',()=>{
  const events=[{symbol:'ABCE',date:'2026-11-10'},{symbol:'ABC',date:'2026-11-12'},
    {symbol:'ABCE',date:'2026-12-20'},{symbol:'ABCE',date:'2026-11-15',hour:'bmo',epsEstimate:0}]
  const e=nextEarnings(events,'ABCE','2026-11-11','2026-12-31')
  assert.equal(e.date,'2026-11-15')
  assert.equal(e.period,'Before open')
  assert.equal(e.epsEstimate,0)
  assert.equal(nextEarnings(events,'ABCE','2026-11-11','2026-11-14'),null)
})

test('directory covers reference-only assets and the underlying class filter',async()=>{
  const response=await handle({method:'GET',path:'/rwa',q:{search:'abc',type:'stock'},fail,
    cg:async path=>path==='/rwas/list'?[{...r,tokenized_market_data:null},{...r,asset_type:'etf'}]:[]})
  assert.equal(response.items.length,1)
  assert.equal(response.items[0].asset.id,'example')
  assert.equal(response.items[0].priceUsd,null)
  await assert.rejects(handle({path:'/rwa/compare',method:'GET',q:{id:'../gold'}}))
})

test('EVM exposure accepts mapped chain and checksums but rejects a different contract',()=>{
 const address='0x'+'AB'.repeat(20)
 const market={tokens:[{id:'example',platforms:{ethereum:address}}]}
 const position={asset:{id:'example',type:'token',network:'eth',address:address.toLowerCase()},valueUsd:4}
 const report=exposure(market,{positions:[position,{...position,asset:{...position.asset,address:'0x'+'11'.repeat(20)}}],totalUsd:8})
 assert.equal(report.usd,4)
})
