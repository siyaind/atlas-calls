import {test} from 'node:test'
import assert from 'node:assert/strict'
import {DatabaseSync} from 'node:sqlite'
import {learn,init,predict} from './route-model.mjs'
import {rank} from './swap.mjs'
import {matchPage,handle} from './research.mjs'

test('scan suppresses prices and screen labels, allows explicit cashtags, groups ticker collisions',()=>{
  const catalog=['Bitcoin,BTC','Duplicate,BTC','BNB,BNB','Gold,XAU','Market Cap,CAP','Trump 47,47','API,API','One,ONE']
    .map(row=>{const [name,symbol]=row.split(',');return {name,symbol}})
  assert.deepEqual(matchPage('Global market cap $47 CoinGecko API BTC Bitcoin BNB Gold',catalog).map(x=>x.name).sort(),['BNB','Bitcoin','Gold'])
  assert.equal(matchPage('$ONE',catalog)[0].symbol,'ONE')
})
test('catalog keeps image strings and returns the last search page',async()=>{
 const coins=Array.from({length:83},(_,i)=>({name:'Atlas '+i,id:'atlas-'+i,symbol:'AT'+i,image:'https://coin-images.coingecko.com/coins/images/1/small/icon.png'}))
 const ctx={method:'GET',path:'/search',q:{q:'atlas'},cg:async p=>p==='/coins/list'?coins:[]}
 const page=await handle(ctx)
 assert.equal(page.assets[0].image,coins[0].image)
 assert.equal(page.more,true)
 const tail=await handle({...ctx,q:{q:'atlas',offset:80}})
 assert.equal(tail.assets.length,3)
 assert.equal(tail.more,false)
})
test('adaptive mode needs comparable simulated results and keeps previews out of execution',()=>{
 const db=new DatabaseSync(':memory:')
 init(db)
 const params={inputMint:'coin',outputMint:'stable',amount:'100000'}
 const make=()=>[
   {provider:'A',output:10000n,floor:9950n,ready:{received:9960n},impact:0.2,hops:1},
   {provider:'B',output:9990n,floor:9940n,ready:{received:9990n},impact:0.2,hops:1},
   {provider:'C',output:10100n,floor:10050n,hops:1}]
 for(let minute=0;minute<5;minute++){
  const r=make()
  learn(db,params,r,true,minute*60000)
  learn(db,params,r,true,minute*60000)
  assert.equal(rank(r)[0].provider,'A')
  assert.equal(r[0].forecast,undefined)
 }
 const r=make()
 learn(db,params,r,true,6*60000)
 assert.equal(rank(r)[0].provider,'B')
 assert.equal(r[0].forecast,9960n)
 const other=make()
 learn(db,{...params,inputMint:'different'},other,true,7*60000)
 assert.equal(other[0].forecast,undefined)
 assert.equal(predict([],{size:1}),null)
 db.close()
})

test('explicit Gold XAU excludes the unrelated GOLD coin unless separately tagged',()=>{
 const assets=[{name:'Gold',symbol:'GOLD'},{name:'Gold',symbol:'XAU'}]
 assert.deepEqual(matchPage('Gold XAU',assets),[assets[1]])
 assert.equal(matchPage('Gold XAU and $GOLD',assets).length,2)
})
